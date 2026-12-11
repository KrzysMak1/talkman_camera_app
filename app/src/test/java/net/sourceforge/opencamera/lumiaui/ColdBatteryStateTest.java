// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.sourceforge.opencamera.lumiaui.ColdBatteryState.State;

import org.junit.Test;

/** Windows GetBatteryState, model 2 (RM-1104/1105/1118), ui-subzero-20261124/README.md. Tenths of a kelvin. */
public class ColdBatteryStateTest {
    @Test
    public void frozenBelow2681RegardlessOfCharge() {
        assertEquals(State.FROZEN, ColdBatteryState.next(State.NORMAL, 2680, 100));
        assertEquals(State.FROZEN, ColdBatteryState.next(State.UNKNOWN, 2680, 10));
        assertEquals(State.NORMAL, ColdBatteryState.next(State.NORMAL, 2681, 100));
    }

    @Test
    public void coldBelow2731OnlyUnderHalfCharge() {
        assertEquals(State.COLD, ColdBatteryState.next(State.NORMAL, 2681, 49));
        assertEquals(State.COLD, ColdBatteryState.next(State.UNKNOWN, 2730, 49));
        assertEquals(State.NORMAL, ColdBatteryState.next(State.NORMAL, 2730, 50));
        assertEquals(State.NORMAL, ColdBatteryState.next(State.NORMAL, 2731, 0));
    }

    @Test
    public void staysColdUntil2831WithoutRecheckingCharge() {
        assertEquals(State.COLD, ColdBatteryState.next(State.COLD, 2830, 100));
        assertEquals(State.FROZEN, ColdBatteryState.next(State.FROZEN, 2830, 100));
        assertEquals(State.NORMAL, ColdBatteryState.next(State.COLD, 2831, 0));
        assertEquals(State.NORMAL, ColdBatteryState.next(State.FROZEN, 2831, 0));
    }

    @Test
    public void unknownReadingGivesUnknown() {
        assertEquals(State.UNKNOWN, ColdBatteryState.next(State.NORMAL, ColdBatteryState.UNKNOWN_TEMPERATURE, 80));
        assertEquals(State.UNKNOWN, ColdBatteryState.next(State.COLD, ColdBatteryState.UNKNOWN_TEMPERATURE, 80));
    }

    @Test
    public void androidCelsiusTenthsConvertToWindowsKelvinTenths() {
        // BatteryManager.EXTRA_TEMPERATURE is tenths of a degree Celsius; Windows uses 273.1 K for 0 degrees C.
        assertEquals(2731, ColdBatteryState.kelvinTenths(0));
        assertEquals(2681, ColdBatteryState.kelvinTenths(-50));
        assertEquals(2831, ColdBatteryState.kelvinTenths(100));
        assertEquals(ColdBatteryState.UNKNOWN_TEMPERATURE, ColdBatteryState.kelvinTenths(ColdBatteryState.UNKNOWN_TEMPERATURE));
    }

    @Test
    public void subzeroStates() {
        assertTrue(State.COLD.subzero());
        assertTrue(State.FROZEN.subzero());
        assertFalse(State.NORMAL.subzero());
        assertFalse(State.UNKNOWN.subzero());
    }

    @Test
    public void storedValueRoundTrip() {
        for (State s : State.values()) {
            assertEquals(s, State.fromStored(s.stored));
        }
        assertEquals(State.UNKNOWN, State.fromStored(42));
    }
}
