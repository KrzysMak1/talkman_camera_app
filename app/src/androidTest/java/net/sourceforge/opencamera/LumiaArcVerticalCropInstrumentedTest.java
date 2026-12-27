// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertTrue;

/** Owner-local synthetic encoder comparison; no camera/media/permission use. */
@RunWith(AndroidJUnit4.class)
public final class LumiaArcVerticalCropInstrumentedTest {
    private static byte[] encode(byte[] bytes,int width,int height,Rect crop) {
        YuvImage yuv=new YuvImage(bytes,ImageFormat.NV21,width,height,null);
        ByteArrayOutputStream stream=new ByteArrayOutputStream();
        assertTrue(yuv.compressToJpeg(crop,95,stream));
        return stream.toByteArray();
    }

    private static void compare(int width,int height,int top,int rows) throws Exception {
        int y=width*height;
        byte[] source=new byte[y+y/2];
        for (int i=0;i<y;i++) source[i]=(byte)(16+(i*29^(i>>>4))%220);
        for (int i=y;i<source.length;i++) source[i]=(byte)(96+(i*7^(i>>>3))%64);
        byte[] baseline=source.clone();
        LumiaArcJpeg.swapCrop(baseline,width,height,0,top,width,rows);
        byte[] packed=LumiaArcVerticalCrop.read((dst,at,count,position)->{
            System.arraycopy(source,(int)position,dst,at,count);
            return count;
        },width,height,0,top,width,rows,0);
        LumiaArcJpeg.swapCrop(packed,width,rows,0,0,width,rows);
        assertArrayEquals(encode(baseline,width,height,new Rect(0,top,width,top+rows)),
                encode(packed,width,rows,new Rect(0,0,width,rows)));
    }

    @Test public void ordinaryVerticalCropsKeepEncodedJpeg() throws Exception {
        compare(64,96,16,64);
        compare(128,128,32,64);
    }

    @Test public void ordinaryScaledArcKeepsEncodedJpeg() throws Exception {
        java.lang.reflect.Method method=LumiaWindowsArc.class.getDeclaredMethod(
                "jpegFor",YuvImage.class,Rect.class,int.class,int.class,String.class,long.class,String.class);
        method.setAccessible(true);
        // No camera, permission or real media access: deterministic synthetic NV21.
        int width=128,height=128,y=width*height;
        byte[] source=new byte[y+y/2];
        for (int i=0;i<y;i++) source[i]=(byte)(16+(i*29^(i>>>4))%220);
        for (int i=y;i<source.length;i++) source[i]=(byte)(96+(i*7^(i>>>3))%64);
        int[][] cases={{0,0,128,96,64,48},{0,32,128,96,64,32},{0,0,128,128,128,128}};
        for (String render:new String[]{"ARC","LLF"}) {
            for (int[] c:cases) {
                byte[] baseline=(byte[])method.invoke(null,new YuvImage(source,ImageFormat.NV21,width,height,null),
                        new Rect(c[0],c[1],c[2],c[3]),c[4],c[5],"0",0L,render);
                byte[] candidate=(byte[])method.invoke(null,new YuvImage(source,ImageFormat.NV21,width,height,null),
                        new Rect(c[0],c[1],c[2],c[3]),c[4],c[5],"2",0L,render);
                assertTrue(baseline.length>0);
                assertArrayEquals(baseline,candidate);
            }
        }
        java.lang.reflect.Method capacity=LumiaWindowsArc.class.getDeclaredMethod("jpegInitialCapacity",int.class,int.class);
        capacity.setAccessible(true);
        org.junit.Assert.assertEquals(65536,((Integer)capacity.invoke(null,128,96)).intValue());
        org.junit.Assert.assertEquals(2519424,((Integer)capacity.invoke(null,2592,1944)).intValue());
        org.junit.Assert.assertEquals(8388608,((Integer)capacity.invoke(null,5344,3744)).intValue());
    }
}
