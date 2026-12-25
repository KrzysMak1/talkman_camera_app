"""Actual extracted optional Windows DNG method with neutral lifecycle stand-ins.

No native encoder, pixels, Android runtime, proprietary implementation or
socket is executed. Test drives method control flow and resource ownership.
"""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
ARC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE='276d6e6d2c784102a0937f2bd602e3c89283a967'
OLD='''        if (Looper.myLooper() == Looper.getMainLooper() || image == null || result == null || cameraId == null) return null;
        long start = System.currentTimeMillis();'''
NEW='''        if (Looper.myLooper() == Looper.getMainLooper() || image == null || result == null || cameraId == null) return null;
        Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
        if (timestamp == null || timestamp <= 0 || timestamp != image.getTimestamp()) return null;
        long start = System.currentTimeMillis();'''

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

def actual_method():
    start=ARC.index('    public static byte[] windowsDng(')
    end=ARC.index('\n    /** Protocol v5',start)
    return ARC[start:end]

HARNESS=r'''
public final class WindowsDngIdentityContract {
    static final String TAG="TAG";
    static int checks, failures, make, call, open, read, closeOut, closePacket, sourceClose, status, size;
    static boolean main, failed, missingFd, badMagic, shortRead;
    static String first;
    static final class Image {
        final long ts;
        Image(long ts) { this.ts=ts; }
        long getTimestamp() { return ts; }
        void close() { sourceClose++; }
    }
    static final class CaptureResult {
        static final Object SENSOR_TIMESTAMP=new Object();
        final Long ts;
        CaptureResult(Long ts) { this.ts=ts; }
        Long get(Object key) {
            check(key==SENSOR_TIMESTAMP,"timestamp key");
            return ts;
        }
    }
    static final class Looper {
        static final Looper MAIN=new Looper(), BG=new Looper();
        static Looper myLooper() { return main?MAIN:BG; }
        static Looper getMainLooper() { return MAIN; }
    }
    static final class FileDescriptor {}
    static final FileDescriptor RAW=new FileDescriptor(), OUT=new FileDescriptor();
    static final class Packet { FileDescriptor fd; boolean failed; int camera; }
    static Image expectedImage;
    static CaptureResult expectedResult;
    static String expectedCamera;
    static Packet makePacket(Image image,CaptureResult result,String cameraId,long cap) {
        make++;
        check(image==expectedImage && result==expectedResult && cameraId==expectedCamera && cap==0,"unchanged maker inputs");
        Packet p=new Packet(); p.fd=missingFd?null:RAW; p.failed=failed; p.camera=0;
        return p;
    }
    static int callDng(Packet p,FileDescriptor fd,int[] bytes) {
        call++;
        check(p.fd==RAW && fd==OUT,"existing call ownership");
        bytes[0]=size;
        return status;
    }
    static void close(Packet p) {
        closePacket++;
        check(p!=null,"existing packet cleanup");
    }
    static final class Os {
        static FileDescriptor memfd_create(String name,int flags) {
            open++;
            check(name.equals("lumia-arc-dng") && flags==1,"existing output allocation");
            return OUT;
        }
        static int pread(FileDescriptor fd,byte[] buf,int off,int n,long fileOff) {
            read++;
            check(fd==OUT && off==fileOff,"existing read offset");
            if(shortRead) return 0;
            if(off==0) {
                buf[0]=(byte)(badMagic?'X':'I');
                buf[1]='I'; buf[2]=42;
            }
            return n;
        }
        static void close(FileDescriptor fd) {
            closeOut++;
            check(fd==OUT,"output close");
        }
    }
    static final class Log {
        static int w(String t,String m) { return 0; }
        static int i(String t,String m) { return 0; }
    }
    ACTUAL_METHOD
    static void check(boolean ok,String name) {
        checks++;
        if(!ok) { failures++; if(first==null) first=name; }
    }
    static void reset() {
        make=call=open=read=closeOut=closePacket=sourceClose=status=0; size=1024;
        main=failed=missingFd=badMagic=shortRead=false;
    }
    static void run(String name, Image image, CaptureResult result,String camera, boolean expect,
                    int mk,int cl,int op,int rd) {
        expectedImage=image;expectedResult=result;expectedCamera=camera;
        byte[] actual=windowsDng(image,result,camera);
        check((actual!=null)==expect,name+" existing DNG/fallback");
        if(actual!=null) check(actual.length==1024 && actual[0]=='I',name+" bytes");
        check(make==mk && call==cl && open==op && read==rd,name+" maker and I/O counts");
        check(closeOut==op && closePacket==mk && sourceClose==0,name+" ownership unchanged");
    }
    public static void main(String[] args) {
        long[] img={Long.MIN_VALUE,-1,0,1,7,100,Long.MAX_VALUE};
        Long[] meta={null,Long.MIN_VALUE,-1L,0L,1L,7L,100L,Long.MAX_VALUE};
        for(long i:img) for(Long r:meta) {
            reset();
            boolean same=r!=null && r>0 && r==i;
            int k=same?1:0;
            run("timestamps "+i+"/"+r,new Image(i),new CaptureResult(r),"0",same,k,k,k,k);
        }
        Image image=new Image(15);
        CaptureResult result=new CaptureResult(15L);
        reset(); main=true;run("UI",image,result,"0",false,0,0,0,0);
        reset(); run("null image",null,result,"0",false,0,0,0,0);
        reset(); run("null result",image,null,"0",false,0,0,0,0);
        reset(); run("null camera",image,result,null,false,0,0,0,0);
        reset();run("front",image,result,"1",true,1,1,1,1);
        reset();failed=true;run("failed maker",image,result,"0",false,1,0,0,0);
        reset();missingFd=true;run("missing fd",image,result,"0",false,1,0,0,0);
        reset();status=1;run("service failure",image,result,"0",false,1,1,1,0);
        reset();size=1023;run("short reported size",image,result,"0",false,1,1,1,0);
        reset();shortRead=true;run("short read",image,result,"0",false,1,1,1,1);
        reset();badMagic=true;run("invalid magic",image,result,"0",false,1,1,1,1);
        System.out.println("Actual Java Windows DNG identity checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaWindowsDngIdentity(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,'1e4e9d86ca7f889cf61396f4a102d8b617396cd3','975ea8d6ee8fdd016dcb2918890b73ec9c530fcc','9ca13ba76f95d0b4cee699704f1a453c3b8bcf3c','4c25da18b4b36581030420b6278c8dbd1490b483','dd2f0ed6c5d86f22b356ecbca314a55f433aec9c'))  # exact LLF delta

    def test_actual_windows_dng_entry(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'WindowsDngIdentityContract.java'
            p.write_text(HARNESS.replace('ACTUAL_METHOD',actual_method()))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'WindowsDngIdentityContract'],capture_output=True,text=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
if __name__=='__main__':
    unittest.main()
