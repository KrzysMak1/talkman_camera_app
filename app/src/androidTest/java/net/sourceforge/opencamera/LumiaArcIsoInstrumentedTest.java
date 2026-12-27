// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import androidx.exifinterface.media.ExifInterface;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LumiaArcIsoInstrumentedTest {
    private static final String[] EXTRA = {
            ExifInterface.TAG_SENSITIVITY_TYPE,
            ExifInterface.TAG_STANDARD_OUTPUT_SENSITIVITY,
            ExifInterface.TAG_RECOMMENDED_EXPOSURE_INDEX,
            ExifInterface.TAG_ISO_SPEED,
            ExifInterface.TAG_ISO_SPEED_LATITUDE_YYY,
            ExifInterface.TAG_ISO_SPEED_LATITUDE_ZZZ
    };

    private static byte[] neutralJpeg() {
        Bitmap b = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888);
        try {
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 16; x++)
                    b.setPixel(x, y, 0xff000000 | ((x * 15) << 16)
                            | ((y * 31) << 8) | (x * 5 + y * 9));
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            assertTrue(b.compress(Bitmap.CompressFormat.JPEG, 95, bytes));
            return bytes.toByteArray();
        } finally {
            b.recycle();
        }
    }

    private static File freshCacheFile(byte[] encoded) throws IOException {
        File f = File.createTempFile("arc-iso-", ".jpg",
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir());
        boolean ready = false;
        try {
            try (FileOutputStream stream = new FileOutputStream(f)) {
                stream.write(encoded);
            }
            ready = true;
            return f;
        } finally {
            if (!ready) assertTrue(f.delete());
        }
    }

    private static byte[] read(File f) throws IOException {
        try (FileInputStream stream = new FileInputStream(f);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            for (int n; (n = stream.read(buffer)) != -1; ) bytes.write(buffer, 0, n);
            return bytes.toByteArray();
        }
    }

    private static ExifInterface exif(byte[] jpeg) throws IOException {
        return new ExifInterface(new ByteArrayInputStream(jpeg));
    }

    // Ordinary Exif 2.3 sensitivity bundle; type 7 means the three values agree.
    private static String[] extras(int actual) {
        return new String[] {"7", Integer.toString(actual), Integer.toString(actual),
                Integer.toString(actual), Integer.toString(actual * 4 / 5),
                Integer.toString(actual * 5 / 4)};
    }

    private static byte[] donor(byte[] encoded, int actual) throws IOException {
        File f = freshCacheFile(encoded);
        try {
            ExifInterface src = new ExifInterface(f.getAbsolutePath());
            src.setAttribute(ExifInterface.TAG_MAKE, "NeutralFixture");
            src.setAttribute(ExifInterface.TAG_ORIENTATION, "1");
            src.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, "0.02");
            if (actual > 0) {
                src.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
                        Integer.toString(Math.min(actual, 65535)));
                String[] values = extras(actual);
                for (int i = 0; i < EXTRA.length; i++) src.setAttribute(EXTRA[i], values[i]);
            }
            src.saveAttributes();
            return read(f);
        } finally {
            assertTrue(f.delete());
        }
    }

    private static byte[] fileWriter(byte[] source, byte[] encoded, long exposureNs,
                                     int sensitivity) throws Exception {
        File f = freshCacheFile(encoded);
        try {
            ExifInterface dest = new ExifInterface(f.getAbsolutePath());
            LumiaArcJpeg.copyTags(exif(source), dest, 0, -1, exposureNs, sensitivity);
            dest.saveAttributes();
            return read(f);
        } finally {
            assertTrue(f.delete());
        }
    }

    private static void verifyPixels(byte[] encoded, byte[] output) {
        Bitmap a = BitmapFactory.decodeByteArray(encoded, 0, encoded.length);
        Bitmap b = BitmapFactory.decodeByteArray(output, 0, output.length);
        try {
            assertNotNull(a);
            assertNotNull(b);
            assertEquals(16, a.getWidth());
            assertEquals(8, a.getHeight());
            assertEquals(a.getWidth(), b.getWidth());
            assertEquals(a.getHeight(), b.getHeight());
            for (int y = 0; y < 8; y++)
                for (int x = 0; x < 16; x++)
                    assertEquals(a.getPixel(x, y), b.getPixel(x, y));
        } finally {
            if (a != null) a.recycle();
            if (b != null) b.recycle();
        }
    }

    private static void verifyExif(byte[] jpeg, int expectedIso, double expectedExposure,
                                   String[] expectedExtras) throws IOException {
        ExifInterface e = exif(jpeg);
        assertEquals(expectedIso, e.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0));
        assertEquals(expectedExposure, e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0), 0.000001);
        assertEquals("NeutralFixture", e.getAttribute(ExifInterface.TAG_MAKE));
        assertEquals(1, e.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0));
        for (int i = 0; i < EXTRA.length; i++)
            assertEquals(EXTRA[i], expectedExtras == null ? null : expectedExtras[i],
                    e.getAttribute(EXTRA[i]));
    }

    private static void check(int donorIso, long exposureNs, int renderIso, int expectedIso,
                              double expectedExposure, String[] expectedExtras) throws Exception {
        byte[] encoded = neutralJpeg();
        byte[] source = donor(encoded, donorIso);
        // Verify donor serialization before it enters either production path.
        verifyExif(source, Math.min(donorIso, 65535), 0.02,
                donorIso > 0 ? extras(donorIso) : null);
        byte[] memory = LumiaArcJpeg.writeExif(exif(source), encoded, 0, -1, exposureNs, renderIso);
        byte[] disk = fileWriter(source, encoded, exposureNs, renderIso);
        verifyExif(memory, expectedIso, expectedExposure, expectedExtras);
        verifyExif(disk, expectedIso, expectedExposure, expectedExtras);
        verifyPixels(encoded, memory);
        verifyPixels(encoded, disk);
    }

    @Test
    public void mismatchedPositiveSensitivityDropsOnlyDonorBundle() throws Exception {
        check(100, 10000000L, 400, 400, 0.01, null);
    }

    @Test
    public void matchingSensitivityRetainsDonorBundle() throws Exception {
        check(400, 10000000L, 400, 400, 0.01, extras(400));
    }

    @Test
    public void missingAndSaturatedDonorSensitivityKeepLegacyBehavior() throws Exception {
        check(0, 10000000L, 400, 400, 0.01, null);
        // 65535 is a saturated representation, not an exact donor ISO measurement.
        // This intentionally preserves the prior behavior in the out-of-scope case.
        check(80000, 10000000L, 400, 400, 0.01, extras(80000));
    }

    @Test
    public void noCompleteRawOverrideRetainsDonorBundle() throws Exception {
        check(100, 0L, 400, 100, 0.02, extras(100));
        check(100, 10000000L, 0, 100, 0.02, extras(100));
    }
}
