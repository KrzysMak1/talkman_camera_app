// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.os.SystemClock;
import android.util.Log;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.LargeTest;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** Explicit synthetic Android YuvImage qualification, not a capture path.
 * Inspired by Arco's (Lorenzo Giannoccaro) parallel JPEG approach; no donor
 * code/calibration or user image data. No camera, files or media permissions. */
@RunWith(AndroidJUnit4.class)
public final class LumiaYuvStripInstrumentedTest {
    private static final String TAG="LumiaYuvStripTest";
    private static final int QUALITY=95, MAX_ENCODED=32*1024*1024;

    /** Ordinary userdebug instrumentation, bounded small synthetic frames. */
    @Test public void actualAndroidYuvImageSmallCrops() throws Exception {
        qualify(256,192,256,256,new Rect(0,0,256,192),false);
        qualify(320,240,336,344,new Rect(14,10,156,140),true);
        qualify(320,240,320,320,new Rect(30,18,288,210),true);
        qualify(5360,144,5360,5360,new Rect(8,4,5352,136),true);
    }

    /** Explicit additional owner test for current public rear JPEG crop
     * dimensions; may be resource intensive, never run in a default test. */
    @LargeTest @Test public void actualAndroidYuvImageFullCropsOptIn() throws Exception {
        Assume.assumeTrue("explicit -e lumiaFullCrop 1 required",
                "1".equals(InstrumentationRegistry.getArguments().getString("lumiaFullCrop")));
        Assume.assumeTrue("full synthetic test requires >=256 MiB app heap",
                Runtime.getRuntime().maxMemory() >= 256L*1024*1024);
        qualify(5344,3744,5344,5344,new Rect(176,0,5168,3744),true);
        qualify(5344,3744,5344,5344,new Rect(0,368,5344,3376),true);
    }

    private static byte[] neutralFrame(int w,int h,int ys,int vs,boolean colour) {
        byte[] frame=new byte[ys*h+vs*(h/2)];
        java.util.Arrays.fill(frame,(byte)0xab); // unused stride padding is non-image data
        for (int y=0;y<h;y++) for (int x=0;x<w;x++)
            frame[y*ys+x]=(byte)(16+((x*3+y*5+(x/16+y/16)%2*23)%220));
        int base=ys*h;
        for (int y=0;y<h/2;y++) for (int x=0;x<w;x+=2) {
            frame[base+y*vs+x]=(byte)(colour ? 96+(x/8+y/8)%65 : 128); // V
            frame[base+y*vs+x+1]=(byte)(colour ? 96+(x/16+2*y/8)%65 : 128); // U
        }
        return frame;
    }

    private static byte[] digest(byte[] source) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(source);
    }

    /** Android native encoder writes into a bounded temporary stream. Aggregate
     * encoded byte budget, not a guarantee of total process memory usage. */
    private static final class BudgetOutput extends OutputStream {
        final ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        final AtomicInteger budget;
        BudgetOutput(AtomicInteger budget){this.budget=budget;}
        void reserve(int n) throws IOException {
            if (n<0) throw new IOException("invalid encoded count");
            for (;;) {
                int old=budget.get();
                if (n>MAX_ENCODED-old) throw new IOException("encoded JPEG budget");
                if (budget.compareAndSet(old,old+n)) return;
            }
        }
        @Override public void write(int value)throws IOException { reserve(1);bytes.write(value); }
        @Override public void write(byte[] b,int at,int len)throws IOException {reserve(len);bytes.write(b,at,len);}
        byte[] complete(){return bytes.toByteArray();}
    }

    private static byte[] nativeEncode(byte[] nv21,int w,int h,int[] strides,Rect wanted,
                                       AtomicInteger budget) throws Exception {
        YuvImage image=new YuvImage(nv21,ImageFormat.NV21,w,h,strides);
        Rect request=new Rect(wanted); // never pass the caller's mutable Rect
        BudgetOutput out=new BudgetOutput(budget);
        assertTrue("actual YuvImage.compressToJpeg",image.compressToJpeg(request,QUALITY,out));
        assertEquals("crop should not be rounded for the qualified even window",wanted,request);
        byte[] result=out.complete();assertTrue(result.length>0);
        return result;
    }

    private static final class Encoded {
        final byte[] jpeg;
        final long copyNs,encodeNs;
        Encoded(byte[] jpeg,long copyNs,long encodeNs){this.jpeg=jpeg;this.copyNs=copyNs;this.encodeNs=encodeNs;}
    }

    private static final class Candidate {
        final byte[] jpeg;
        final long wallNs,copyNs,encodeNs,joinNs;
        final int strips,interval;
        Candidate(byte[] jpeg,long wallNs,long copyNs,long encodeNs,long joinNs,int strips,int interval){
            this.jpeg=jpeg;this.wallNs=wallNs;this.copyNs=copyNs;this.encodeNs=encodeNs;
            this.joinNs=joinNs;this.strips=strips;this.interval=interval;
        }
    }

    /** Test-only actual parallel producer: no workers share a mutable encoder,
     * Rect, NV21 strip or stream. They only read the immutable synthetic frame. */
    private static Candidate nativeStrips(byte[] source,int fw,int fh,int ys,int vs,Rect window) throws Exception {
        final int w=window.width(),h=window.height(),cropLeft=window.left,cropTop=window.top;
        int[] heights=LumiaStripJpeg.planHeights(w,h,4);
        assertNotNull("qualified strip plan",heights);
        AtomicInteger budget=new AtomicInteger();
        List<Future<Encoded>> futures=new ArrayList<>();
        ExecutorService workers=Executors.newFixedThreadPool(Math.min(4,heights.length));
        long started=SystemClock.elapsedRealtimeNanos(),deadline=started+TimeUnit.SECONDS.toNanos(90);
        List<byte[]> parts=new ArrayList<>();long copyNs=0,encodeNs=0;
        try {
            int y0=0;
            for (int height:heights) {
                final int relativeTop=y0,stripHeight=height;
                futures.add(workers.submit(() -> {
                    long t=SystemClock.elapsedRealtimeNanos();
                    byte[] packed=LumiaNv21Strip.copy(source,fw,fh,ys,vs,
                            cropLeft,cropTop,w,h,relativeTop,stripHeight);
                    long copied=SystemClock.elapsedRealtimeNanos();
                    assertNotNull("exact packed Y/VU strip",packed);
                    byte[] jpeg=nativeEncode(packed,w,stripHeight,null,new Rect(0,0,w,stripHeight),budget);
                    return new Encoded(jpeg,copied-t,SystemClock.elapsedRealtimeNanos()-copied);
                }));
                y0+=height;
            }
            assertEquals(h,y0);
            for (Future<Encoded> f:futures) {
                long remaining=deadline-SystemClock.elapsedRealtimeNanos();
                assertTrue("synthetic strip encoding deadline",remaining>0);
                Encoded e=f.get(remaining,TimeUnit.NANOSECONDS);
                parts.add(e.jpeg);copyNs+=e.copyNs;encodeNs+=e.encodeNs;
            }
        } finally {
            for (Future<Encoded> f:futures) if (!f.isDone()) f.cancel(true);
            workers.shutdownNow();
            assertTrue("synthetic encoder workers terminated",workers.awaitTermination(5,TimeUnit.SECONDS));
        }
        long joinedAt=SystemClock.elapsedRealtimeNanos();
        byte[] candidate=LumiaStripJpeg.join(parts,w,h);
        long done=SystemClock.elapsedRealtimeNanos();
        assertNotNull("actual Android strips must satisfy strict baseline entropy/header qualification",candidate);
        return new Candidate(candidate,joinedAt-started,copyNs,encodeNs,done-joinedAt,
                heights.length,((w+15)/16)*(heights[0]/16));
    }

    private static final class Header {
        final byte[] normalized;
        final int dri;
        Header(byte[] normalized,int dri){this.normalized=normalized;this.dri=dri;}
    }

    /** Independent header comparison to real native full encode; DRI is the
     * only permitted header addition in the assembled JPEG. */
    private static Header headerWithoutDri(byte[] jpeg) {
        assertTrue(jpeg.length>=4 && (jpeg[0]&255)==255 && (jpeg[1]&255)==216);
        ByteArrayOutputStream out=new ByteArrayOutputStream();out.write(jpeg,0,2);
        int dri=-1;
        for (int p=2;p<jpeg.length;) {
            assertTrue(p<=jpeg.length-4 && (jpeg[p]&255)==255);
            int marker=jpeg[p+1]&255,len=(jpeg[p+2]&255)*256+(jpeg[p+3]&255);
            assertTrue(len>=2&&len<=jpeg.length-p-2);
            if (marker==0xdd) {
                assertEquals(4,len);assertEquals(-1,dri);
                dri=(jpeg[p+4]&255)*256+(jpeg[p+5]&255);
            } else out.write(jpeg,p,len+2);
            p+=len+2;
            if (marker==0xda) return new Header(out.toByteArray(),dri);
        }
        throw new AssertionError("missing real SOS");
    }

    /** Decode sequentially; hash every exact ARGB pixel in scan order, avoiding
     * holding two large bitmaps at once in the full-size optional test. */
    private static byte[] decodePixels(byte[] jpeg,int w,int h) throws Exception {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inScaled=false;options.inPreferredConfig=Bitmap.Config.ARGB_8888;
        Bitmap decoded=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,options);
        assertNotNull("actual Android JPEG decode",decoded);
        try {
            assertEquals(w,decoded.getWidth());assertEquals(h,decoded.getHeight());
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            int[] row=new int[w];byte[] argb=new byte[w*4];
            for (int y=0;y<h;y++) {
                decoded.getPixels(row,0,w,0,y,w,1);
                for (int x=0;x<w;x++) {
                    int pix=row[x],i=x*4;
                    argb[i]=(byte)(pix>>>24);argb[i+1]=(byte)(pix>>>16);
                    argb[i+2]=(byte)(pix>>>8);argb[i+3]=(byte)pix;
                }
                md.update(argb);
            }
            return md.digest();
        } finally { decoded.recycle(); }
    }

    private static double ms(long ns){return ns/1_000_000.0;}

    private static void qualify(int fw,int fh,int ys,int vs,Rect crop,boolean colour) throws Exception {
        byte[] source=neutralFrame(fw,fh,ys,vs,colour);
        byte[] before=digest(source);
        int[] strides=(ys==fw&&vs==fw)?null:new int[]{ys,vs};
        long start=SystemClock.elapsedRealtimeNanos();
        byte[] reference=nativeEncode(source,fw,fh,strides,crop,new AtomicInteger());
        long fullNs=SystemClock.elapsedRealtimeNanos()-start;
        Candidate candidate=nativeStrips(source,fw,fh,ys,vs,crop);
        assertArrayEquals("synthetic original frame unchanged",before,digest(source));
        Header fullHeader=headerWithoutDri(reference),joinedHeader=headerWithoutDri(candidate.jpeg);
        assertEquals("reference should have no DRI",-1,fullHeader.dri);
        assertEquals("joined actual DRI",candidate.interval,joinedHeader.dri);
        start=SystemClock.elapsedRealtimeNanos();
        byte[] refPixels=decodePixels(reference,crop.width(),crop.height());
        byte[] joinedPixels=decodePixels(candidate.jpeg,crop.width(),crop.height());
        long decodeNs=SystemClock.elapsedRealtimeNanos()-start;
        boolean headers=java.util.Arrays.equals(fullHeader.normalized,joinedHeader.normalized);
        boolean pixels=java.util.Arrays.equals(refPixels,joinedPixels);
        Log.i(TAG,"neutral frame="+fw+"x"+fh+" crop="+crop.toShortString()+" strides="+ys+"/"+vs+
                " strips="+candidate.strips+" full_ms="+ms(fullNs)+" strip_wall_ms="+ms(candidate.wallNs)+
                " strip_copy_sum_ms="+ms(candidate.copyNs)+" strip_encode_sum_ms="+ms(candidate.encodeNs)+
                " join_ms="+ms(candidate.joinNs)+" decode_both_ms="+ms(decodeNs)+
                " full_bytes="+reference.length+" joined_bytes="+candidate.jpeg.length+
                " headers_equal="+headers+" decoded_pixels_equal="+pixels);
        assertArrayEquals("actual full/strip header tables and geometry (DRI removed)",fullHeader.normalized,joinedHeader.normalized);
        assertArrayEquals("all exact decoded ARGB pixels on Android",refPixels,joinedPixels);
    }
}
