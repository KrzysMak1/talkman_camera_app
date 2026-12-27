// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.system.Os;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Method;

import static org.junit.Assert.*;

/** Synthetic private-cache render only; actual encoder equality on Android. */
@RunWith(AndroidJUnit4.class)
public final class LumiaArcRectCropInstrumentedTest {
    private static byte[] encode(Method method, byte[] nv21, int width, int height,
                                 Rect crop, int tw, int th, String fast) throws Exception {
        return (byte[]) method.invoke(null,
                new YuvImage(nv21,ImageFormat.NV21,width,height,null),
                crop,tw,th,fast,0L,"ARC");
    }

    private static void compare(Method method, int width, int height, int left, int top,
                                int cropWidth, int rows, int tw, int th) throws Exception {
        int y = width * height, prefix = 56;
        byte[] source = new byte[y + y / 2];
        for (int i = 0; i < y; i++) source[i] = (byte) (16 + (i * 29 ^ (i >>> 4)) % 220);
        for (int i = y; i < source.length; i++) source[i] = (byte) (96 + (i * 7 ^ (i >>> 3)) % 64);
        File f = File.createTempFile("arc-rect-", ".nv12",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        byte[] packed;
        try {
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(new byte[prefix]);
                out.write(source);
            }
            try (FileInputStream in = new FileInputStream(f)) {
                assertEquals(prefix + source.length, Os.fstat(in.getFD()).st_size);
                packed = LumiaArcRectCrop.read((dst, at, count, position) ->
                                Os.pread(in.getFD(), dst, at, count, position),
                        width,height,left,top,cropWidth,rows,prefix);
            }
        } finally {
            assertTrue(f.delete());
        }
        byte[] baseline = source.clone();
        LumiaArcJpeg.swapCrop(baseline,width,height,left,top,cropWidth,rows);
        LumiaArcJpeg.swapCrop(packed,cropWidth,rows,0,0,cropWidth,rows);
        byte[] expected = encode(method,baseline,width,height,
                new Rect(left,top,left+cropWidth,top+rows),tw,th,"0");
        byte[] actual = encode(method,packed,cropWidth,rows,
                new Rect(0,0,cropWidth,rows),tw,th,"2");
        assertTrue(expected.length > 0);
        assertArrayEquals(expected, actual);
    }

    @Test
    public void horizontalAndRectanglePacksKeepOrdinaryAndScaledJpegBytes() throws Exception {
        Method method = LumiaWindowsArc.class.getDeclaredMethod(
                "jpegFor",YuvImage.class,Rect.class,int.class,int.class,String.class,long.class,String.class);
        method.setAccessible(true);
        compare(method,128,96,16,0,96,96,96,96);
        compare(method,128,96,32,18,64,48,64,48);
        compare(method,128,64,2,2,112,16,112,16);
        compare(method,128,128,16,20,96,64,48,32);
        compare(method,128,128,32,34,64,48,128,96);
    }
}
