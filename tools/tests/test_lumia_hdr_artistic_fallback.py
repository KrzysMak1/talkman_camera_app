"""Actual extracted runMulti control flow with neutral I/O stand-ins.

No image data, Android platform, renderer, hardware, socket or protected
algorithm is executed. The stand-ins expose distinct outcome/state channels.
"""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
ARC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE='049be019bb3803b0b4baf19c17029fb4c074c14f'
OLD='''            if (artistic) {
                long size = Os.fstat(out).st_size;
                if (size == 2L * outBytes) {
                    byte[] art = encodeWindow(context, out, ref.width, ref.height, win, jw, jh, outBytes,
                            baseJpeg, source, rotated ? ref.orientation : 0, flash, fast, s, "Artistic");
                    artisticOf.put(result, art);
                    Log.i(TAG, "HDR_ARTISTIC capture=" + s + " bytes=" + art.length);
                } else Log.i(TAG, "HDR_ARTISTIC capture=" + s + " none (service returned Natural only)");
            }'''
NEW='''            if (artistic) {
                byte[] art = null;
                try {
                    long size = Os.fstat(out).st_size;
                    if (size == 2L * outBytes) {
                        art = encodeWindow(context, out, ref.width, ref.height, win, jw, jh, outBytes,
                                baseJpeg, source, rotated ? ref.orientation : 0, flash, fast, s, "Artistic");
                    } else Log.i(TAG, "HDR_ARTISTIC capture=" + s + " none (service returned Natural only)");
                } catch (Exception e) {
                    Log.w(TAG, "HDR_ARTISTIC_FALLBACK capture=" + s + " Natural only " + e);
                }
                if (art != null) {
                    artisticOf.put(result, art);
                    Log.i(TAG, "HDR_ARTISTIC capture=" + s + " bytes=" + art.length);
                }
            }'''

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

def actual_method():
    start=ARC.index('    private static byte[] runMulti(')
    end=ARC.index('\n    private static byte[] encodeWindow(',start)
    return ARC[start:end]

HARNESS=r'''
import java.util.*;

public final class ArtisticFallbackContract {
    static final String TAG="TAG";
    static final int OUT_BYTES=100*80*3/2;
    static final byte[] NATURAL={1}, ART={2}, BASE_JPEG={3};
    static final Packet[] FRAMES={new Packet(),new Packet(),new Packet()};
    static final Context CTX=new Context();
    static final ExifInterface SOURCE=new ExifInterface();
    static final Rect WIN=new Rect();
    static final FileDescriptor FD=new FileDescriptor();

    static int checks, failures, open, close, fstat, firstEncode, secondEncode, mapPut;
    static String first;
    static boolean want, sizeOk, fstatException, fstatFatal, naturalException, artException, artFatal, mapException;
    static int serviceStatus, callMode, callCount, applied, artisticApplied, artisticFallback;
    static boolean callArt;
    static class Context {}
    static class Packet { int camera=0,width=100,height=80,orientation=0,exifFlash=10; float zoom=1f; }
    static class Rect { String toShortString() { return "rect"; } }
    static class FileDescriptor {}
    static class ExifInterface {}
    static class Stat { long st_size; Stat(long size) { st_size=size; } }
    static class BitmapFactory {
        static class Options { boolean inJustDecodeBounds; int outWidth=100,outHeight=80; }
        static void decodeByteArray(byte[] jpeg,int offset,int length,Options o) {}
    }
    static final class CheckedMap extends IdentityHashMap<byte[],byte[]> {
        @Override public byte[] put(byte[] key,byte[] val) {
            mapPut++;
            if(mapException) throw new IllegalStateException("map fault");
            return super.put(key,val);
        }
    }
    static final CheckedMap artisticOf=new CheckedMap();
    static class Os {
        static FileDescriptor memfd_create(String name,int flags) { open++; return FD; }
        static Stat fstat(FileDescriptor fd) throws Exception {
            fstat++;
            if(fstatFatal) throw new OutOfMemoryError("fstat fatal");
            if(fstatException) throw new Exception("fstat fault");
            return new Stat(sizeOk?2L*OUT_BYTES:OUT_BYTES);
        }
        static void close(FileDescriptor fd) { close++; }
    }
    static class Log {
        static int i(String tag,String msg) {
            if (msg.startsWith("HDR_ARTISTIC capture=") && msg.contains(" bytes=")) artisticApplied++;
            else if(msg.contains("_APPLIED capture=")) applied++;
            return 0;
        }
        static int w(String tag,String msg) {
            if(msg.startsWith("HDR_ARTISTIC_FALLBACK")) artisticFallback++;
            return 0;
        }
    }
    static String arcFastMode() { return "neutral"; }
    static long stageStart(String fast) { return 1; }
    static void stage(long s,long cap,String what,String phase) {}
    static Rect window(int c,int w,int h) { return WIN; }
    static Rect zoomWindow(Rect r,float z) { return r; }
    static boolean artisticWanted() { return want; }
    static int callFrames(Packet[] p,int mode,FileDescriptor fd,boolean art) {
        callCount++; callMode=mode; callArt=art;
        return serviceStatus;
    }
    static ExifInterface exifSource(byte[] j,String fast,long s,String what) { return SOURCE; }
    static byte[] encodeWindow(Context c,FileDescriptor fd,int w,int h,Rect win,int tw,int th,
            long off,byte[] j,ExifInterface source,int rotation,int flash,String fast,long capture,
            String render) throws Exception {
        check(c==CTX && fd==FD && w==100 && h==80 && win==WIN && tw==100 && th==80 &&
              j==BASE_JPEG && source==SOURCE && rotation==0 && capture==15,"unchanged encoding arguments");
        if(off==0) {
            firstEncode++;
            if(naturalException) throw new Exception("natural fault");
            return NATURAL;
        }
        check(off==OUT_BYTES && render.equals("Artistic"),"optional offset/render");
        secondEncode++;
        if(artFatal) throw new OutOfMemoryError("art fatal");
        if(artException) throw new Exception("art fault");
        return ART;
    }
    ACTUAL_METHOD
    static void check(boolean ok,String name) {
        checks++;
        if(!ok) { failures++; if(first==null) first=name; }
    }
    static void reset() {
        open=close=fstat=firstEncode=secondEncode=mapPut=callMode=callCount=applied=artisticApplied=artisticFallback=serviceStatus=0;
        callArt=false;
        want=sizeOk=true;
        fstatException=fstatFatal=naturalException=artException=artFatal=mapException=false;
        artisticOf.clear();
    }
    static void run(String name,int mode,boolean expectNatural,boolean expectArt,int expectFirst,int expectSecond,int expectFstat,int expectMap,int expectOptionalFallback) {
        byte[] actual=runMulti(CTX,BASE_JPEG,FRAMES,mode,WIN.toShortString().equals("rect")?"HDR":"test",15,0);
        check(actual==(expectNatural?NATURAL:null),name+" Natural identity / base fallback");
        check(callCount==1 && callMode==mode && callArt==(want&&mode==3),name+" unchanged service selection");
        check(open==1&&close==1,name+" output ownership close once");
        check(firstEncode==expectFirst&&secondEncode==expectSecond&&fstat==expectFstat,name+" stage counts");
        check(mapPut==expectMap&&artisticOf.size()==(expectArt?1:0)&&artisticOf.get(NATURAL)==(expectArt?ART:null),name+" optional map identity/state");
        check(artisticApplied==(expectArt?1:0)&&applied==(expectNatural?1:0),name+" applied logs");
        check(artisticFallback==expectOptionalFallback,name+" optional failure diagnostic");
    }
    public static void main(String[] args) {
        reset(); want=false; run("off",3,true,false,1,0,0,0,0);
        reset(); run("both valid",3,true,true,1,1,1,1,0);
        reset(); sizeOk=false; run("size natural only",3,true,false,1,0,1,0,0);
        reset(); fstatException=true; run("optional fstat exception",3,true,false,1,0,1,0,1);
        reset(); artException=true; run("optional encode exception",3,true,false,1,1,1,0,1);
        reset(); naturalException=true; run("natural exception",3,false,false,1,0,0,0,0);
        reset(); serviceStatus=7; run("service failure",3,false,false,0,0,0,0,0);
        reset(); fstatFatal=true; run("fstat fatal preserved",3,false,false,1,0,1,0,0);
        reset(); artFatal=true; run("art fatal preserved",3,false,false,1,1,1,0,0);
        reset(); mapException=true; run("map failure preserved",3,false,false,1,1,1,1,0);
        reset(); run("FnF no artistic",2,true,false,1,0,0,0,0);
        reset(); run("LLF no artistic",9,true,false,1,0,0,0,0);
        System.out.println("Actual Java runMulti artistic checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaHdrArtisticFallback(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,'73a426e1f55afea9c6887d07eaff5ebcc7d9cdd7','3c9ca0e13587d0303ad813c01a51c7ad4764ec77','1b724b8ea449440b7ecd454280a79a823686a96e','a94f65fdd68a06568af295eef0b608ea1871c110','692dc2e9d6f325fb7a8db047b94fb9296fe62aff','511a06f430059abda7ffc08fb28dd5575d641226'))  # exact later DNG identity delta
    def test_actual_run_multi(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'ArtisticFallbackContract.java'
            p.write_text(HARNESS.replace('ACTUAL_METHOD',actual_method()))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'ArtisticFallbackContract'],capture_output=True,text=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
    def test_original_other_modes_and_finally(self):
        m=actual_method()
        self.assertIn('boolean artistic = mode == 3 && artisticWanted();',m)
        self.assertIn('if (status != 0) { Log.w(TAG, what + "_FALLBACK capture=" + s + " service status " + status); return null; }',m)
        self.assertIn('} catch (Throwable e) {\n            Log.w(TAG, what + "_FALLBACK capture=" + s + " " + e);\n            return null;\n        } finally {\n            if (out != null) try { Os.close(out); } catch (Exception ignored) {}',m)
if __name__=='__main__':
    unittest.main()
