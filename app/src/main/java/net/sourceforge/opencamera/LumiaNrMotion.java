// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Optional conservative evidence of recent device movement, for stock low-light NR only.
 * Inspired by Arco's motion-aware capture planning (Lorenzo Giannoccaro,
 * https://github.com/giannoccarol/cityman-camera). Original implementation.
 * A lack of movement evidence never implies tripod or scene stability. */
public final class LumiaNrMotion {
    // SENSOR_DELAY_NORMAL is nominally 200 ms; allow scheduling variation,
    // but do not carry evidence between gaps or camera sessions.
    private static final long MAX_SAMPLE_GAP_NS = 350_000_000L;
    private static final long MOTION_HOLD_NS = 600_000_000L;
    private static final double DELTA_THRESHOLD_SQUARED = 0.6 * 0.6; // (m/s²)^2
    private long lastNs;
    private long motionNs;
    private int movementStreak;
    private float lastX, lastY, lastZ;
    private float beforeX, beforeY, beforeZ;

    private static boolean moved(float ax, float ay, float az, float bx, float by, float bz) {
        double dx = (double) ax - bx, dy = (double) ay - by, dz = (double) az - bz;
        return dx * dx + dy * dy + dz * dz >= DELTA_THRESHOLD_SQUARED;
    }

    public synchronized void reset() {
        lastNs = 0;
        motionNs = 0;
        movementStreak = 0;
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }

    /** SensorEvent.timestamp and elapsedRealtimeNanos share the boot clock. */
    public synchronized void sample(long timestampNs, float x, float y, float z) {
        if (timestampNs <= 0 || !finite(x) || !finite(y) || !finite(z)) {
            reset();
            return;
        }
        if (lastNs == 0 || timestampNs <= lastNs || timestampNs - lastNs > MAX_SAMPLE_GAP_NS) {
            reset();
        } else {
            if (moved(x, y, z, lastX, lastY, lastZ)) {
                if (movementStreak < 3) movementStreak++;
                // One outlier gives two changes, there and back. Count two only
                // when the device ended up elsewhere; three are always motion.
                if (movementStreak == 3 || (movementStreak == 2 &&
                        moved(x, y, z, beforeX, beforeY, beforeZ))) motionNs = timestampNs;
            } else {
                movementStreak = 0;
            }
        }
        lastNs = timestampNs;
        beforeX = lastX;
        beforeY = lastY;
        beforeZ = lastZ;
        lastX = x;
        lastY = y;
        lastZ = z;
    }

    /** Never extends an existing burst; cap only while recent evidence is usable. */
    public synchronized int capFrames(int requested, int ordinary, long nowNs) {
        boolean recent = motionNs > 0 && lastNs > 0 &&
                nowNs >= lastNs && nowNs >= motionNs &&
                nowNs - lastNs <= MAX_SAMPLE_GAP_NS && nowNs - motionNs <= MOTION_HOLD_NS;
        return recent ? Math.min(requested, ordinary) : requested;
    }
}
