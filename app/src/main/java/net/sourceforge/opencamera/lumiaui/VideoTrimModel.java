// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.util.Arrays;

/** Trim selection in microseconds, independent of Android and of the rendered track width. */
public final class VideoTrimModel {
    private final long durationUs;
    private final long minimumUs;
    private long startUs;
    private long endUs;
    private long seekUs;

    public VideoTrimModel(long durationUs, long minimumUs) {
        if (durationUs <= 0 || minimumUs <= 0) {
            throw new IllegalArgumentException("Duration and minimum must be positive");
        }
        this.durationUs = durationUs;
        this.minimumUs = Math.min(durationUs, minimumUs);
        endUs = durationUs;
    }

    public long durationUs() { return durationUs; }
    public long startUs() { return startUs; }
    public long endUs() { return endUs; }
    public long seekUs() { return seekUs; }
    public long selectedDurationUs() { return endUs - startUs; }

    public void setStartUs(long timeUs) {
        startUs = clamp(timeUs, 0, endUs - minimumUs);
        setSeekUs(seekUs);
    }

    public void setEndUs(long timeUs) {
        endUs = clamp(timeUs, startUs + minimumUs, durationUs);
        setSeekUs(seekUs);
    }

    public void setSeekUs(long timeUs) {
        seekUs = clamp(timeUs, startUs, endUs);
    }

    public long timeAt(double position, double trackWidth) {
        if (!(trackWidth > 0) || Double.isNaN(position)) {
            return 0;
        }
        double fraction = Math.max(0, Math.min(1, position / trackWidth));
        return Math.round(fraction * durationUs);
    }

    public float positionAt(long timeUs, float trackWidth) {
        if (!(trackWidth > 0)) {
            return 0;
        }
        return (float) (clamp(timeUs, 0, durationUs) / (double) durationUs * trackWidth);
    }

    /** Returns the previous sync timestamp from an ascending list, or -1 if none precedes the cut. */
    public static long snapStartUs(long requestedUs, long[] sortedSyncUs) {
        int index = Arrays.binarySearch(sortedSyncUs, requestedUs);
        if (index < 0) {
            index = -index - 2;
        }
        return index < 0 ? -1 : sortedSyncUs[index];
    }

    /** Time from the export's snapped start to the requested end, before sample granularity. */
    public long outputDurationUs(long[] sortedSyncUs) {
        long snapped = snapStartUs(startUs, sortedSyncUs);
        return snapped < 0 ? 0 : endUs - snapped;
    }

    private static long clamp(long value, long min, long max) {
        return Math.max(min, Math.min(max, value));
    }
}
