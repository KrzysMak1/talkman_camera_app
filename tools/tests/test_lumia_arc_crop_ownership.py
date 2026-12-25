"""Actual cropPacket/retryPacket/writeFully/close control flow with neutral I/O.

This does not execute Android, sensor, native worker, renderer or genuine RAW.
"""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
ARC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE='536027ee7c28c51e82d2f846a8efa61992b49ff1'
OLD='''        Packet c = new Packet();
        c.fd = rawFile("lumia-arc-raw169");
        c.bytes = 56 + rowBytes * rows;
        Os.ftruncate(c.fd, c.bytes);
        writeFully(c.fd, hd, 0);
        byte[] buf = new byte[rowBytes * 64];
        for (int y = 0; y < rows; y += 64) {
            int n = Math.min(64, rows - y) * rowBytes, done = 0;
            long from = 56L + (long) (top + y) * rowBytes;
            while (done < n) { int r = Os.pread(p.fd, buf, done, n - done, from + done); if (r <= 0) throw new IllegalStateException("short RAW"); done += r; }
            int w = 0; while (w < n) w += Os.pwrite(c.fd, buf, w, n - w, 56L + (long) y * rowBytes + w);
        }
        c.camera = p.camera; c.width = p.width; c.height = rows; c.orientation = p.orientation; c.zoom = p.zoom; c.flashFired = p.flashFired;
        c.rawNs = p.rawNs; c.face = LumiaFaceHint.crop(p.face, p.height, top, rows);
        return c;'''
NEW='''        Packet c = new Packet();
        boolean complete = false;
        try {
'''+ '\n'.join('    '+line for line in OLD.splitlines()[1:-1])+'''
            complete = true;
            return c;
        } finally {
            if (!complete) close(c);
        }'''

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

def actual_methods():
    start=ARC.index('    private static Packet cropPacket(')
    end=ARC.index('\n    /** Faces reach the hint',start)
    start2=ARC.index('    private static void writeFully(')
    end2=ARC.rfind('\n}')
    return ARC[start:end]+'\n'+ARC[start2:end2]

HARNESS=r'''
import java.nio.*;
import java.util.*;

public final class CropOwnershipContract {
    static int checks, failures, alloc, closedOutput, closedInput, wrote, faceCalls;
    static String first, fault;
    static final class FileDescriptor {
        byte[] bytes;
        boolean closed;
        FileDescriptor(byte[] b){bytes=b;}
    }
    static final class Packet {
        FileDescriptor fd;
        int bytes,camera,width,height,orientation,zslFrame;
        float zoom; boolean flashFired;
        long rawNs;
        float[] face,lensShading;
    }
    static void dropBurst(Packet p) {} // rawmerge frames: test_lumia_raw_burst.py
    static FileDescriptor input,output;
    static final float[] FACE={1,2,3,4}, CROP={5,6,7,8}, MESH={9,10};
    static FileDescriptor rawFile(String name) throws Exception {
        check(name.equals("lumia-arc-raw169"),"existing allocation name");
        if(fault.equals("alloc")) throw new Exception("alloc");
        alloc++; output=new FileDescriptor(new byte[0]); return output;
    }
    static class Os {
        static void ftruncate(FileDescriptor fd,int size) throws Exception {
            check(fd==output && !fd.closed,"truncate output only");
            if(fault.equals("truncate")) throw new Exception("truncate");
            fd.bytes=new byte[size];
        }
        static int pread(FileDescriptor fd,byte[] buf,int off,int n,long from) throws Exception {
            check(fd==input && !fd.closed,"read original only");
            if(from<56 && fault.equals("header-read")) return 0;
            if(from>=56 && fault.equals("row-short")) return 0;
            if(from>=56 && fault.equals("row-read")) throw new Exception("row-read");
            int count=Math.min(Math.min(n,5),fd.bytes.length-(int)from);
            if(count<=0)return 0;
            System.arraycopy(fd.bytes,(int)from,buf,off,count); return count;
        }
        static int pwrite(FileDescriptor fd,byte[] buf,int off,int n,long to) throws Exception {
            check(fd==output && !fd.closed,"write new packet only");
            if(to<56 && fault.equals("header-write")) throw new Exception("header-write");
            if(to>=56 && fault.equals("row-write")) throw new Exception("row-write");
            int count=Math.min(n,9);
            System.arraycopy(buf,off,fd.bytes,(int)to,count);
            wrote+=count;return count;
        }
        static void close(FileDescriptor fd) {
            check(!fd.closed,"fd not double closed");
            fd.closed=true;
            if(fd==input) closedInput++;
            else if(fd==output) closedOutput++;
            else check(false,"unknown fd");
        }
    }
    static final class LumiaFaceHint {
        static float[] crop(float[] face,int height,int top,int rows) {
            faceCalls++;
            check(face==FACE && height==4 && ((top==1&&rows==2)||(top==0&&rows==4)),
                "unchanged crop metadata call");
            if(fault.equals("face-runtime")) throw new IllegalStateException("face-runtime");
            if(fault.equals("face-error")) throw new OutOfMemoryError("face-error");
            return CROP;
        }
    }
    ACTUAL_METHODS
    static void check(boolean ok,String name){checks++;if(!ok){failures++;if(first==null)first=name;}}
    static Packet reset(String f) {
        fault=f;
        alloc=closedOutput=closedInput=wrote=faceCalls=0; output=null;
        byte[] bytes=new byte[56+4*4*2];
        ByteBuffer h=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(12,4).putInt(36,32);
        for(int i=56;i<bytes.length;i++)bytes[i]=(byte)i;
        input=new FileDescriptor(bytes);
        Packet p=new Packet();p.fd=input;p.bytes=bytes.length;p.camera=0;p.width=4;p.height=4;
        p.orientation=90;p.zoom=1.5f;p.flashFired=true;p.rawNs=99;p.face=FACE;
        p.zslFrame=7;p.lensShading=MESH;
        return p;
    }
    static void run(String name,boolean retry,boolean success,int expectedAlloc,int expectedClose) {
        Packet p=reset(name);
        byte[] before=input.bytes.clone();
        Packet c=null;
        Throwable caught=null;
        try { c=retry?retryPacket(p):cropPacket(p,1,2); }
        catch(Throwable ex){caught=ex;}
        check((caught==null)==success,name+" same returned or thrown outcome");
        check((c!=null)==success,name+" no partial return");
        check(alloc==expectedAlloc && closedOutput==expectedClose,name+" exact output FD ownership");
        check(!input.closed && closedInput==0 && p.fd==input && Arrays.equals(input.bytes,before),name+" original untouched");
        if(success && c!=null) {
            check(c.fd==output && !output.closed,name+" caller owns returned fd");
            int rows=retry?4:2, top=retry?0:1;
            ByteBuffer hd=ByteBuffer.wrap(output.bytes).order(ByteOrder.LITTLE_ENDIAN);
            check(c.bytes==56+rows*8 && output.bytes.length==c.bytes &&
                  hd.getInt(12)==rows && hd.getInt(36)==rows*8,name+" unchanged dimensions");
            check(wrote==c.bytes,name+" complete copy accounting");
            check(Arrays.equals(Arrays.copyOfRange(output.bytes,56,c.bytes),
                                Arrays.copyOfRange(before,56+top*8,56+(top+rows)*8)),name+" exact neutral source row bytes");
            check(c.width==p.width && c.height==rows && c.camera==p.camera &&
                  c.orientation==p.orientation && c.zoom==p.zoom && c.flashFired==p.flashFired &&
                  c.rawNs==p.rawNs && c.face==CROP,name+" unchanged metadata");
            if(retry) check(c.lensShading==MESH && c.zslFrame==7,name+" unchanged retry metadata");
            close(c);
            check(closedOutput==1 && c.fd==null,name+" caller closes success exactly once");
        }
        if(!success && name.equals("face-error")) check(caught instanceof OutOfMemoryError,name+" exception type unchanged");
        if(!success && name.equals("face-runtime")) check(caught instanceof IllegalStateException,name+" exception type unchanged");
        if(!success && expectedAlloc==1) check(output.closed,name+" unreturned fd closed");
    }
    public static void main(String[] args) {
        for(boolean retry:new boolean[]{false,true}) {
            run("success",retry,true,1,0);
            run("header-read",retry,false,0,0);
            run("alloc",retry,false,0,0);
            for(String f:new String[]{"truncate","header-write","row-short","row-read","row-write","face-runtime","face-error"})
                run(f,retry,false,1,1);
        }
        System.out.println("Actual Java ARC crop ownership checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaArcCropOwnership(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,'7a3196b99a41d3563671d7cc5925ca6591949b39','3f0aa20f361eba7159b770a1b145e81811eb4829','b85c44861c5bf3c136e7e8d9448829046271f4db'))  # exact SW JPEG encoder result delta

    def test_actual_crop_and_retry_ownership(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'CropOwnershipContract.java'
            p.write_text(HARNESS.replace('ACTUAL_METHODS',actual_methods()))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'CropOwnershipContract'],capture_output=True,text=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
if __name__=='__main__':
    unittest.main()
