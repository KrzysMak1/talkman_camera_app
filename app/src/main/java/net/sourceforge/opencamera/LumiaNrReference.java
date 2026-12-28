// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import android.util.Log;
import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/** Conservative first-pair reference experiment for ordinary stock JPEG NR. */
final class LumiaNrReference {
    private static final String TAG = "LumiaNrReference";
    static final int PATCH = 128;
    private static final int PIXELS = PATCH * PATCH;
    private LumiaNrReference() {}

    static boolean sameCaptureSettings(byte[] first, byte[] second, int iso, long exposureNs) {
        // Initial experiment is restricted to reasonably exposed, flash-off frames.
        if (iso <= 0 || iso > 400 || exposureNs <= 0 || exposureNs > 60_000_000_000L)
            return rejected("request iso/exposure");
        try {
            ExifInterface a = new ExifInterface(new ByteArrayInputStream(first));
            ExifInterface b = new ExifInterface(new ByteArrayInputStream(second));
            int ao = a.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0);
            int bo = b.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0);
            // Raw HAL JPEGs carry no orientation tag (0): fine when both agree.
            if (ao != bo || (ao != 0 && ao != 1 && ao != 3 && ao != 6 && ao != 8))
                return rejected("orientation");
            int ai = a.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0);
            int bi = b.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0);
            int af = a.getAttributeInt(ExifInterface.TAG_FLASH, -1);
            int bf = b.getAttributeInt(ExifInterface.TAG_FLASH, -1);
            if (ai != iso || bi != iso)
                return rejected("iso");
            if (af < 0 || af != bf || (af & 1) != 0)
                return rejected("flash");
            int awb = a.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1);
            int bwb = b.getAttributeInt(ExifInterface.TAG_WHITE_BALANCE, -1);
            if (awb != bwb || (awb != 0 && awb != 1)) return rejected("white balance");
            double at = a.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0);
            double bt = b.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0);
            if (!(at > 0.0 && at <= 60.0 && at == bt))
                return rejected("exposure pair");
            long actual = Math.round(at * 1_000_000_000.0);
            if (actual > 0 && Math.abs(actual - exposureNs) <= Math.max(100_000L, exposureNs / 50))
                return true;
            return rejected("exposure vs request");
        } catch (IOException | RuntimeException | OutOfMemoryError unavailable) {
            return rejected("unreadable EXIF");
        }
    }

    // Reached only with the feature flag on (last operand of the caller's gate).
    private static boolean rejected(String gate) {
        Log.i(TAG, "NR reference rejected by " + gate);
        return false;
    }

    /** Require coherent improvement in all three nonoverlapping same-coordinate patches. */
    static boolean preferSecond(Bitmap first, Bitmap second) {
        if (first == null || second == null || first.getWidth() != second.getWidth()
                || first.getHeight() != second.getHeight() || first.getWidth() < 4 * PATCH
                || first.getHeight() < 2 * PATCH || first.getConfig() != Bitmap.Config.ARGB_8888
                || second.getConfig() != Bitmap.Config.ARGB_8888)
            return false;
        try {
            int[] rgb = new int[PIXELS];
            byte[] a = new byte[PIXELS], b = new byte[PIXELS];
            int[] smoothA = new int[PIXELS], smoothB = new int[PIXELS];
            int[] colourA = new int[3], colourB = new int[3];
            int y = first.getHeight() / 2 - PATCH / 2;
            int w = first.getWidth();
            for (int center : new int[] {w / 4, w / 2, w - w / 4}) {
                int x = center - PATCH / 2;
                readPatch(first, x, y, rgb, a, colourA);
                readPatch(second, x, y, rgb, b, colourB);
                for (int c = 0; c < 3; c++)
                    if (Math.abs(colourA[c] - colourB[c]) > PIXELS * 6) return false;
                if (!preferSecondPatch(a, b, smoothA, smoothB)) return false;
            }
            return true;
        } catch (RuntimeException | OutOfMemoryError unavailable) {
            return false;
        }
    }

    private static void readPatch(Bitmap image, int x, int y, int[] rgb, byte[] luma, int[] colour) {
        image.getPixels(rgb, 0, PATCH, x, y, PATCH, PATCH);
        colour[0] = colour[1] = colour[2] = 0;
        for (int i = 0; i < PIXELS; i++) {
            int c = rgb[i];
            int r = (c >>> 16) & 255, g = (c >>> 8) & 255, b = c & 255;
            colour[0] += r; colour[1] += g; colour[2] += b;
            luma[i] = (byte) ((77 * r + 150 * g + 29 * b + 128) >> 8);
        }
    }

    static boolean preferSecondPatch(byte[] a, byte[] b) {
        if (a == null || b == null || a.length != PIXELS || b.length != PIXELS)
            return false;
        return preferSecondPatch(a, b, new int[PIXELS], new int[PIXELS]);
    }

    private static void smooth(byte[] input, int[] out) {
        for (int y = 1; y < PATCH - 1; y++) {
            for (int x = 1; x < PATCH - 1; x++) {
                int sum = 0;
                for (int dy = -1; dy <= 1; dy++)
                    for (int dx = -1; dx <= 1; dx++)
                        sum += input[(y + dy) * PATCH + x + dx] & 255;
                out[y * PATCH + x] = sum / 9;
            }
        }
    }

    private static long gradient(int[] data, int pos, int distance) {
        int x = data[pos + distance] - data[pos - distance];
        int y = data[pos + distance * PATCH] - data[pos - distance * PATCH];
        return (long) x * x + (long) y * y;
    }

    private static boolean preferSecondPatch(byte[] a, byte[] b, int[] x, int[] y) {
        smooth(a, x);
        smooth(b, y);
        long n = 0, sa = 0, sb = 0, saa = 0, sbb = 0, sab = 0;
        long ca = 0, cb = 0, common = 0, aligned = 0, clipped = 0;
        long ea = 0, eb = 0, fa = 0, fb = 0, ga = 0, gb = 0;
        for (int row = 5; row < PATCH - 5; row++) {
            for (int col = 5; col < PATCH - 5; col++) {
                int p = row * PATCH + col, av = x[p], bv = y[p];
                n++; sa += av; sb += bv;
                saa += av * av; sbb += bv * bv; sab += av * bv;
                if (av <= 4 || av >= 251 || bv <= 4 || bv >= 251) clipped++;
                int ax = x[p + 2] - x[p - 2], ay = x[p + 2 * PATCH] - x[p - 2 * PATCH];
                int bx = y[p + 2] - y[p - 2], by = y[p + 2 * PATCH] - y[p - 2 * PATCH];
                long aa = (long) ax * ax + (long) ay * ay;
                long bb = (long) bx * bx + (long) by * by;
                long dot = (long) ax * bx + (long) ay * by;
                if (aa >= 576) ca++;
                if (bb >= 576) cb++;
                if (aa < 576 || bb < 576) continue;
                common++;
                if (dot <= 0 || 100 * dot * dot < 85 * aa * bb) continue;
                aligned++;
                ea += aa; eb += bb;
                fa += gradient(x, p, 1); fb += gradient(y, p, 1);
                ga += gradient(x, p, 4); gb += gradient(y, p, 4);
            }
        }
        long va = n * saa - sa * sa, vb = n * sbb - sb * sb, cov = n * sab - sa * sb;
        if (Math.abs(sa - sb) > n * 6 || va < 100 * n * n || vb < 100 * n * n
                || cov <= 0 || cov / Math.sqrt((double) va * vb) < 0.94
                || aligned < 64 || 100 * aligned < 55 * Math.max(ca, cb)
                || 100 * aligned < 85 * common || clipped * 5 > n)
            return false;
        // A gain in coherent edges AND fine/coarse edge energy. A simple contrast
        // change scales both frequency bands and should not choose a new anchor.
        return ea > 0 && fa > 0 && ga > 0 && gb > 0 && 100 * eb >= 120 * ea
                && 100.0 * fb * ga >= 115.0 * fa * gb;
    }
}
