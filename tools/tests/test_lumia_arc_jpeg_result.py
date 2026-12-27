"""Actual extracted jpegFor control/ownership with neutral non-image stand-ins."""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
ARC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE='1e34126a292149480ea57027fa02705eeb1c38c6'
OLD='''        scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out);
        scaled.recycle();'''
NEW='''        try {
            if (!scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out))
                throw new IllegalStateException("encode scaled");
        } finally {
            scaled.recycle();
        }'''

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

def actual_method():
    start=ARC.index('    private static byte[] jpegFor(')
    end=ARC.index('\n    /** Called by the background saver',start)
    return ARC[start:end]

HARNESS=r'''
import java.io.*;
import java.util.*;

public final class JpegResultContract {
    static int checks, failures, yuvCalls, decodeCalls, scaleCalls, compressCalls, recycledSource, recycledScaled;
    static String first,fault;
    static boolean resize;
    static final List<String> stages=new ArrayList<>();
    static final byte[] FIRST={1,2,3},SECOND={4,5,6};
    static final class Rect {
        int width(){return 4;}
        int height(){return 3;}
    }
    static final Rect WIN=new Rect();
    static final class YuvImage {
        boolean compressToJpeg(Rect win,int quality,ByteArrayOutputStream out) {
            yuvCalls++;
            check(win==WIN && quality==95,"unchanged first quality/window");
            out.write(FIRST,0,FIRST.length);
            return !fault.equals("first-false");
        }
    }
    static final class android {
        static final class graphics {
            static final class Bitmap {
                static final class CompressFormat {
                    static final CompressFormat JPEG=new CompressFormat();
                }
                final boolean source;
                boolean recycled;
                Bitmap(boolean source){this.source=source;}
                static Bitmap createScaledBitmap(Bitmap b,int tw,int th,boolean filter){
                    scaleCalls++;
                    check(b==SOURCE && !b.recycled && tw==2 && th==1 && filter,
                          "unchanged source/scale geometry/filter");
                    return SCALED;
                }
                boolean compress(CompressFormat f,int quality,ByteArrayOutputStream out){
                    compressCalls++;
                    check(this==SCALED && !recycled && SOURCE.recycled &&
                          f==CompressFormat.JPEG && quality==95,
                          "unchanged final encoder/source release/quality");
                    out.write(SECOND,0,SECOND.length);
                    if(fault.equals("scaled-throw")) throw new IllegalArgumentException("encoder fault");
                    if(fault.equals("scaled-error")) throw new OutOfMemoryError("encoder fault");
                    return !fault.equals("scaled-false");
                }
                void recycle() {
                    check(!recycled,"bitmap not double recycled");
                    recycled=true;
                    if(source) recycledSource++;
                    else recycledScaled++;
                }
            }
        }
    }
    static android.graphics.Bitmap SOURCE,SCALED;
    static final class BitmapFactory {
        static android.graphics.Bitmap decodeByteArray(byte[] bytes,int off,int n) {
            decodeCalls++;
            check(Arrays.equals(bytes,FIRST)&&off==0&&n==FIRST.length,
                  "unchanged intermediate encode bytes");
            return SOURCE;
        }
    }
    static long stageStart(String fast){return 1;}
    static void stage(long s,long cap,String render,String phase){
        check(s==1 && cap==20 && render.equals("ARC"),"unchanged stage context");
        stages.add(phase);
    }
    ACTUAL_METHOD
    static void check(boolean ok,String name){checks++;if(!ok){failures++;if(first==null)first=name;}}
    static void run(String f,boolean scale,boolean success) {
        fault=f;
        yuvCalls=decodeCalls=scaleCalls=compressCalls=recycledSource=recycledScaled=0;
        SOURCE=new android.graphics.Bitmap(true);SCALED=new android.graphics.Bitmap(false);
        stages.clear();
        byte[] result=null;Throwable caught=null;
        try {result=jpegFor(new YuvImage(),WIN,scale?2:4,scale?1:3,"neutral",20,"ARC");}
        catch(Throwable ex){caught=ex;}
        check((caught==null)==success,f+" success/failure outcome");
        check((result!=null)==success,f+" failed emission not returned");
        if(success) check(Arrays.equals(result,scale?SECOND:FIRST),f+" success bytes unchanged");
        int scaled=scale&&!f.equals("first-false")?1:0;
        check(yuvCalls==1 && decodeCalls==scaled && scaleCalls==scaled && compressCalls==scaled,f+" existing route");
        check(recycledSource==scaled && recycledScaled==scaled,f+" both owned bitmap releases");
        if(f.equals("scaled-throw"))check(caught instanceof IllegalArgumentException,f+" original exception unchanged");
        if(f.equals("scaled-error"))check(caught instanceof OutOfMemoryError,f+" original error unchanged");
        if(f.equals("scaled-false")||f.equals("first-false"))check(caught instanceof IllegalStateException,f+" false encoder failure");
        if(success)check(stages.equals(scale?Arrays.asList("yuv_jpeg","decode_scale","bitmap_jpeg"):Arrays.asList("yuv_jpeg")),f+" existing stages");
    }
    public static void main(String[] args) {
        run("unscaled",false,true);
        run("scaled",true,true);
        run("first-false",false,false);
        run("first-false",true,false);
        run("scaled-false",true,false);
        run("scaled-throw",true,false);
        run("scaled-error",true,false);
        System.out.println("Actual Java ARC SW JPEG result checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaArcJpegResult(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,'f00b473bb62faead22e69f5a8a551da333b246e4','a7a0aac31af9712a8c6d264a202376f5bb8a9aea'))  # exact file EXIF read result delta

    def test_actual_jpeg_for_result_and_recycle(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'JpegResultContract.java'
            p.write_text(HARNESS.replace('ACTUAL_METHOD',actual_method()))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'JpegResultContract'],capture_output=True,text=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
if __name__=='__main__':
    unittest.main()
