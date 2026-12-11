// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;

/** EXIF Flash from the result of the same RAW exposure as the ARC JPEG. */
final class LumiaArcFlash {
    private LumiaArcFlash() {}

    static int exifValue(int state, Integer ae, Integer flashMode) {
        if (flashMode != null && flashMode == CaptureRequest.FLASH_MODE_TORCH)
            return -1;
        boolean auto = ae != null && (ae == CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                || ae == CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE);
        boolean single = flashMode != null && flashMode == CaptureRequest.FLASH_MODE_SINGLE;
        boolean forced = ae != null && ae == CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH;
        // Clark reports PARTIAL on a still exposed during the main strobe.
        // Require an explicit still-flash mode before interpreting PARTIAL.
        if (state == CaptureResult.FLASH_STATE_FIRED
                || (state == CaptureResult.FLASH_STATE_PARTIAL && (auto || forced || single)))
            return 0x19;
        if (auto && (state == CaptureResult.FLASH_STATE_READY
                || state == CaptureResult.FLASH_STATE_CHARGING))
            return 0x18;
        return -1;
    }
}
