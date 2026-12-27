// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Actual stock NR Android Bitmap pipeline, generated JPEG fixtures only.
 * Does not start an application Activity or a camera. */
@RunWith(AndroidJUnit4.class)
public final class LumiaNrPipelineInstrumentedTest {
    private static final String TAG="LumiaNrPipelineTest";
    private static final int WIDTH=640,HEIGHT=480,FRAMES=4;

    private enum Options {
        LEGACY, ALL_OFF, TEMPORAL, HIGHLIGHT, SHARPEN, CHROMA
    }

    private static final class Result {
        final int width,height;
        final int[] pixels;
        Result(int width,int height,int[] pixels) {
            this.width=width;this.height=height;this.pixels=pixels;
        }
    }

    private static byte[] digest(byte[] jpeg) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(jpeg);
    }

    private static int clamp(int x) { return Math.max(0,Math.min(255,x)); }

    /** Deterministic known artificial scene, not an optical camera model. */
    private static byte[] fixture(boolean mixed,int frame) {
        Bitmap bitmap=Bitmap.createBitmap(WIDTH,HEIGHT,Bitmap.Config.ARGB_8888);
        try {
            int[] pixels=new int[WIDTH*HEIGHT];
            for(int y=0;y<HEIGHT;y++) for(int x=0;x<WIDTH;x++) {
                int r=84,g=84,b=84;
                if(mixed) {
                    int detail=((x/13+y/19)%2)*36 + ((x*3+y*5)%11);
                    r=42+detail;g=38+detail;b=30+detail;
                    if(x>=WIDTH*3/4 && y<HEIGHT/3) {r=252;g=250;b=248;}
                    if(x<WIDTH/4 && y>=HEIGHT/2) {r=130;g=55;b=35;}
                    // Small shifted shape amid stationary detail, to exercise
                    // the existing alignment/deghosting route without posing a device claim.
                    if(x>=WIDTH/2+frame*4 && x<WIDTH/2+40+frame*4 &&
                            y>=HEIGHT/2 && y<HEIGHT/2+48) {r=155;g=140;b=110;}
                }
                int variation=mixed ? ((x*7+y*11+frame*13)%7)-3 : 0;
                pixels[y*WIDTH+x]=0xff000000|(clamp(r+variation)<<16)|
                        (clamp(g-variation)<<8)|clamp(b+variation);
            }
            bitmap.setPixels(pixels,0,WIDTH,0,0,WIDTH,HEIGHT);
            ByteArrayOutputStream sink=new ByteArrayOutputStream();
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG,95,sink));
            return sink.toByteArray();
        } finally {
            bitmap.recycle();
        }
    }

    private static void recycleIfOwned(Bitmap bitmap) {
        if(bitmap!=null && !bitmap.isRecycled()) bitmap.recycle();
    }

    private static Result render(List<byte[]> jpegs, Options options,
                                 int iso, long exposureNs) throws Exception {
        HDRProcessor processor=new HDRProcessor(InstrumentationRegistry.getInstrumentation().getTargetContext(),false);
        HDRProcessor.AvgData avg=null;
        Bitmap first=null, second=null, output=null;
        try {
            int sample=processor.getAvgSampleSize(iso, exposureNs);
            first=ImageUtils.loadBitmap(jpegs.get(0),false,sample);
            second=ImageUtils.loadBitmap(jpegs.get(1),false,sample);
            assertNotNull(first);assertNotNull(second);
            int width=first.getWidth(),height=first.getHeight();
            assertEquals(width,second.getWidth());assertEquals(height,second.getHeight());
            if(options==Options.LEGACY)
                avg=processor.processAvg(first,second,1.0f,iso,exposureNs,1.0f);
            else
                avg=processor.processAvg(first,second,1.0f,iso,exposureNs,1.0f,options==Options.TEMPORAL);
            assertNotNull(avg);
            assertTrue(second.isRecycled());
            assertFalse(first.isRecycled());

            for(int i=2;i<jpegs.size();i++) {
                Bitmap next=ImageUtils.loadBitmap(jpegs.get(i),false,sample);
                assertNotNull(next);
                try {
                    assertEquals(width,next.getWidth());
                    assertEquals(height,next.getHeight());
                    processor.updateAvg(avg,width,height,next,(float)i,iso,exposureNs,1.0f);
                    assertTrue(next.isRecycled());
                } finally {
                    recycleIfOwned(next);
                }
            }

            if(options==Options.LEGACY)
                output=processor.avgBrighten(avg,width,height,iso,exposureNs);
            else
                output=processor.avgBrighten(avg,width,height,iso,exposureNs,
                        options==Options.HIGHLIGHT,options==Options.SHARPEN,options==Options.CHROMA);
            assertNotNull(output);
            assertEquals(width,output.getWidth());assertEquals(height,output.getHeight());
            int[] pixels=new int[width*height];
            output.getPixels(pixels,0,width,0,0,width,height);
            for(int pixel:pixels) assertEquals(255,(pixel>>>24)&255);
            avg.destroy();
            avg=null;
            assertTrue(first.isRecycled());
            return new Result(width,height,pixels);
        } finally {
            if(output!=null) output.recycle();
            if(avg!=null) avg.destroy();
            recycleIfOwned(first);
            recycleIfOwned(second);
            processor.onDestroy();
        }
    }

    private static void observe(String scene,Options option,Result baseline,Result candidate) {
        assertEquals(baseline.width,candidate.width);
        assertEquals(baseline.height,candidate.height);
        assertEquals(baseline.pixels.length,candidate.pixels.length);
        int changed=0,maxDelta=0;
        for(int i=0;i<baseline.pixels.length;i++) {
            int a=baseline.pixels[i],b=candidate.pixels[i];
            if(a!=b) changed++;
            for(int shift=0;shift<=16;shift+=8)
                maxDelta=Math.max(maxDelta,Math.abs(((a>>>shift)&255)-((b>>>shift)&255)));
        }
        // Only aggregate observation. No arbitrary fixture is guaranteed to
        // trigger a given algorithm or establish photo quality.
        Log.i(TAG,scene+" "+option+" totalPixels="+baseline.pixels.length+
                " changedPixels="+changed+" maxChannelDelta="+maxDelta);
    }

    @Test public void actualStockNrPipelineOptions() throws Exception {
        for(boolean mixed:new boolean[]{false,true}) {
            List<byte[]> jpegs=new ArrayList<>();
            List<byte[]> sourceHashes=new ArrayList<>();
            for(int frame=0;frame<FRAMES;frame++) {
                byte[] source=fixture(mixed,frame);
                jpegs.add(source);
                sourceHashes.add(digest(source));
            }
            int iso=mixed?1600:100;
            long exposureNs=mixed?50_000_000L:10_000_000L;
            Result legacy=render(jpegs,Options.LEGACY,iso,exposureNs);
            Result allOff=render(jpegs,Options.ALL_OFF,iso,exposureNs);
            assertEquals(legacy.width,allOff.width);
            assertEquals(legacy.height,allOff.height);
            assertArrayEquals(legacy.pixels, allOff.pixels);
            for(Options option:new Options[]{Options.TEMPORAL,Options.HIGHLIGHT,Options.SHARPEN,Options.CHROMA}) {
                Result candidate=render(jpegs,option,iso,exposureNs);
                observe(mixed?"mixed":"flat",option,allOff,candidate);
                for(int i=0;i<jpegs.size();i++)
                    assertArrayEquals(sourceHashes.get(i),digest(jpegs.get(i)));
            }
        }
    }
}
