// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.util.List;

/** Motion test for Lumia Living Images (R16).
 *
 *  The Windows Lumia Camera always stores the clip, but marks an image whose clip shows (almost) no
 *  motion with the subtype suffix ".Disabled" (Lumia.LivingImage.Disabled / Lumia.LivingImage.Rich.Disabled);
 *  the gallery then shows it as a still photo. In the Windows app (Microsoft.CameraApp.Native.dll) the decision
 *  comes from PreviewSampleAnalyzerResult: HasLivingContent from the area and strength of relevant change,
 *  with camera shake (gyrometer) and focus change taken out, plus a PruneIndex for the clip start.
 *
 *  This port, measured on 51 Windows clips (21 disabled, 21.11.2026, moving checkerboard of known area on a
 *  second phone): on 64x36 luma thumbnails, a cell "changes" between two consecutive frames when its luma
 *  differs by more than {@link #PIXEL_DELTA} and at least one 4-neighbour changes too (isolated noise, moire
 *  and single flickering cells do not count). The score is the MEDIAN over all frame pairs of the number of
 *  changed cells, so a short camera jolt (many cells in a few pairs) does not make a clip "moving".
 *  Windows-disabled clips have a median of 0 cells (17 of 21), moving clips at least 3 cells (30 of 30);
 *  the threshold sits in that gap. Agreement with Windows: 47 of 51 (host test MotionTest). */
public final class LumiaLivingMotion {
    public static final int TW = 64, TH = 36;
    public static final int PIXEL_DELTA = 24;
    /** Median changed cells per frame pair above which a clip is moving (in the gap between 0 and 3). */
    public static final float THRESHOLD_CELLS = 1.5f;

    private LumiaLivingMotion() {}

    /** Area-average an RGBA image (rows as read by glReadPixels) into a TWxTH luma thumbnail.
     *  Width and height must be multiples of TW and TH. Row order does not matter for the metric. */
    public static byte[] thumb(java.nio.ByteBuffer rgba, int w, int h) {
        int bx = w / TW, by = h / TH, n = bx * by;
        int[] acc = new int[TW * TH];
        for (int y = 0; y < h; y++) {
            int row = (y / by) * TW, base = y * w * 4;
            for (int x = 0; x < w; x++) {
                int p = base + x * 4;
                int r = rgba.get(p) & 0xff, g = rgba.get(p + 1) & 0xff, b = rgba.get(p + 2) & 0xff;
                acc[row + x / bx] += (77 * r + 150 * g + 29 * b) >> 8;
            }
        }
        byte[] t = new byte[TW * TH];
        for (int i = 0; i < t.length; i++) t[i] = (byte) ((acc[i] + n / 2) / n);
        return t;
    }

    /** Median over consecutive frame pairs of changed cells (with a changed 4-neighbour); NaN with fewer than 2 frames. */
    public static float score(List<byte[]> thumbs) {
        if (thumbs == null || thumbs.size() < 2) return Float.NaN;
        int[] counts = new int[thumbs.size() - 1];
        int pairs = 0;
        boolean[] ch = new boolean[TW * TH];
        for (int i = 1; i < thumbs.size(); i++) {
            byte[] a = thumbs.get(i - 1), b = thumbs.get(i);
            if (a == null || b == null || a.length != TW * TH || b.length != TW * TH) continue;
            for (int k = 0; k < ch.length; k++) ch[k] = Math.abs((a[k] & 0xff) - (b[k] & 0xff)) > PIXEL_DELTA;
            int n = 0;
            for (int y = 0; y < TH; y++)
                for (int x = 0; x < TW; x++) {
                    int k = y * TW + x;
                    if (!ch[k]) continue;
                    if ((x > 0 && ch[k - 1]) || (x < TW - 1 && ch[k + 1]) || (y > 0 && ch[k - TW]) || (y < TH - 1 && ch[k + TW])) n++;
                }
            counts[pairs++] = n;
        }
        if (pairs == 0) return Float.NaN;
        int[] c = java.util.Arrays.copyOf(counts, pairs);
        java.util.Arrays.sort(c);
        return pairs % 2 == 1 ? c[pairs / 2] : (c[pairs / 2 - 1] + c[pairs / 2]) / 2f;
    }

    /** True when the clip counts as a moving Living Image (unknown score: moving, as before this test existed). */
    public static boolean moving(float score) {
        return Float.isNaN(score) || score > THRESHOLD_CELLS;
    }

    /** Subtype written into the photo's XMP. */
    public static String subType(boolean rich, boolean moving) {
        return (rich ? "Lumia.LivingImage.Rich" : "Lumia.LivingImage") + (moving ? "" : ".Disabled");
    }

    /** True for a subtype that the Windows gallery shows as a still (no motion). */
    public static boolean isDisabled(String subType) {
        return subType != null && subType.endsWith(".Disabled");
    }
}
