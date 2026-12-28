// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureResult;

/** Immutable identity of one asynchronous default preview configuration.
 *  Reader may be absent on the existing JPEG-only HAL session.
 */
public final class LumiaSessionSetupOwner {
    private final Object epoch, camera, builder, preview, jpeg, raw;

    public LumiaSessionSetupOwner(Object epoch, Object camera, Object builder,
                                  Object preview, Object jpeg, Object raw) {
        this.epoch = epoch;
        this.camera = camera;
        this.builder = builder;
        this.preview = preview;
        this.jpeg = jpeg;
        this.raw = raw;
    }

    public boolean matches(Object currentEpoch, Object currentCamera, Object currentBuilder,
                           Object currentPreview, Object currentJpeg, Object currentRaw) {
        return epoch != null && camera != null && builder != null && preview != null && jpeg != null
                && epoch == currentEpoch && camera == currentCamera && builder == currentBuilder
                && preview == currentPreview && jpeg == currentJpeg && raw == currentRaw;
    }

    /** Ordinary fresh preview has actually delivered a terminal AF/AE result. */
    public static boolean readyPreview(Long timestamp, Integer intent, Integer aeMode, Integer flash,
                                       Integer ae, Integer af, boolean ready) {
        return timestamp != null && timestamp > 0 && ready
                && Integer.valueOf(CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW).equals(intent)
                && Integer.valueOf(CameraMetadata.CONTROL_AE_MODE_ON).equals(aeMode)
                && Integer.valueOf(CameraMetadata.FLASH_MODE_OFF).equals(flash)
                && (Integer.valueOf(CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED).equals(af)
                    || Integer.valueOf(CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED).equals(af)
                    || Integer.valueOf(CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED).equals(af)
                    || Integer.valueOf(CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED).equals(af))
                && (Integer.valueOf(CaptureResult.CONTROL_AE_STATE_CONVERGED).equals(ae)
                    || Integer.valueOf(CaptureResult.CONTROL_AE_STATE_LOCKED).equals(ae)
                    || Integer.valueOf(CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED).equals(ae));
    }
}
