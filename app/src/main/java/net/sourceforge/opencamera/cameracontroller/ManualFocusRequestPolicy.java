/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 * Manual-focus request-key qualification concept from Arco (giannoccarol/cityman-camera),
 * CameraCaps.kt, commit 637ad02da924ca9db0d8c4f3204ebff7f4361ea3, GPL-3.0.
 * Independently adapted to Open Camera's opt-in compatibility policy.
 */
package net.sourceforge.opencamera.cameracontroller;

final class ManualFocusRequestPolicy {
    private ManualFocusRequestPolicy() { }

    static boolean permitsDistanceRequest(boolean strict, boolean advertised) {
        return !strict || advertised;
    }

    // The camera controller separately requires CONTROL_AF_MODE_OFF, as before.
    static boolean offersManualFocus(float minimumFocusDistance, boolean permitsRequest) {
        return minimumFocusDistance > 0.0f && permitsRequest;
    }

    // Fixed-focus AF_OFF retains its existing label, without inventing adjustable infinity.
    static boolean offersInfinity(float minimumFocusDistance, boolean permitsRequest) {
        return permitsRequest || minimumFocusDistance <= 0.0f;
    }
}
