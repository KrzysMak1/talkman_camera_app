// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;

import static org.junit.Assert.*;

/** Owner-local synthetic image comparison; no camera/media/permission use. */
@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion=26)
public final class LumiaArcCubicInstrumentedTest {
    @Test public void ordinaryOpaqueBitmapScaleAndEncode() throws Exception {
        Method method=LumiaWindowsArc.class.getDeclaredMethod("cubicZoomBitmap",Bitmap.class,int.class,int.class);
        method.setAccessible(true);
        Bitmap source=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888);
        source.setHasAlpha(false);source.setDensity(240);
        source.eraseColor(0xff1159e7);
        Bitmap scaled=null,decoded=null;
        try {
            scaled=(Bitmap)method.invoke(null,source,96,96);
            assertNotNull(scaled);
            assertEquals(96,scaled.getWidth());assertEquals(96,scaled.getHeight());
            assertEquals(source.getDensity(),scaled.getDensity());
            assertFalse(source.isRecycled());assertFalse(scaled.hasAlpha());
            assertEquals(0xff1159e7,source.getPixel(32,32));
            assertEquals(0xff1159e7,scaled.getPixel(0,0));
            assertEquals(0xff1159e7,scaled.getPixel(48,48));
            assertEquals(0xff1159e7,scaled.getPixel(95,95));
            ByteArrayOutputStream jpeg=new ByteArrayOutputStream();
            assertTrue(scaled.compress(Bitmap.CompressFormat.JPEG,95,jpeg));
            byte[] data=jpeg.toByteArray();decoded=BitmapFactory.decodeByteArray(data,0,data.length);
            assertNotNull(decoded);
            assertEquals(96,decoded.getWidth());assertEquals(96,decoded.getHeight());
        } finally {
            if(decoded!=null)decoded.recycle();
            if(scaled!=null)scaled.recycle();
            source.recycle();
        }
    }

    @Test public void ordinaryDefaultJpegOverloadKeepsBytes() throws Exception {
        Method old=LumiaWindowsArc.class.getDeclaredMethod("jpegFor",YuvImage.class,Rect.class,
                int.class,int.class,String.class,long.class,String.class);
        Method next=LumiaWindowsArc.class.getDeclaredMethod("jpegFor",YuvImage.class,Rect.class,
                int.class,int.class,String.class,long.class,String.class,boolean.class);
        old.setAccessible(true);next.setAccessible(true);
        byte[] source=new byte[64*64*3/2];
        for(int i=0;i<64*64;i++) source[i]=(byte)(16+(i*29^(i>>>4))%220);
        java.util.Arrays.fill(source,64*64,source.length,(byte)128);
        YuvImage one=new YuvImage(source,ImageFormat.NV21,64,64,null);
        YuvImage two=new YuvImage(source,ImageFormat.NV21,64,64,null);
        byte[] a=(byte[])old.invoke(null,one,new Rect(0,0,64,64),96,96,"0",0L,"ARC");
        byte[] b=(byte[])next.invoke(null,two,new Rect(0,0,64,64),96,96,"0",0L,"ARC",false);
        assertTrue(a.length>0);assertArrayEquals(a,b);
    }
}
