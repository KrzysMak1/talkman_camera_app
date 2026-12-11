// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Tracks AE results for one explicit precapture START. */
final class LumiaPrecapture {
    private long lastFrame = -1;
    private boolean seenStart;
    private boolean seenPrecapture;
    private int stable;

    private int nativeStillStable;
    private long lastResultMs;

    boolean update(long frame, boolean startRequest, boolean precapture, boolean ready,
                   boolean nativeStillReady, long nowMs) {
        if (!seenStart && !startRequest) {
            return false;
        }
        seenStart = true;
        if (frame < lastFrame) {
            return false;
        }
        if (frame > lastFrame) {
            lastResultMs = nowMs;
            nativeStillStable = !precapture && ready && nativeStillReady ? nativeStillStable + 1 : 0;
        }
        if (precapture) {
            seenPrecapture = true;
            stable = 0;
        } else if (!ready) {
            stable = 0;
        } else if (seenPrecapture && frame > lastFrame) {
            stable++;
        }
        lastFrame = frame;
        return stable >= 3;
    }

    boolean canRequestNativeStill(long nowMs) {
        return !seenPrecapture && nativeStillStable >= 3 && nowMs - lastResultMs <= 500;
    }
}
