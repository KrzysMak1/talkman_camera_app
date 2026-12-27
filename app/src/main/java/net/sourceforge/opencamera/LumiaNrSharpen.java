// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Independent optional stock NR scalar sharpening, inspired by Arco's
 * public luminance-only sharpening shader. Restricts the existing unsharp
 * residual to a common RGB shift and available headroom. */
final class LumiaNrSharpen {
    private LumiaNrSharpen() {}

    private static boolean channel(float x) { return x >= 0.0f && x <= 255.0f; }

    /** Experimental soft threshold and limit in the existing 8-bit RGB scale.
     * Equal shift preserves channel differences before later stock stages. */
    static float equalShift(float r, float g, float b, float dr, float dg, float db) {
        if (!channel(r) || !channel(g) || !channel(b)) return 0.0f;
        final float luma = 0.299f*dr + 0.587f*dg + 0.114f*db;
        if (Float.isNaN(luma) || Float.isInfinite(luma)) return 0.0f;
        final float detail = Math.copySign(Math.min(16.0f, Math.max(0.0f, Math.abs(luma)-4.0f)), luma);
        final float down = Math.min(r, Math.min(g,b));
        final float up = 255.0f - Math.max(r, Math.max(g,b));
        return Math.max(-down, Math.min(up, detail));
    }
}
