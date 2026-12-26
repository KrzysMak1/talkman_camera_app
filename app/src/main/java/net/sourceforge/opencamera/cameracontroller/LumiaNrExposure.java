// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Bounded, exact JPEG timestamp/result pairing for an optional local NR trace.
 * Inspired by Arco's per-frame applied exposure accounting. No image content. */
final class LumiaNrExposure {
    private final long[] images;
    private final long[] results;
    private final long[] exposure;
    private final int[] sensitivity;
    private int imageCount, resultCount;
    private boolean invalid, reported;

    LumiaNrExposure(int expected) {
        if (expected < 2 || expected > 15)
            throw new IllegalArgumentException("unexpected burst count");
        images = new long[expected];
        results = new long[expected];
        exposure = new long[expected];
        sensitivity = new int[expected];
    }

    private boolean accept(long[] entries, int count, long timestamp) {
        if (invalid || reported || timestamp <= 0 || count == entries.length) {
            invalid = true;
            return false;
        }
        for (int i=0; i<count; i++) {
            if (entries[i] == timestamp) {
                invalid = true;
                return false;
            }
        }
        entries[count] = timestamp;
        return true;
    }

    boolean image(long timestamp) {
        if (!accept(images, imageCount, timestamp)) return false;
        imageCount++;
        return true;
    }

    boolean result(long timestamp, int iso, long exposureNs) {
        if (iso <= 0 || exposureNs <= 0) {
            invalid = true;
            return false;
        }
        if (!accept(results, resultCount, timestamp)) return false;
        sensitivity[resultCount] = iso;
        exposure[resultCount++] = exposureNs;
        return true;
    }

    /** Only complete bijection, in actual JPEG arrival order, once. Never emits timestamps. */
    String summary() {
        if (invalid || reported || imageCount != images.length || resultCount != results.length)
            return null;
        StringBuilder text = new StringBuilder("frames=").append(images.length).append(" index:iso:exposureNs=");
        for (int i=0; i<images.length; i++) {
            int match = -1;
            for (int j=0; j<results.length; j++)
                if (images[i] == results[j]) { match = j; break; }
            if (match < 0) {
                invalid = true;
                return null;
            }
            if (i > 0) text.append(',');
            text.append(i).append(':').append(sensitivity[match]).append(':').append(exposure[match]);
        }
        reported = true;
        return text.toString();
    }
}
