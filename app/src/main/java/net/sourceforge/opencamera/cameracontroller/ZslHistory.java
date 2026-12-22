// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

import java.util.ArrayDeque;

/** Owned by one ImageReader. Caller serializes access with background_camera_lock. */
final class ZslHistory<I extends AutoCloseable, M> {
    static final class Frame<I, M> {
        final I raw;
        final M meta;
        final long ns, frame;
        Frame(I raw, M meta, long ns, long frame) {
            this.raw = raw;
            this.meta = meta;
            this.ns = ns;
            this.frame = frame;
        }
    }

    private final ArrayDeque<Frame<I,M>> frames = new ArrayDeque<>();
    private final int limit;
    private boolean wrapped;

    ZslHistory(int maxImages) {
        // Leave a slot for acquisition. No extra reader or HardwareBuffer.
        limit = Math.max(0, Math.min(2, maxImages - 1));
    }

    static long sensorPress(long pressNs, long monoNs, long bootNs, boolean realtime) {
        return realtime ? bootNs - (monoNs - pressNs) : pressNs;
    }

    static boolean sameRaw(long imageNs, Long resultNs) {
        return imageNs > 0 && resultNs != null && imageNs == resultNs;
    }

    static String reject(boolean video, boolean dng, boolean burst, boolean flash,
                         boolean manual, boolean locked, boolean zoom, boolean lowMemory) {
        if (video) return "video";
        if (dng) return "dng-raw";
        if (burst) return "burst";
        if (flash) return "flash";
        if (manual) return "manual";
        if (locked) return "ae-lock";
        if (zoom) return "zoom";
        return lowMemory ? "low-memory" : null;
    }

    private static void release(AutoCloseable image) {
        try { image.close(); } catch (Exception e) { throw new IllegalStateException(e); }
    }

    void add(I raw, M meta, long imageNs, long resultNs, long frame) {
        if (limit == 0 || meta == null || imageNs <= 0 || resultNs != imageNs || frame <= 0) {
            release(raw);
            return;
        }
        if (!frames.isEmpty() && imageNs < frames.getLast().ns) clear();
        if (frames.size() == limit) {
            release(frames.removeFirst().raw);
            wrapped = true;
        }
        frames.addLast(new Frame<>(raw, meta, imageNs, frame));
    }

    // qccamisp 0x40cb70: only a zero reached inside the loop terminates the scan.
    Frame<I,M> take(long triggerNs, int lagMs) {
        long target = triggerNs / 100 - 10000L * Math.min(500, Math.max(lagMs, 0));
        Frame<I,M> chosen = null;
        long distance = Long.MAX_VALUE;
        if (target > 0 && (!wrapped || target >= frames.getFirst().ns / 100)) {
            for (Frame<I,M> frame : frames) {
                long diff = Math.abs(frame.ns / 100 - target);
                if (diff <= distance) {
                    boolean update = chosen != null;
                    chosen = frame;
                    distance = diff;
                    if (update && diff == 0) break;
                }
            }
        }
        if (distance > 5000000L) chosen = null;
        if (chosen != null) frames.remove(chosen);
        clear();
        return chosen;
    }

    void clear() {
        while (!frames.isEmpty()) release(frames.removeFirst().raw);
        wrapped = false;
    }
}
