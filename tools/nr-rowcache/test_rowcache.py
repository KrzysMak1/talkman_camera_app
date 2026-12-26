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

SEED_RENDERER = [
    (
'''        private final boolean temporalTaper;

        final int radius = 2;''',
'''        private final boolean temporalTaper;
        private final boolean seedFromOriginal;

        final int radius = 2;''',
    ),
    (
'''                         float wiener_C, float wiener_C_cutoff, boolean temporalTaper) {
            this.temporalTaper = temporalTaper;
            this.pixels_rgbf = pixels_rgbf;''',
'''                         float wiener_C, float wiener_C_cutoff, boolean temporalTaper) {
            this(pixels_rgbf, bitmap_new, bitmap_orig, width, height, offset_x_new, offset_y_new,
                    avg_factor, wiener_C, wiener_C_cutoff, temporalTaper, false);
        }

        AvgApplyFunction(float [] pixels_rgbf, Bitmap bitmap_new, Bitmap bitmap_orig, int width,
                         int height, int offset_x_new, int offset_y_new, float avg_factor,
                         float wiener_C, float wiener_C_cutoff, boolean temporalTaper,
                         boolean seedFromOriginal) {
            this.temporalTaper = temporalTaper;
            this.seedFromOriginal = seedFromOriginal;
            this.pixels_rgbf = pixels_rgbf;''',
    ),
    (
'''                int orig_cache_y = overlap ? Math.min(first_y+2, height-1) : 0;''',
'''                // The first-pair seed reads the original even in unaligned rows.
                int orig_cache_y = seedFromOriginal ? Math.min(start_y+2, height-1) :
                        overlap ? Math.min(first_y+2, height-1) : 0;''',
    ),
    (
'''                    if( pixels != null ) {
                        for(int x=off_x;x<off_x+this_width;x++,c++,pixels_rgbf_indx+=3) {
                            // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()
                            int color = pixels[c];''',
'''                    if( pixels != null || seedFromOriginal ) {
                        final int [] seed_pixels;
                        int seed_index;
                        if( pixels != null ) {
                            seed_pixels = pixels;
                            seed_index = c;
                        }
                        else {
                            fast_bitmap_orig[thread_index].getPixel(0, Math.min(y+2, height-1));
                            seed_pixels = fast_bitmap_orig[thread_index].getCachedPixelsI();
                            seed_index = (y-fast_bitmap_orig[thread_index].getCacheY())*width+off_x;
                        }
                        for(int x=off_x;x<off_x+this_width;x++,c++,pixels_rgbf_indx+=3) {
                            // this code is performance critical; note it's faster to avoid calls to Color.red/green/blue()
                            int color = seed_pixels[seed_index++];''',
    ),
    (
'''                    // else leave pixels_rgbf unchanged for this row''',
'''                    // else leave the existing floating-point result unchanged for this row''',
    ),
    (
'''                    if( pixels != null ) {
                        // read from integer format
                        int color = pixels[c++];
                        pixel_avg_fr = (float)((color >> 16) & 0xFF);''',
'''                    if( pixels != null || seedFromOriginal ) {
                        // The first-pair seed may share its existing original halo cache.
                        int color = pixels != null ? pixels[c++] :
                                bitmap_orig_cache_pixels[y_rel_bitmap_orig_cache*width+x];
                        pixel_avg_fr = (float)((color >> 16) & 0xFF);''',
    ),
]
SEED_HDR = [
    (
'''            JavaImageFunctionsHDR.AvgApplyFunction function = new JavaImageFunctionsHDR.AvgApplyFunction(pixels_rgbf_out, bitmap_new, bitmap_orig, width, height, offsets_x[1], offsets_y[1], avg_factor, wiener_C, wiener_C_cutoff, temporalTaper);
            JavaImageProcessing.applyFunction(function, bitmap_avg, null, 0, 0, width, height);''',
'''            // The first integer seed may read its identical retained original cache;
            // subsequent floating-point updates and any other input keep the old path.
            boolean seedFromOriginal = !floating_point && bitmap_avg != null && bitmap_avg == bitmap_orig;
            JavaImageFunctionsHDR.AvgApplyFunction function = new JavaImageFunctionsHDR.AvgApplyFunction(pixels_rgbf_out, bitmap_new, bitmap_orig, width, height, offsets_x[1], offsets_y[1], avg_factor, wiener_C, wiener_C_cutoff, temporalTaper, seedFromOriginal);
            JavaImageProcessing.applyFunction(function, seedFromOriginal ? null : bitmap_avg, null, 0, 0, width, height);''',
    ),
]

MEDIAN_REUSE = [
    (
'''            RGBf_luminance [] rgbf_luminances = new RGBf_luminance[5];
            for(int i=0;i<rgbf_luminances.length;i++) {
                rgbf_luminances[i] = new RGBf_luminance();
            }
            for(int y=off_y,c=0;y<off_y+this_height;y++) {''',
'''            RGBf_luminance top = new RGBf_luminance();
            RGBf_luminance left = new RGBf_luminance();
            RGBf_luminance centre = new RGBf_luminance();
            RGBf_luminance right = new RGBf_luminance();
            RGBf_luminance bottom = new RGBf_luminance();
            RGBf_luminance [] rgbf_luminances = new RGBf_luminance[5];
            final int first_median_x = Math.max(off_x, 1);
            for(int y=off_y,c=0;y<off_y+this_height;y++) {''',
    ),
    (
'''                        rgbf_luminances[0].setRGB(pixels_in_rgbf, x, y-1, width);
                        rgbf_luminances[1].setRGB(pixels_in_rgbf, x-1, y, width);
                        rgbf_luminances[2].setRGB(fr, fg, fb);
                        rgbf_luminances[3].setRGB(pixels_in_rgbf, x+1, y, width);
                        rgbf_luminances[4].setRGB(pixels_in_rgbf, x, y+1, width);''',
'''                        // The immutable input's previous centre and right sample
                        // become the next left and centre. Reset at each row.
                        if( x == first_median_x ) {
                            left.setRGB(pixels_in_rgbf, x-1, y, width);
                            centre.setRGB(fr, fg, fb);
                        }
                        else {
                            RGBf_luminance recycled = left;
                            left = centre;
                            centre = right;
                            right = recycled;
                        }
                        right.setRGB(pixels_in_rgbf, x+1, y, width);
                        top.setRGB(pixels_in_rgbf, x, y-1, width);
                        bottom.setRGB(pixels_in_rgbf, x, y+1, width);

                        // The median network swaps references. Restore its exact
                        // original top/left/centre/right/bottom order (including ties).
                        rgbf_luminances[0] = top;
                        rgbf_luminances[1] = left;
                        rgbf_luminances[2] = centre;
                        rgbf_luminances[3] = right;
                        rgbf_luminances[4] = bottom;''',
    ),
]

def undo_seed(text, pairs):
    for old,new in reversed(pairs):
        if text.count(new)!=1: raise AssertionError('seed source fragment differs')
        text=text.replace(new,old)
    return text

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

def execute(processing,renderer,extra_sources,seed=False,median_probe=False):
    with tempfile.TemporaryDirectory() as td:
        tmp=Path(td)
        probe_name="MedianProbe" if median_probe else "RowCacheProbe"
        probe=(Path(__file__).parent/(probe_name+".java")).read_text()
        extracted=extract(renderer)
        if median_probe:
            # Host fixture instrumentation only; no counter in production.
            a="public class JavaImageFunctionsHDR {"
            b="        void setRGB(float fr, float fg, float fb) {"
            assert extracted.count(a)==1 and extracted.count(b)==1
            extracted=extracted.replace(a,a+"\n    static final java.util.concurrent.atomic.AtomicLong medianSampleLoads=new java.util.concurrent.atomic.AtomicLong();")
            extracted=extracted.replace(b,b+"\n            medianSampleLoads.incrementAndGet();")
        if seed:
            a="merged,next,orig,w,h,dx,dy,1f,2000f,8000f,taper);"
            b="JavaImageProcessing.applyFunction(first,orig,null,0,0,w,h);"
            assert probe.count(a)==1 and probe.count(b)==1
            probe=probe.replace(a,"merged,next,orig,w,h,dx,dy,1f,2000f,8000f,taper,true);")
            probe=probe.replace(b,"JavaImageProcessing.applyFunction(first,null,null,0,0,w,h);")
        files={"JavaImageProcessing.java":processing,"JavaImageFunctionsHDR.java":extracted,
               "Bitmap.java":BITMAP,"Log.java":LOG,"MyDebug.java":MYDEBUG,
               probe_name+".java":probe}
        files.update(extra_sources)
        for name,data in files.items(): (tmp/name).write_text(data)
        subprocess.run(["java","--module","jdk.compiler/com.sun.tools.javac.Main","-d",str(tmp),
                        *[str(tmp/name) for name in files]],check=True)
        return subprocess.check_output(["java","-cp",str(tmp),"net.sourceforge.opencamera."+probe_name],text=True)

class RowCacheTest(unittest.TestCase):
    def test_exact_source_and_full_neutral_pipeline(self):
        processing=(SRC/"JavaImageProcessing.java").read_text()
        renderer=undo_seed(undo_seed((SRC/"JavaImageFunctionsHDR.java").read_text(),MEDIAN_REUSE),SEED_RENDERER)
        hdr=undo_seed((SRC/"HDRProcessor.java").read_text(),SEED_HDR)
        self.assertEqual(blob(renderer),"6b16794b16686b29298c5f867210e7f144ebfa7e")
        self.assertEqual(blob(hdr),"44253d8260e486e3a73fd681d99da1eccda51f00")
        self.assertEqual(processing.count(NEW_PROCESSING),1)
        self.assertEqual(renderer.count(NEW_AVG),1)
        old_processing=processing.replace(NEW_PROCESSING,OLD_PROCESSING)
        old_renderer=renderer.replace(NEW_AVG,OLD_AVG)
        self.assertEqual(blob(old_processing),"6dff2d6ff16e992ab52ab855996b26cf7f7814ec")
        self.assertEqual(blob(old_renderer),"11764471169ee4412c7b9c5b38e088bf750b2a59")
        pins={"ImageSaver.java":"39c04ad39e7cb59083e4f9fc8884cc658bac6fde",
              "LumiaNrTemporal.java":"81050629f2df451b54624f4021ee90e99894a8f5",
              "LumiaNrSharpen.java":"3b5ade3664044c8efa240491e70519c309cfe99e",
              "LumiaNrChroma.java":"fb30066642e69787fc14d9d7823562aca25fcfde"}
        for path,sha in pins.items(): self.assertEqual(blob((SRC/path).read_text()),sha)
        self.assertIn("JavaImageProcessing.applyFunction(function, bitmap_avg, null, 0, 0, width, height);",
                      hdr)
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
    def test_seed_original_cache_full_neutral_pipeline(self):
        processing=(SRC/"JavaImageProcessing.java").read_text()
        renderer=undo_seed((SRC/"JavaImageFunctionsHDR.java").read_text(),MEDIAN_REUSE)
        hdr=(SRC/"HDRProcessor.java").read_text()
        old_renderer=undo_seed(renderer,SEED_RENDERER)
        old_hdr=undo_seed(hdr,SEED_HDR)
        self.assertEqual(blob(old_renderer),"6b16794b16686b29298c5f867210e7f144ebfa7e")
        self.assertEqual(blob(old_hdr),"44253d8260e486e3a73fd681d99da1eccda51f00")
        self.assertEqual(blob(processing),"7f4b5a1fd7eb843ab74823fad09ead005cca8226")
        self.assertIn("bitmap_orig = bitmap_avg;",hdr)
        self.assertIn("!floating_point && bitmap_avg != null && bitmap_avg == bitmap_orig",hdr)
        self.assertIn("seedFromOriginal ? null : bitmap_avg",hdr)
        self.assertIn("if( bitmap != null )\n                this.input = new CachedBitmap",processing)
        self.assertIn("if( input == null && output == null )",processing)
        self.assertIn("return Math.min(64, height);",processing)
        extra={name:(SRC/name).read_text() for name in
               ("LumiaNrTemporal.java","LumiaNrSharpen.java","LumiaNrChroma.java")}
        old=execute(processing,old_renderer,extra).splitlines()
        fallback=execute(processing,renderer,extra).splitlines()
        self.assertEqual(fallback,old) # unchanged prior constructors and float updates
        new=execute(processing,renderer,extra,seed=True).splitlines()
        self.assertEqual(len(old),len(new))
        total_saved=0; total_elements=0; modeled_input_elements=0
        for a,b in zip(old,new):
            x=a.split(";"); y=b.split(";")
            self.assertEqual(x[:3],y[:3])
            calls=int(x[3])-int(y[3])
            elements=int(x[4])-int(y[4])
            self.assertGreaterEqual(calls,0)
            self.assertGreaterEqual(elements,0)
            total_saved+=calls; total_elements+=elements
            w,h=map(int,x[0].split(",")[:2])
            workers=4 if h>=16 else 1
            modeled_input_elements+=sum(w*min(64,(i+1)*h//workers-i*h//workers)
                                        for i in range(workers))
        a=old[-1].split(";"); b=new[-1].split(";")
        self.assertEqual(a[0],"31,1024,0,0,false,false")
        self.assertEqual(int(a[3])-int(b[3]),16)
        self.assertEqual(int(a[4])-int(b[4]),31*1024)
        self.assertGreater(total_saved,0)
        print(f"seed cases={len(old)} calls avoided={total_saved} fixture int elements avoided={total_elements}")
        print(f"modeled first-stage input cache int elements avoided across cases={modeled_input_elements}")
        print(f"four-worker sample calls={a[3]}->{b[3]} int elements={a[4]}->{b[4]}; input cache elements={4*31*64}->0")
    def test_median_reuse_full_pipeline_and_neutral_ties(self):
        processing=(SRC/"JavaImageProcessing.java").read_text()
        renderer=(SRC/"JavaImageFunctionsHDR.java").read_text()
        old_renderer=undo_seed(renderer,MEDIAN_REUSE)
        self.assertEqual(blob(old_renderer),"7acf63acf7d2da4d78bda1d11282bcbb26ab4db7")
        self.assertEqual(blob(processing),"7f4b5a1fd7eb843ab74823fad09ead005cca8226")
        self.assertEqual(blob((SRC/"HDRProcessor.java").read_text()),"afd4b387244d32bb5fe805df2e84234e5236570d")
        extra={name:(SRC/name).read_text() for name in
               ("LumiaNrTemporal.java","LumiaNrSharpen.java","LumiaNrChroma.java")}
        old=execute(processing,old_renderer,extra,seed=True).splitlines()
        new=execute(processing,renderer,extra,seed=True).splitlines()
        self.assertEqual(old,new) # exact complete pipeline hashes AND modeled getPixels counts
        baseline=execute(processing,old_renderer,extra,median_probe=True).splitlines()
        candidate=execute(processing,renderer,extra,median_probe=True).splitlines()
        self.assertEqual(len(baseline),len(candidate))
        total_old=0; total_new=0
        for a,b in zip(baseline,candidate):
            x=a.split(";"); y=b.split(";")
            self.assertEqual(x[:2],y[:2]) # exact immutable input + rendered ARGB hash
            self.assertEqual(x[3:],y[3:])
            self.assertEqual(int(x[2]),int(x[3]))
            self.assertEqual(int(y[2]),int(y[4]))
            total_old+=int(x[2]); total_new+=int(y[2])
        self.assertGreater(total_old,total_new)
        a=baseline[-1].split(";"); b=candidate[-1].split(";")
        self.assertEqual(a[0],"403,33,1,1.0,false,false")
        self.assertEqual(int(a[2]),5*401*31)
        self.assertEqual(int(b[2]),(5+3*400)*31)
        print(f"median complete pipeline cases={len(old)} neutral render cases={len(baseline)}")
        print(f"median fixture setRGB calls={total_old}->{total_new} sample={a[2]}->{b[2]}")
if __name__=="__main__":unittest.main()
