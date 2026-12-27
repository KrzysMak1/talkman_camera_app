"""Actual extracted file EXIF fallback control flow using neutral I/O stand-ins.

No actual JPEG, EXIF serializer, original rendering, or Android runtime.
"""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
ARC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE='264987408f0db7e1cfe71d9a6be6122871dc4212'
OLD='''            byte[] all = new byte[(int) tmp.length()];
            try (FileInputStream in = new FileInputStream(tmp)) {
                int done = 0;
                while (done < all.length) { int n = in.read(all, done, all.length - done); if (n <= 0) break; done += n; }
            }'''
NEW='''            long length = tmp.length();
            if (length <= 0 || length > Integer.MAX_VALUE)
                throw new IllegalStateException("invalid EXIF JPEG length");
            byte[] all = new byte[(int) length];
            try (FileInputStream in = new FileInputStream(tmp)) {
                int done = 0;
                while (done < all.length) { int n = in.read(all, done, all.length - done); if (n <= 0) throw new IllegalStateException("short EXIF JPEG"); done += n; }
            }'''

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

def actual_method():
    start=ARC.index('    private static byte[] copyExif(')
    end=ARC.index('\n    private static void writeFully(',start)
    return ARC[start:end]

HARNESS=r'''
import java.util.*;

public final class ExifResultContract {
    static int checks, failures, creates, deletes, writes, save, copy, zsl, inputOpen, inputClose, outputClose, reads, lengthCalls;
    static String first,fault;
    static final byte[] ORIGINAL={1,2,3}, ENCODED={4,5,6}, COMPLETED={7,8,9,10,11};
    static byte[] fileBytes;
    static final class Context {
        Object getCacheDir(){return CACHE;}
    }
    static final Object CACHE=new Object();
    static final Context CTX=new Context();
    static final class Packet {}
    static final Packet RAW=new Packet();
    static final class File {
        static File createTempFile(String prefix,String suffix,Object dir) {
            check(prefix.equals("lumia-arc") && suffix.equals(".jpg") && dir==CACHE,"existing temp creation");
            creates++;return TMP;
        }
        String getPath(){return "/neutral/tmp";}
        long length() {
            lengthCalls++;
            if(fault.equals("zero-length"))return 0;
            if(fault.equals("huge-length"))return (long)Integer.MAX_VALUE+2;
            if(fault.equals("negative-length"))return -1;
            return COMPLETED.length;
        }
        boolean delete(){deletes++;return true;}
    }
    static final File TMP=new File();
    static final class FileOutputStream implements AutoCloseable {
        FileOutputStream(File f){check(f==TMP,"existing output file");}
        void write(byte[] b) throws Exception {
            check(b==ENCODED,"unchanged encoded input bytes");
            writes++;
            if(fault.equals("write-throw")) throw new Exception("write fail");
            fileBytes=b.clone();
        }
        public void close(){outputClose++;}
    }
    static final class ByteArrayInputStream {
        ByteArrayInputStream(byte[] b){check(b==ORIGINAL,"unchanged original donor bytes");}
    }
    static final class ExifInterface {
        final boolean donor;
        ExifInterface(ByteArrayInputStream stream){donor=true;}
        ExifInterface(String path){
            donor=false;check(path.equals(TMP.getPath()),"unchanged target metadata file");
        }
        void saveAttributes() throws Exception {
            save++;
            check(!donor && Arrays.equals(fileBytes,ENCODED),"save on encoded target");
            if(fault.equals("save-throw")) throw new Exception("save fail");
            fileBytes=COMPLETED.clone();
        }
    }
    static void zslExif(ExifInterface src,Packet p){zsl++;check(src.donor&&p==RAW,"unchanged original ZSL metadata");}
    static final class LumiaArcJpeg {
        static void copyTags(ExifInterface src,ExifInterface dst,int rotation,int flash,long et,int iso) {
            copy++;
            check(src.donor&&!dst.donor&&rotation==90&&flash==4&&et==100&&iso==200,"unchanged metadata arguments");
        }
    }
    static final class FileInputStream implements AutoCloseable {
        int position;
        FileInputStream(File f){check(f==TMP,"existing source output file");inputOpen++;}
        int read(byte[] b,int off,int n) throws Exception{
            reads++;
            check(off==position && n==COMPLETED.length-position,"unchanged complete read boundaries");
            if(position>0 && fault.equals("read-short"))return -1;
            if(fault.equals("read-zero"))return 0;
            if(position>0 && fault.equals("read-throw"))throw new Exception("read fail");
            int count=Math.min(2,n);
            System.arraycopy(fileBytes,position,b,off,count);position+=count;return count;
        }
        public void close(){inputClose++;}
    }
    ACTUAL_METHOD
    static void check(boolean ok,String name){checks++;if(!ok){failures++;if(first==null)first=name;}}
    static void run(String f,boolean success,int expectedInput,int expectedRead) {
        fault=f;
        creates=deletes=writes=save=copy=zsl=inputOpen=inputClose=outputClose=reads=lengthCalls=0;
        fileBytes=null;
        byte[] result=null;Throwable caught=null;
        try {result=copyExif(CTX,ORIGINAL,ENCODED,90,4,100,200,RAW);}
        catch(Throwable ex){caught=ex;}
        check((caught==null)==success,f+" success/failure outcome");
        check((result!=null)==success,f+" no invalid partial result");
        if(success)check(Arrays.equals(result,COMPLETED),f+" exact completed bytes");
        check(creates==1&&deletes==1&&writes==1&&outputClose==1,f+" existing temp/output cleanup");
        check(inputOpen==expectedInput&&inputClose==expectedInput&&reads==expectedRead,f+" input read and cleanup counts");
        if(f.equals("write-throw"))check(save==0&&copy==0&&zsl==0&&lengthCalls==0,f+" early write failure unchanged");
        else if(f.equals("save-throw"))check(save==1&&copy==1&&zsl==1&&lengthCalls==0,f+" early save failure unchanged");
        else check(save==1&&copy==1&&zsl==1&&lengthCalls==1,f+" metadata and length unchanged");
        if(f.equals("read-short")||f.equals("read-zero")||f.contains("-length"))
            check(caught instanceof IllegalStateException,f+" ordinary fallback exception");
    }
    public static void main(String[] args) {
        run("success",true,1,3);
        run("read-short",false,1,2);
        run("read-zero",false,1,1);
        run("read-throw",false,1,2);
        run("zero-length",false,0,0);
        run("negative-length",false,0,0);
        run("huge-length",false,0,0);
        run("write-throw",false,0,0);
        run("save-throw",false,0,0);
        System.out.println("Actual Java ARC file EXIF result checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaArcExifResult(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,'6068bc92a47f5a163419571d80b961d8bf2f68a1'))  # rawmerge

    def test_actual_file_exif_result_and_cleanup(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'ExifResultContract.java'
            p.write_text(HARNESS.replace('ACTUAL_METHOD',actual_method()))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'ExifResultContract'],capture_output=True,text=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
if __name__=='__main__':
    unittest.main()
