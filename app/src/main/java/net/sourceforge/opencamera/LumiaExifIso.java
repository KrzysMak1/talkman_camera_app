// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** EXIF ISO like the Windows Lumia Camera (R08).
 *
 *  Windows writes the real sensitivity only into its makernote (AEC.ISOValue) and stores in EXIF
 *  PhotographicSensitivity (0x8827) the nearest standard 1/3-stop value, nearest on a linear scale.
 *  Checked on 16 Windows photos of 21.11.2026: 229->250, 203->200, 613->640, 644->640, 359->320 (not 400),
 *  515->500, 409->400, 728->800, 177->160, 71->64, 77->80, 87->80, 199->200, 100, 1600, 3200.
 *
 *  The value is patched in place in the JPEG bytes (same size), so data appended after the image
 *  (Living Image package) is never touched. */
public final class LumiaExifIso {
    private LumiaExifIso() {}

    static final int[] STANDARD = {50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250, 1600,
            2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800};

    // Rounded third-stop ISO values that the Windows camera reports, 10 to 16000.
    private static final int[] FULL = {10, 12, 16, 20, 25, 32, 40, 50, 64, 80, 100, 125, 160, 200,
            250, 320, 400, 500, 640, 800, 1000, 1250, 1600, 2000, 2500, 3200, 4000, 5000, 6400,
            8000, 10000, 12800, 16000};

    /** Nearest standard 1/3-stop ISO on a linear scale (ties: the lower value). */
    public static int round(int iso) {
        return round(iso, false);
    }

    static int round(int iso, boolean windows) {
        if (iso <= 0) return iso;
        int[] table = windows ? FULL : STANDARD;
        int best = table[0];
        for (int s : table) if (Math.abs(s - iso) < Math.abs(best - iso)) best = s;
        return best;
    }

    /** Rounds EXIF PhotographicSensitivity (and ISOSpeed 0x8833 if present) in place; returns the same array. */
    public static byte[] apply(byte[] jpeg) {
        return apply(jpeg, false);
    }

    static byte[] apply(byte[] jpeg, boolean windows) {
        try {
            int tiff = exifTiffOffset(jpeg);
            if (tiff < 0) return jpeg;
            boolean le = jpeg[tiff] == 'I';
            int ifd0 = u32(jpeg, tiff + 4, le);
            int exif = findPointer(jpeg, tiff, ifd0, 0x8769, le);
            if (exif <= 0) return jpeg;
            patch(jpeg, tiff, exif, le, windows);
        } catch (RuntimeException e) {
            // malformed EXIF: leave the photo unchanged
        }
        return jpeg;
    }

    private static int exifTiffOffset(byte[] j) {
        if (j.length < 4 || (j[0] & 0xff) != 0xff || (j[1] & 0xff) != 0xd8) return -1;
        int i = 2;
        while (i + 4 <= j.length && (j[i] & 0xff) == 0xff) {
            int m = j[i + 1] & 0xff;
            if (m == 0xda || m == 0xd9) return -1;
            int len = ((j[i + 2] & 0xff) << 8) | (j[i + 3] & 0xff);
            if (m == 0xe1 && len > 8 && j[i + 4] == 'E' && j[i + 5] == 'x' && j[i + 6] == 'i' && j[i + 7] == 'f' && j[i + 8] == 0 && j[i + 9] == 0)
                return i + 10;
            i += 2 + len;
        }
        return -1;
    }

    private static int findPointer(byte[] j, int tiff, int ifd, int tag, boolean le) {
        int n = u16(j, tiff + ifd, le);
        for (int k = 0; k < n; k++) {
            int e = tiff + ifd + 2 + 12 * k;
            if (u16(j, e, le) == tag) return u32(j, e + 8, le);
        }
        return -1;
    }

    private static void patch(byte[] j, int tiff, int ifd, boolean le, boolean windows) {
        int n = u16(j, tiff + ifd, le);
        for (int k = 0; k < n; k++) {
            int e = tiff + ifd + 2 + 12 * k;
            int tag = u16(j, e, le), type = u16(j, e + 2, le), count = u32(j, e + 4, le);
            // R07: Windows writes MeteringMode 1 (average) in all 128 photos of 20-21.11.2026; the HAL writes 0
            // (unknown). The Windows camera has no metering choice and averages, as the app's default does.
            if (tag == 0x9207 && type == 3 && count == 1 && u16(j, e + 8, le) == 0) { put16(j, e + 8, 1, le); continue; }
            if ((tag != 0x8827 && tag != 0x8833) || count != 1) continue;
            if (type == 3) { // SHORT, value in the entry
                int v = u16(j, e + 8, le);
                put16(j, e + 8, Math.min(65535, round(v, windows)), le);
            } else if (type == 4) { // LONG
                int v = u32(j, e + 8, le);
                put32(j, e + 8, round(v, windows), le);
            }
        }
    }

    private static int u16(byte[] b, int o, boolean le) {
        return le ? (b[o] & 0xff) | (b[o + 1] & 0xff) << 8 : (b[o] & 0xff) << 8 | (b[o + 1] & 0xff);
    }
    private static int u32(byte[] b, int o, boolean le) {
        return le ? u16(b, o, true) | u16(b, o + 2, true) << 16 : u16(b, o, false) << 16 | u16(b, o + 2, false);
    }
    private static void put16(byte[] b, int o, int v, boolean le) {
        if (le) { b[o] = (byte) v; b[o + 1] = (byte) (v >> 8); } else { b[o] = (byte) (v >> 8); b[o + 1] = (byte) v; }
    }
    private static void put32(byte[] b, int o, int v, boolean le) {
        if (le) { put16(b, o, v & 0xffff, true); put16(b, o + 2, v >>> 16, true); }
        else { put16(b, o, v >>> 16, false); put16(b, o + 2, v & 0xffff, false); }
    }
}
