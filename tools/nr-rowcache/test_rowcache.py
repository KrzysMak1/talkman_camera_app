# SPDX-License-Identifier: GPL-3.0-or-later
"""Compile exact Android-independent NR computation with a neutral pixel-array Bitmap fixture."""
import hashlib
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/"app/src/main/java/net/sourceforge/opencamera"

OLD_PROCESSING = '''        FastAccessBitmap(Bitmap bitmap) {
            this.bitmap = bitmap;
            this.bitmap_width = bitmap.getWidth();
            this.cache_height = Math.min(128, bitmap.getHeight());
            this.cache_pixels_i = new int[bitmap_width*cache_height];
            // better for performance to initialise the cache, rather than having to keep checking if it's initialised
            cache(0);
        }'''
NEW_PROCESSING = '''        FastAccessBitmap(Bitmap bitmap) {
            this(bitmap, 0);
        }

        FastAccessBitmap(Bitmap bitmap, int firstCacheY) {
            this.bitmap = bitmap;
            this.bitmap_width = bitmap.getWidth();
            this.cache_height = Math.min(128, bitmap.getHeight());
            this.cache_pixels_i = new int[bitmap_width*cache_height];
            // Prewarm on the caller thread at the consumer's first lookup row.
            cache(firstCacheY);
        }'''
OLD_AVG = '''                fast_bitmap_new[i] = new JavaImageProcessing.FastAccessBitmap(bitmap_new);
                fast_bitmap_orig[i] = new JavaImageProcessing.FastAccessBitmap(bitmap_orig);'''
NEW_AVG = '''                // applyFunction's full-height worker bands start at i*height/n_threads.
                // Prewarm at the first valid aligned row plus the existing two-row halo,
                // or retain the row-zero preload for a band without aligned overlap.
                int start_y = i*height/n_threads;
                int stop_y = (i+1)*height/n_threads;
                int first_y = Math.max(start_y, -offset_y_new);
                int first_new_y = first_y+offset_y_new;
                boolean overlap = first_y < stop_y && first_new_y >= 0 && first_new_y < height;
                int orig_cache_y = overlap ? Math.min(first_y+2, height-1) : 0;
                int new_cache_y = overlap ? Math.min(first_new_y+2, height-1) : 0;
                fast_bitmap_new[i] = new JavaImageProcessing.FastAccessBitmap(bitmap_new, new_cache_y);
                fast_bitmap_orig[i] = new JavaImageProcessing.FastAccessBitmap(bitmap_orig, orig_cache_y);'''

BITMAP = '''package android.graphics;
import java.util.concurrent.atomic.AtomicLong;
public final class Bitmap {
    private final int width,height;
    private final int[] pixels;
    private final AtomicLong calls=new AtomicLong(), elements=new AtomicLong();
    public Bitmap(int w,int h,int[] input) { width=w; height=h; pixels=input.clone(); }
    public int getWidth(){return width;}
    public int getHeight(){return height;}
    public int[] copyPixels(){return pixels.clone();}
    public long readCalls(){return calls.get();}
    public long readElements(){return elements.get();}
    public void getPixels(int[] to,int offset,int stride,int x,int y,int w,int h) {
        calls.incrementAndGet(); elements.addAndGet((long)w*h);
        for(int i=0;i<h;i++) System.arraycopy(pixels,(y+i)*width+x,to,offset+i*stride,w);
    }
    public void setPixels(int[] from,int offset,int stride,int x,int y,int w,int h) {
        for(int i=0;i<h;i++) System.arraycopy(from,offset+i*stride,pixels,(y+i)*width+x,w);
    }
}'''
LOG='''package android.util; public final class Log {
    public static int d(String t,String m){return 0;}
    public static int e(String t,String m){return 0;}
}'''
MYDEBUG='''package net.sourceforge.opencamera; final class MyDebug { static final boolean LOG=false; }'''

def blob(data):
    data=data.encode()
    return hashlib.sha1(f"blob {len(data)}\0".encode()+data).hexdigest()

def extract(renderer):
    # Copy the actual complete DRO, RGB luminance, AvgApply and AvgBrighten classes.
    start=renderer.index("    static class DROBrightenApplyFunction")
    end=renderer.index("    static class HDRApplyFunction",start)
    return ("package net.sourceforge.opencamera;\nimport android.graphics.Bitmap;\n"
            "public class JavaImageFunctionsHDR {\n"+renderer[start:end]+"}\n")

def execute(processing,renderer,extra_sources):
    with tempfile.TemporaryDirectory() as td:
        tmp=Path(td)
        files={"JavaImageProcessing.java":processing,"JavaImageFunctionsHDR.java":extract(renderer),
               "Bitmap.java":BITMAP,"Log.java":LOG,"MyDebug.java":MYDEBUG,
               "RowCacheProbe.java":(Path(__file__).parent/"RowCacheProbe.java").read_text()}
        files.update(extra_sources)
        for name,data in files.items(): (tmp/name).write_text(data)
        subprocess.run(["java","--module","jdk.compiler/com.sun.tools.javac.Main","-d",str(tmp),
                        *[str(tmp/name) for name in files]],check=True)
        return subprocess.check_output(["java","-cp",str(tmp),"net.sourceforge.opencamera.RowCacheProbe"],text=True)

class RowCacheTest(unittest.TestCase):
    def test_exact_source_and_full_neutral_pipeline(self):
        processing=(SRC/"JavaImageProcessing.java").read_text()
        renderer=(SRC/"JavaImageFunctionsHDR.java").read_text()
        self.assertEqual(processing.count(NEW_PROCESSING),1)
        self.assertEqual(renderer.count(NEW_AVG),1)
        old_processing=processing.replace(NEW_PROCESSING,OLD_PROCESSING)
        old_renderer=renderer.replace(NEW_AVG,OLD_AVG)
        self.assertEqual(blob(old_processing),"6dff2d6ff16e992ab52ab855996b26cf7f7814ec")
        self.assertEqual(blob(old_renderer),"11764471169ee4412c7b9c5b38e088bf750b2a59")
        pins={"HDRProcessor.java":"44253d8260e486e3a73fd681d99da1eccda51f00",
              "ImageSaver.java":"39c04ad39e7cb59083e4f9fc8884cc658bac6fde",
              "LumiaNrTemporal.java":"81050629f2df451b54624f4021ee90e99894a8f5",
              "LumiaNrSharpen.java":"3b5ade3664044c8efa240491e70519c309cfe99e",
              "LumiaNrChroma.java":"fb30066642e69787fc14d9d7823562aca25fcfde"}
        for path,sha in pins.items(): self.assertEqual(blob((SRC/path).read_text()),sha)
        self.assertIn("JavaImageProcessing.applyFunction(function, bitmap_avg, null, 0, 0, width, height);",
                      (SRC/"HDRProcessor.java").read_text())
        self.assertIn("int nd_indx = (((i+1)*height)/n_threads);",processing)
        self.assertIn("fast_bitmap_orig[thread_index].getPixel(0, Math.min(y+2, height-1));",renderer)
        self.assertIn("fast_bitmap_new[thread_index].getPixel(0, Math.min(y_new+2, height-1));",renderer)
        extra={name:(SRC/name).read_text() for name in pins if name.startswith("Lumia")}
        old=execute(old_processing,old_renderer,extra).splitlines()
        new=execute(processing,renderer,extra).splitlines()
        self.assertEqual(len(old),len(new))
        total_saved=0; total_elements=0
        for a,b in zip(old,new):
            x=a.split(";"); y=b.split(";")
            self.assertEqual(x[:3],y[:3]) # first raw-float and final float+ARGB hashes
            calls=int(x[3])-int(y[3])
            elements=int(x[4])-int(y[4])
            self.assertGreaterEqual(calls,0)
            self.assertGreaterEqual(elements,0)
            total_saved+=calls; total_elements+=elements
        a=old[-1].split(";"); b=new[-1].split(";")
        self.assertEqual(a[0],"31,1024,0,0,false,false")
        self.assertEqual(int(a[3])-int(b[3]),12) # two Avg stages, six redundant prewarms each
        self.assertEqual(int(a[4])-int(b[4]),12*31*128)
        self.assertGreater(total_saved,0)
        print(f"actual extracted NR cases={len(old)} calls avoided={total_saved} fixture int elements avoided={total_elements}")
        print(f"four-worker sample calls={a[3]}->{b[3]} int elements={a[4]}->{b[4]}")
if __name__=="__main__":unittest.main()
