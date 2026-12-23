// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

import android.hardware.camera2.CaptureResult;

/** How long a still photo waits for the continuous AF (persist.debug.lumia.shutterwait).
 *  af is CaptureResult.CONTROL_AF_STATE, may be null. Times are from the shutter press.
 */
final class LumiaShutterWait {
    static final long SCAN_LIMIT_MS = 3000; // the Lumia scan may take about 4s, take the photo anyway
    static final long IDLE_LIMIT_MS = 1000; // no scan running (yet), or no AF state

    private LumiaShutterWait() {}

    static boolean stable(Integer af) {
        return af != null && (af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED
                || af == CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED
                || af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED
                || af == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED);
    }

    private static boolean scanning(Integer af) {
        return af != null && (af == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN
                || af == CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN);
    }

    /** longerMs is the longer flash / af_wait timeout for a scan, or 0. */
    static long limitMs(Integer af, long longerMs) {
        return scanning(af) ? Math.max(SCAN_LIMIT_MS, longerMs) : IDLE_LIMIT_MS;
    }

    static boolean shouldWait(Integer af, long waitedMs, long longerMs) {
        return !stable(af) && waitedMs < limitMs(af, longerMs);
    }
}
