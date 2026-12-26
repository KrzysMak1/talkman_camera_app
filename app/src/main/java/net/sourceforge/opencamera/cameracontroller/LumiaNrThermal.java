// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Optional workload selection inspired by Arco's thermal-aware burst planner.
 * Uses reported Android thermal status only; never adjusts platform thermal
 * policy or estimates sensor temperature. Original implementation. */
final class LumiaNrThermal {
    // Android PowerManager thermal status values (SDK 29+).
    private static final int SEVERE = 3;
    private static final int SHUTDOWN = 6;

    private LumiaNrThermal() {}

    static boolean fresh(long sampledNs, long nowNs) {
        return sampledNs > 0 && nowNs >= sampledNs && nowNs - sampledNs <= 1_000_000_000L;
    }

    static int capFrames(int planned, int ordinary, int thermalStatus) {
        return thermalStatus >= SEVERE && thermalStatus <= SHUTDOWN
                ? Math.min(planned, ordinary) : planned;
    }
}
