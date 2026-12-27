// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.preview;

/** Optional display-only statistic of the existing rendered preview luminance histogram. */
public final class LumiaHistogramHighCode {
    private static final long MAX_AGE_MS = 750;
    public final String label;
    public final boolean warning;
    private final long generation, receivedMs;

    private LumiaHistogramHighCode(String label, boolean warning, long generation, long receivedMs) {
        this.label = label;
        this.warning = warning;
        this.generation = generation;
        this.receivedMs = receivedMs;
    }

    public static LumiaHistogramHighCode measure(int[] histogram, long generation, long receivedMs) {
        if (histogram == null || histogram.length != 256 || receivedMs <= 0) return null;
        long total = 0, high = 0;
        for (int i = 0; i < histogram.length; i++) {
            int count = histogram[i];
            if (count < 0) return null;
            total += count;
            if (i >= 250) high += count;
        }
        if (total == 0) return null;
        long tenths = Math.round(1000.0 * high / total);
        return new LumiaHistogramHighCode("\u2265250: " + (tenths / 10) + "." + (tenths % 10) + "%",
                high * 100 > total, generation, receivedMs);
    }

    public boolean current(long generation, long nowMs) {
        return this.generation == generation && nowMs >= receivedMs && nowMs - receivedMs <= MAX_AGE_MS;
    }
}
