// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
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
public class LumiaNrReferenceInstrumentedTest {
    private static final int S = LumiaNrReference.PATCH;

    private static int pixel(int x, int y) {
        return 80 + 70 * ((x / 12 + y / 12) % 2) + 25 * ((x / 5) % 2);
    }

    private static Bitmap bitmap(boolean blurred, boolean keepMiddle, int redOffset) {
        Bitmap image = Bitmap.createBitmap(4 * S, 2 * S, Bitmap.Config.ARGB_8888);
        image.eraseColor(0xff808080);
        for (int patch = 0; patch < 3; patch++) {
            for (int y = 0; y < S; y++) {
                for (int x = 0; x < S; x++) {
                    int v = pixel(x, y);
                    if ((blurred || (keepMiddle && patch == 1)) && x >= 2 && x < S - 2
                            && y >= 2 && y < S - 2) {
                        int total = 0;
                        for (int dy = -2; dy <= 2; dy++)
                            for (int dx = -2; dx <= 2; dx++) total += pixel(x + dx, y + dy);
                        v = total / 25;
                    }
                    int r = Math.min(255, v + redOffset);
                    image.setPixel(S / 2 + patch * S + x, S / 2 + y,
                            0xff000000 | (r << 16) | (v << 8) | v);
                }
            }
        }
        return image;
    }

    @Test
    public void actualBitmapPathNeedsAllThreePatchesAndStableColour() {
        Bitmap a = bitmap(true, false, 0), b = bitmap(false, false, 0);
        Bitmap middle = bitmap(false, true, 0), colour = bitmap(false, false, 20);
        try {
            assertTrue(LumiaNrReference.preferSecond(a, b));
            assertFalse(LumiaNrReference.preferSecond(b, a));
            assertFalse(LumiaNrReference.preferSecond(a, middle));
            assertFalse(LumiaNrReference.preferSecond(a, colour));
            assertFalse(a.isRecycled());
            assertFalse(b.isRecycled());
            assertEquals(pixel(0, 0), b.getPixel(S / 2, S / 2) & 255);
        } finally {
            a.recycle(); b.recycle(); middle.recycle(); colour.recycle();
        }
    }

    private static byte[] jpeg(int iso, String exposure, int orientation, int flash, int wb)
            throws IOException {
        File f = File.createTempFile("nr-reference-", ".jpg",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        Bitmap sample = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888);
        try {
            sample.eraseColor(0xff717171);
            try (FileOutputStream stream = new FileOutputStream(f)) {
                assertTrue(sample.compress(Bitmap.CompressFormat.JPEG, 95, stream));
            }
            ExifInterface e = new ExifInterface(f.getAbsolutePath());
            e.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, Integer.toString(iso));
            e.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, exposure);
            e.setAttribute(ExifInterface.TAG_ORIENTATION, Integer.toString(orientation));
            e.setAttribute(ExifInterface.TAG_FLASH, Integer.toString(flash));
            e.setAttribute(ExifInterface.TAG_WHITE_BALANCE, Integer.toString(wb));
            e.saveAttributes();
            try (FileInputStream stream = new FileInputStream(f);
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024];
                for (int n; (n = stream.read(buffer)) != -1;) bytes.write(buffer, 0, n);
                return bytes.toByteArray();
            }
        } finally {
            sample.recycle();
            assertTrue(f.delete());
        }
    }

    @Test
    public void actualExifGateRequiresMatchingKnownOrdinaryPhotoSettings() throws IOException {
        byte[] a = jpeg(100, "0.02", 1, 0, 0);
        byte[] b = jpeg(100, "0.02", 1, 0, 0);
        assertTrue(LumiaNrReference.sameCaptureSettings(a, b, 100, 20_000_000L));
        assertFalse(LumiaNrReference.sameCaptureSettings(a, jpeg(200, "0.02", 1, 0, 0),
                100, 20_000_000L));
        assertFalse(LumiaNrReference.sameCaptureSettings(a, jpeg(100, "0.01", 1, 0, 0),
                100, 20_000_000L));
        assertFalse(LumiaNrReference.sameCaptureSettings(a, jpeg(100, "0.02", 6, 0, 0),
                100, 20_000_000L));
        assertFalse(LumiaNrReference.sameCaptureSettings(a, jpeg(100, "0.02", 1, 1, 0),
                100, 20_000_000L));
        assertFalse(LumiaNrReference.sameCaptureSettings(a, jpeg(100, "0.02", 1, 0, 1),
                100, 20_000_000L));
    }
}
