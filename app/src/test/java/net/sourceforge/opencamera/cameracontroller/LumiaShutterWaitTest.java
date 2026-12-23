// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LumiaShutterWaitTest {
    // CaptureResult.CONTROL_AF_STATE values
    private static final int INACTIVE = 0, PASSIVE_SCAN = 1, PASSIVE_FOCUSED = 2, ACTIVE_SCAN = 3,
            FOCUSED_LOCKED = 4, NOT_FOCUSED_LOCKED = 5, PASSIVE_UNFOCUSED = 6;

    @Test
    public void stableStatesDoNotWait() {
        for (int af : new int[]{PASSIVE_FOCUSED, PASSIVE_UNFOCUSED, FOCUSED_LOCKED, NOT_FOCUSED_LOCKED}) {
            assertTrue(LumiaShutterWait.stable(af));
            assertFalse(LumiaShutterWait.shouldWait(af, 0, 0));
            assertFalse(LumiaShutterWait.shouldWait(af, 0, 7000));
        }
    }

    @Test
    public void scanWaitsUpToThreeSeconds() {
        for (int af : new int[]{PASSIVE_SCAN, ACTIVE_SCAN}) {
            assertTrue(LumiaShutterWait.shouldWait(af, 0, 0));
            assertTrue(LumiaShutterWait.shouldWait(af, 2999, 0));
            assertFalse(LumiaShutterWait.shouldWait(af, 3000, 0));
        }
    }

    @Test
    public void longerTimeoutIsNotShortened() {
        assertTrue(LumiaShutterWait.shouldWait(PASSIVE_SCAN, 6999, 7000));
        assertFalse(LumiaShutterWait.shouldWait(PASSIVE_SCAN, 7000, 7000));
        assertEquals(3000, LumiaShutterWait.limitMs(PASSIVE_SCAN, 1000));
        assertEquals(1000, LumiaShutterWait.limitMs(INACTIVE, 7000));
    }

    @Test
    public void inactiveMissingAndUnknownWaitUpToOneSecond() {
        for (Integer af : new Integer[]{INACTIVE, null, 7, -1}) {
            assertFalse(LumiaShutterWait.stable(af));
            assertTrue(LumiaShutterWait.shouldWait(af, 999, 0));
            assertFalse(LumiaShutterWait.shouldWait(af, 1000, 0));
        }
    }

    @Test
    public void waitingShotIsTakenExactlyOnce() {
        LumiaFocusShot shots = new LumiaFocusShot();
        assertFalse(shots.claim(0));
        int first = shots.begin();
        assertTrue(shots.isWaiting(first));
        assertTrue(shots.claim(first));
        assertFalse(shots.claim(first));
        assertFalse(shots.isWaiting(first));
    }

    @Test
    public void droppedOrOldShotIsNotTaken() {
        LumiaFocusShot shots = new LumiaFocusShot();
        int paused = shots.begin();
        assertTrue(shots.drop());
        assertFalse(shots.drop());
        assertFalse(shots.claim(paused));
        int old = shots.begin();
        int current = shots.begin();
        assertFalse(shots.claim(old));
        assertTrue(shots.claim(current));
    }
}
