// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import androidx.exifinterface.media.ExifInterface;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LumiaExifOrientationInstrumentedTest {
    private static Bitmap sample() {
        Bitmap b = Bitmap.createBitmap(5, 3, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < 3; y++)
            for (int x = 0; x < 5; x++)
                b.setPixel(x, y, 0xff000000 | ((x * 41 + y * 17) << 16)
                        | ((x * 9 + y * 83) << 8) | (x * 13 + y * 61));
        return b;
    }

    private static byte[] jpegWithOrientation(int orientation) throws IOException {
        File file = File.createTempFile("orientation-", ".jpg",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        Bitmap b = sample();
        try {
            try (FileOutputStream stream = new FileOutputStream(file)) {
                assertTrue(b.compress(Bitmap.CompressFormat.JPEG, 100, stream));
            }
            ExifInterface exif = new ExifInterface(file.getAbsolutePath());
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, orientation == 0 ? null
                    : Integer.toString(orientation));
            exif.saveAttributes();
            assertEquals(orientation, new ExifInterface(file.getAbsolutePath()).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_UNDEFINED));
            try (FileInputStream stream = new FileInputStream(file);
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024];
                int n;
                while ((n = stream.read(buffer)) != -1) bytes.write(buffer, 0, n);
                return bytes.toByteArray();
            }
        } finally {
            b.recycle();
            assertTrue(file.delete());
        }
    }

    // Independent EXIF coordinate oracle: source pixel -> destination pixel.
    private static void verify(int[] source, int w, int h, int tag, Bitmap output) {
        boolean swapped = tag >= 5;
        assertEquals(swapped ? h : w, output.getWidth());
        assertEquals(swapped ? w : h, output.getHeight());
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int dx = x, dy = y;
                switch (tag) {
                    case 2: dx = w - 1 - x; break;
                    case 3: dx = w - 1 - x; dy = h - 1 - y; break;
                    case 4: dy = h - 1 - y; break;
                    case 5: dx = y; dy = x; break;
                    case 6: dx = h - 1 - y; dy = x; break;
                    case 7: dx = h - 1 - y; dy = w - 1 - x; break;
                    case 8: dx = y; dy = w - 1 - x; break;
                }
                assertEquals("tag=" + tag + ", x=" + x + ", y=" + y,
                        source[y * w + x], output.getPixel(dx, dy));
            }
        }
    }

    @Test
    public void allExifOrientationsPreservePixelPermutationAndOwnership() throws IOException {
        for (int tag = 0; tag <= 8; tag++) {
            byte[] data = jpegWithOrientation(tag);
            Bitmap input = sample();
            int[] pixels = new int[15];
            input.getPixels(pixels, 0, 5, 0, 0, 5, 3);
            Bitmap output = null;
            try {
                output = ImageUtils.rotateForExif(input, data);
                if (tag <= 1) {
                    assertSame(input, output);
                    assertFalse(input.isRecycled());
                } else {
                    assertNotSame(input, output);
                    assertTrue(input.isRecycled());
                }
                verify(pixels, 5, 3, tag, output);
            } finally {
                if (output != null && !output.isRecycled()) output.recycle();
                if (!input.isRecycled()) input.recycle();
            }
        }
    }

    @Test
    public void decodeAndRotateUsesTheSameExifPermutation() throws IOException {
        for (int tag = 0; tag <= 8; tag++) {
            byte[] data = jpegWithOrientation(tag);
            Bitmap decoded = BitmapFactory.decodeByteArray(data, 0, data.length);
            assertNotNull(decoded);
            Bitmap output = null;
            try {
                int w = decoded.getWidth(), h = decoded.getHeight();
                assertEquals(5, w);
                assertEquals(3, h);
                int[] pixels = new int[w * h];
                decoded.getPixels(pixels, 0, w, 0, 0, w, h);
                output = ImageUtils.loadBitmapWithRotation(data, false);
                assertNotNull(output);
                verify(pixels, w, h, tag, output);
            } finally {
                decoded.recycle();
                if (output != null && !output.isRecycled()) output.recycle();
            }
        }
    }
}
