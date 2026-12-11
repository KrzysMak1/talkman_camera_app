// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Selects the original scaler for an already selected 16:9 Bayer window. */
final class LumiaArcDetail {
    static boolean resize(boolean windowIn, float zoom, int width, int height) {
        return windowIn && zoom >= 1f && zoom <= 8f
                && width >= 64 && height >= 64 && width <= 8192 && height <= 8192
                && (width & 1) == 0 && (height & 1) == 0
                && (zoom > 1.005f || width != 5344 || height != 3008);
    }

    private LumiaArcDetail() {}
}
