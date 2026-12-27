// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Original stock NR additive chroma alignment, inspired by Arco's public
 * additive rather than ratio-based chroma/luminance transfer. */
final class LumiaNrChroma {
    private LumiaNrChroma() {}

    private static boolean channel(float v) { return v >= 0.0f && v <= 255.0f; }

    static boolean valid(float r,float g,float b) {
        return channel(r) && channel(g) && channel(b);
    }

    static float luminance(float r,float g,float b) {
        // Standard encoded RGB luma weights, not a sensor calibration.
        return 0.299f*r + 0.587f*g + 0.114f*b;
    }

    /** Scale chroma differences around the requested luma only as needed
     * to keep all aligned neighbor components within the RGB gamut. */
    static float gamutFactor(float target, float luma, float r,float g,float b) {
        float down = luma - Math.min(r, Math.min(g,b));
        float up = Math.max(r, Math.max(g,b)) - luma;
        float factor = 1.0f;
        if (down > 0.0f) factor = Math.min(factor, target/down);
        if (up > 0.0f) factor = Math.min(factor, (255.0f-target)/up);
        return Math.max(0.0f, factor);
    }
}
