// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.*;

public class TimerTextStateTest {
    @Test
    public void oneSecondOpacityEnvelope() {
        check(0, 1000, "1", 1f);
        check(500, 1000, "1", 1f);
        check(800, 1000, "1", 1f);
        check(900, 1000, "1", 0.5f);
        check(1000, 1000, "0", 0f);
    }

    @Test
    public void eachSecondRestartsAndFinalFractionKeepsItsPhase() {
        check(0, 2000, "2", 1f);
        check(1000, 2000, "1", 1f);
        check(1900, 2000, "1", 0.5f);
        check(2000, 2000, "0", 0f);
        check(0, 1500, "2", 1f);
        check(1400, 1500, "1", 0.5f);
        check(-50, 500, "1", 1f);
        check(600, 500, "0", 0f);
        check(0, 0, "0", 0f);
    }

    private static void check(long elapsed, long total, String text, float opacity) {
        TimerTextState state = TimerTextState.at(elapsed, total);
        assertEquals(text, state.text);
        assertEquals(opacity, state.opacity, 0.0001f);
    }
}
