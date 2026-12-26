// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Independent optional stock NR temporal taper, inspired by Arco's
 * gradual reduction of contributions under motion/misalignment.
 * Uses only the existing stock residual and cutoff; no noise calibration. */
final class LumiaNrTemporal {
    private LumiaNrTemporal() {}

    static float scale(float residual, float cutoff) {
        if (!(cutoff > 0.0f) || Float.isInfinite(cutoff) || !(residual > 0.5f*cutoff))
            return 1.0f;
        return Math.max(0.0f, Math.min(1.0f, 2.0f*(1.0f-residual/cutoff)));
    }
}
