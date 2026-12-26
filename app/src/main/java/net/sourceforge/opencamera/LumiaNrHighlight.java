// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Independent optional stock JPEG NR gain cap, inspired by Arco's
 * highlight-aware gain planning (https://github.com/giannoccarol/cityman-camera).
 * The input is the existing merged max-RGB histogram, not sensor RAW data.
 * Conservative experimental thresholds, not calibrated for Lumia. */
final class LumiaNrHighlight {
    static final float MAX_GAIN = 1.25f;

    private LumiaNrHighlight() {}

    /** Return a lower brightness target or -1 to preserve the stock curve. */
    static int target(boolean enabled, int[] histogram, int iso, long exposureTime,
                      int median, int max, float stockGain) {
        // Only existing NR dark-scene branch: no subsequent DRO contrast.
        if (!enabled || iso <= 0 || exposureTime <= 0 ||
                (iso < 1100 && exposureTime < 1000000000L / 59) ||
                median <= 0 || median > 100 || max < 245 || max > 255 ||
                !(stockGain > MAX_GAIN) || Float.isInfinite(stockGain) ||
                histogram == null || histogram.length != 256)
            return -1;

        long total = 0, near = 0;
        for (int i = 0; i < histogram.length; i++) {
            int n = histogram[i];
            if (n < 0)
                return -1;
            total += n;
            if (i >= 235)
                near += n;
        }
        // At least 2% bright pixels. A single bright point is not enough.
        if (total == 0 || near * 50 < total || histogram[max] == 0)
            return -1;
        return (int)(median * MAX_GAIN);
    }
}
