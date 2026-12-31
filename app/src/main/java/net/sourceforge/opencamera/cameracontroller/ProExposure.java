// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** One fixed dial. Zero represents Auto only in the selection, never in a request.
 * NOT 1:1 with Windows: Camera2 meters the preview with both axes free. */
public final class ProExposure {
    public final int iso;
    public final long time;
    private final int minIso, maxIso;
    final boolean fixedTime;
    private final long minTime, maxTime;

    private ProExposure(int iso, long time, int minIso, int maxIso, long minTime, long maxTime, boolean fixedTime) {
        this.fixedTime = fixedTime;
        this.iso = iso;
        this.time = time;
        this.minIso = minIso;
        this.maxIso = maxIso;
        this.minTime = minTime;
        this.maxTime = maxTime;
    }

    public static ProExposure select(boolean enabled, int iso, long time,
                                     int minIso, int maxIso, long minTime, long maxTime) {
        if (!enabled || (iso > 0) == (time > 0)) return null;
        return new ProExposure(iso > 0 ? Math.max(minIso, Math.min(iso, maxIso)) : 0,
                time > 0 ? Math.max(minTime, Math.min(time, maxTime)) : 0,
                minIso, maxIso, minTime, maxTime, time > 0);
    }

    // Preserve the exposure product of a single completed AE result.
    public ProExposure solve(int measuredIso, long measuredTime) {
        if (measuredIso <= 0 || measuredTime <= 0) return null;
        double product = (double) measuredIso * measuredTime;
        int sensitivity = iso > 0 ? iso : (int) Math.max(minIso, Math.min(maxIso, Math.round(product / time)));
        long duration = time > 0 ? time : Math.max(minTime, Math.min(maxTime, Math.round(product / iso)));
        return new ProExposure(sensitivity, duration, minIso, maxIso, minTime, maxTime, fixedTime);
    }

    // Vary sensitivity instead of changing the user's shutter in an EV bracket.
    int bracketIso(double scale) {
        return (int) Math.max(minIso, Math.min(maxIso, Math.round(iso * scale)));
    }
}
