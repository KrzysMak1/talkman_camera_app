// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import net.sourceforge.opencamera.preview.LumiaHistogramHighCode;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;

import static org.junit.Assert.*;

/** Actual Android Bitmap and existing rendered-luminance histogram producer.
 * Neutral generated pixels only; no Activity, TextureView, camera or file IO. */
@RunWith(AndroidJUnit4.class)
public final class LumiaHistogramHighCodeInstrumentedTest {
    private static int gray(int code) {
        return 0xff000000 | code << 16 | code << 8 | code;
    }

    private static int[] histogram(Bitmap bitmap) {
        JavaImageFunctionsHDR.ComputeHistogramApplyFunction function =
                new JavaImageFunctionsHDR.ComputeHistogramApplyFunction(
                        JavaImageFunctionsHDR.ComputeHistogramApplyFunction.Type.TYPE_LUMINANCE);
        JavaImageProcessing.applyFunction(function, bitmap, null,
                0, 0, bitmap.getWidth(), bitmap.getHeight());
        return function.getHistogram();
    }

    private static void verifyFixture(int width, int height, String brightenedLabel) {
        int n = width * height;
        int highCount = n / 100;
        int[] pixels = new int[n];
        Arrays.fill(pixels, gray(249));
        int[] expected = new int[256];
        expected[249] = n - highCount - 3;
        for (int i = 0; i < highCount; i++) {
            int value = i % 2 == 0 ? 250 : 255;
            pixels[i] = gray(value);
            expected[value]++;
        }
        // Fully saturated individual RGB channels are not high luminance.
        pixels[n-3] = 0xffff0000; expected[76]++;
        pixels[n-2] = 0xff00ff00; expected[150]++;
        pixels[n-1] = 0xff0000ff; expected[29]++;

        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            bitmap.setPixels(pixels, 0, width, 0, 0, width, height);
            int beforeRead = bitmap.getGenerationId();
            int[] actual = histogram(bitmap);
            assertArrayEquals(expected, actual);
            assertEquals(beforeRead, bitmap.getGenerationId());
            long receipt = SystemClock.elapsedRealtime();
            assertTrue(receipt > 0);
            LumiaHistogramHighCode initial = LumiaHistogramHighCode.measure(actual, 1, receipt);
            assertNotNull(initial);
            assertEquals("≥250: 1.0%", initial.label);
            assertFalse(initial.warning);
            assertTrue(initial.current(1, receipt));

            // Independently mutate exactly one low-code pixel; Bitmap's
            // generation is not the application's logical preview epoch.
            bitmap.setPixel(highCount % width, highCount / width, gray(251));
            assertTrue(beforeRead != bitmap.getGenerationId());
            expected[249]--;
            expected[251]++;
            int changedGeneration = bitmap.getGenerationId();
            int[] changed = histogram(bitmap);
            assertArrayEquals(expected, changed);
            assertEquals(changedGeneration, bitmap.getGenerationId());

            LumiaHistogramHighCode updated = LumiaHistogramHighCode.measure(
                    changed, 2, SystemClock.elapsedRealtime());
            assertNotNull(updated);
            assertEquals(brightenedLabel, updated.label);
            assertTrue(updated.warning);
            assertFalse(initial.current(2, receipt));
            assertEquals("≥250: 1.0%", initial.label);
        } finally {
            bitmap.recycle();
        }
    }

    @Test public void actualSingleThreadBitmapLuminance() {
        verifyFixture(10, 10, "≥250: 2.0%");
    }

    @Test public void actualMultiThreadBitmapLuminance() {
        verifyFixture(20, 20, "≥250: 1.3%");
    }
}
