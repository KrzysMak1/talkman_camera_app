// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LumiaVideoLimitsTest {
    @Test
    public void defaultDurationIsWindowsThreeHours() {
        assertEquals(3L * 3600 * 1000, LumiaVideoLimits.maxDurationMs("0"));
        assertEquals(3L * 3600 * 1000, LumiaVideoLimits.maxDurationMs("garbage"));
        assertEquals(30_000L, LumiaVideoLimits.maxDurationMs("30"));
        assertEquals(true, LumiaVideoLimits.usesWindowsDuration("0"));
        assertEquals(false, LumiaVideoLimits.usesWindowsDuration("30"));
    }

    @Test
    public void stopReasonOrder() {
        // AudioManager.MODE_NORMAL = 0, MODE_IN_CALL = 2; PowerManager.THERMAL_STATUS_SEVERE = 3
        assertEquals(LumiaVideoLimits.Reason.NONE, LumiaVideoLimits.stopReason(0, 50, false, 0));
        assertEquals(LumiaVideoLimits.Reason.PHONE_CALL, LumiaVideoLimits.stopReason(2, 3, false, 4));
        assertEquals(LumiaVideoLimits.Reason.THERMAL, LumiaVideoLimits.stopReason(0, 3, false, 3));
        assertEquals(LumiaVideoLimits.Reason.NONE, LumiaVideoLimits.stopReason(0, 50, false, 2));
        assertEquals(LumiaVideoLimits.Reason.LOW_BATTERY, LumiaVideoLimits.stopReason(0, 5, false, 0));
        assertEquals(LumiaVideoLimits.Reason.NONE, LumiaVideoLimits.stopReason(0, 5, true, 0));
        assertEquals(LumiaVideoLimits.Reason.NONE, LumiaVideoLimits.stopReason(0, 6, false, 0));
        assertEquals(LumiaVideoLimits.Reason.NONE, LumiaVideoLimits.stopReason(0, -1, false, 0));
    }
}
