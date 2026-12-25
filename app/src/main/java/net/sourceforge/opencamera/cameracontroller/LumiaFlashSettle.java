// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/**
 * Counts consecutive preview results in which AE has settled in one flash AE mode with the LED off.
 *
 * The native AEC freezes its exposure when the pre-flash starts. If the precapture trigger arrives
 * while AE still searches (the focus light has just gone out), AE can stay in PRECAPTURE for good
 * and the photo is lost.
 */
final class LumiaFlashSettle {
    static final long LIMIT_MS = 2000;
    private static final int NEEDED = 3;
    // CaptureResult values, repeated here so that the class runs in plain unit tests
    private static final int AE_CONVERGED = 2, AE_LOCKED = 3, AE_FLASH_REQUIRED = 4;
    private static final int FLASH_FIRED = 3, FLASH_PARTIAL = 4;

    private long lastFrame = -1;
    private int mode = -1;
    private int stable;

    synchronized void add(long frame, Integer aeMode, Integer aeState, Integer flashState) {
        if (frame <= lastFrame) return;
        lastFrame = frame;
        int newMode = aeMode == null ? -1 : aeMode;
        if (newMode != mode) stable = 0;
        mode = newMode;
        boolean settled = aeState != null && (aeState == AE_CONVERGED || aeState == AE_LOCKED
                || aeState == AE_FLASH_REQUIRED);
        boolean lit = flashState != null && (flashState == FLASH_FIRED || flashState == FLASH_PARTIAL);
        stable = settled && !lit ? stable + 1 : 0;
    }

    synchronized boolean isSettled(int aeMode) {
        return mode == aeMode && stable >= NEEDED;
    }

    /** For a new capture session, whose frame numbers start again. */
    synchronized void reset() {
        lastFrame = -1;
        mode = -1;
        stable = 0;
    }
}
