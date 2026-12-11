// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static net.sourceforge.opencamera.lumiaui.FocusIndicatorState.*;
import static org.junit.Assert.*;

public class FocusIndicatorStateTest {
    @Test
    public void countdownKeepsOnlyTheLockAtItsOwnManualFocusPoint() {
        assertFalse(showCountdownLock(false, true, State.FOCUSED, true));
        assertFalse(showCountdownLock(true, false, State.FOCUSED, false));
        assertFalse(showCountdownLock(true, false, State.FAILED, true));
        assertTrue(showCountdownLock(true, true, State.HIDDEN, false));
        assertTrue(showCountdownLock(true, false, State.FOCUSED, true));
    }

    @Test
    public void searchingAndFailedDoNotRenderTheLockCircle() {
        assertFalse(showOuter(State.SEARCHING));
        assertFalse(showOuter(State.FAILED));
        assertTrue(showOuter(State.FOCUSED));
        assertTrue(holdAfterResult(State.FOCUSED, true));
        assertFalse(holdAfterResult(State.FOCUSED, false));
        assertFalse(holdAfterResult(State.SEARCHING, true));
        assertEquals(0f, innerOpacityAt(State.SEARCHING, 1499, 1499), 0f);
        assertEquals(1f, innerOpacityAt(State.SEARCHING, 1500, 1500), 0f);
    }

    @Test
    public void geometryAndShowAnimation() {
        assertEquals(2f, OUTER_STROKE, 0f);
        assertEquals(2f, SHADOW_MARGIN, 0f);
        assertEquals(1f, SHADOW_STROKE, 0f);
        assertEquals(0.1f, SHADOW_OPACITY, 0f);
        assertEquals(12f, INNER_SIZE, 0f);
        assertEquals(3f, INNER_RADIUS, 0f);
        assertEquals(1f, INNER_STROKE, 0f);
        assertEquals(97f, ARC_SIZE, 0f);
        assertEquals(7f, ARC_STROKE, 0f);
        assertEquals(45f, (ARC_SIZE - ARC_STROKE) / 2f, 0f);
        assertEquals(0f, ARC_START_ANGLE, 0f);
        assertEquals(0x4D000000, ARC_TRACK_COLOR);
        assertEquals(53f, outerSizeAt(0), 0f);
        assertEquals(88.09f, outerSizeAt(75), 0.01f);
        assertEquals(101f, outerSizeAt(150), 0f);
        assertEquals(101f, outerSizeAt(200), 0f);
        assertEquals(0f, outerOpacityAt(0), 0f);
        assertEquals(0.5f, outerOpacityAt(25), 0f);
        assertEquals(1f, outerOpacityAt(50), 0f);
    }

    @Test
    public void searchDelayAndAutoReverse() {
        assertEquals(1f, searchOpacityAt(1499), 0f);
        assertEquals(1f, searchOpacityAt(1500), 0f);
        assertEquals(0.758f, searchOpacityAt(1550), 0.001f);
        assertEquals(0.1f, searchOpacityAt(1600), 0.0001f);
        assertEquals(searchOpacityAt(1550), searchOpacityAt(1650), 0f);
        assertEquals(1f, searchOpacityAt(1700), 0f);
        assertEquals(0.1f, searchOpacityAt(1800), 0.0001f);
    }

    @Test
    public void centreMarkUsesTheShowFadeAndStopsPulsingAfterSearch() {
        assertEquals(0.5f, innerOpacityAt(State.FOCUSED, 25, 25), 0f);
        assertEquals(0.1f, innerOpacityAt(State.SEARCHING, 1600, 1600), 0.0001f);
        assertEquals(1f, innerOpacityAt(State.FOCUSED, 1600, 1600), 0f);
        assertEquals(1f, innerOpacityAt(State.FAILED, 1600, 1600), 0f);
    }

    @Test
    public void timerShrinksLinearlyAndClamps() {
        assertEquals(359.99f, timerAngleAt(0, 5000), 0f);
        assertEquals(179.995f, timerAngleAt(2500, 5000), 0.0001f);
        assertEquals(0f, timerAngleAt(5000, 5000), 0f);
        assertEquals(0f, timerAngleAt(6000, 5000), 0f);
        assertEquals(0f, timerAngleAt(0, 0), 0f);
    }
}
