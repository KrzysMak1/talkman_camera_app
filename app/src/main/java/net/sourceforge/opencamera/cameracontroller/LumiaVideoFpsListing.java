// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Strict advertised ordinary menu evidence, independent of recording behavior. */
final class LumiaVideoFpsListing {
    private LumiaVideoFpsListing() {}

    static boolean qualifies(int target, int lower, int upper, long durationNs) {
        return target > 0 && lower > 0 && lower <= target && upper == target &&
                durationNs > 0 && durationNs <= (1000000000L + target - 1) / target;
    }
}
