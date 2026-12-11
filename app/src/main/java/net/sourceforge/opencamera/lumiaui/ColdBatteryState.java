// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Windows ColdBatteryMonitor.GetBatteryState for device model 2 (RM-1104/RM-1105/RM-1118), Microsoft.CameraApp.WP.dll
 *  0x6fa83c-0x6fa9ae (ui-subzero-20261124/README.md; rule confirmed on 1920 runs of the original ARM code).
 *
 *  Battery temperature in tenths of a kelvin (IOCTL_BATTERY_QUERY_INFORMATION / BatteryTemperature):
 *  <ul>
 *  <li>from Normal/Unknown: below 2681 -> Frozen; below 2731 with charge under 50% -> Cold; otherwise Normal;</li>
 *  <li>from Cold/Frozen: the state is kept below 2831 (charge not re-checked); 2831 or more -> Normal;</li>
 *  <li>no reading -> Unknown.</li>
 *  </ul>
 *  Windows evaluates it after the camera initialises (no polling) and stores it as LastKnownBatteryState. */
public final class ColdBatteryState {
    public static final int UNKNOWN_TEMPERATURE = Integer.MIN_VALUE;
    static final int FROZEN_BELOW = 2681;   // 268.1 K = -5.05 degrees C
    static final int COLD_BELOW = 2731;     // 273.1 K, only with charge under COLD_CHARGE_BELOW
    static final int COLD_CHARGE_BELOW = 50;
    static final int NORMAL_FROM = 2831;    // 283.1 K = 9.95 degrees C

    /** Windows BatteryState enum values (Unknown 0, Normal 1, Cold 2, Frozen 3), used as the stored value. */
    public enum State {
        UNKNOWN(0), NORMAL(1), COLD(2), FROZEN(3);

        public final int stored;

        State(int stored) {
            this.stored = stored;
        }

        public boolean subzero() {
            return this == COLD || this == FROZEN;
        }

        public static State fromStored(int value) {
            for (State s : values()) {
                if (s.stored == value) return s;
            }
            return UNKNOWN;
        }
    }

    private ColdBatteryState() {}

    /** Android BatteryManager.EXTRA_TEMPERATURE (tenths of a degree C) in Windows units (tenths of a kelvin). */
    public static int kelvinTenths(int celsiusTenths) {
        return celsiusTenths == UNKNOWN_TEMPERATURE ? UNKNOWN_TEMPERATURE : celsiusTenths + COLD_BELOW;
    }

    public static State next(State previous, int kelvinTenths, int chargePercent) {
        if (kelvinTenths == UNKNOWN_TEMPERATURE) {
            return State.UNKNOWN;
        }
        if (previous.subzero()) {
            return kelvinTenths >= NORMAL_FROM ? State.NORMAL : previous;
        }
        if (kelvinTenths < FROZEN_BELOW) {
            return State.FROZEN;
        }
        if (kelvinTenths < COLD_BELOW && chargePercent < COLD_CHARGE_BELOW) {
            return State.COLD;
        }
        return State.NORMAL;
    }
}
