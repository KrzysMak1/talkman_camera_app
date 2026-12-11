// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.SharedPreferences;

import net.sourceforge.opencamera.LumiaControls;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;

import java.util.List;

import static net.sourceforge.opencamera.lumiaui.ProControlMapping.*;

/** Restores the Lumia Options selections through the normal Camera2 setup. */
public final class ProCameraControls {
    private static final int DEFAULT_METERED_ISO = 800; // Open Camera MainUI manual-ISO fallback.

    private final Preview preview;
    private final CameraController camera;
    private final SharedPreferences prefs;
    private final int id;

    ProCameraControls(Preview preview) {
        this.preview = preview;
        camera = preview.getCameraController();
        prefs = LumiaControls.prefs();
        id = camera.getCameraId();
    }

    private String key(String name) {
        return LumiaControls.key(id, name);
    }

    private String value(String name, String fallback) {
        return prefs.getString(key(name), fallback);
    }

    /** Restore per-module choices before Preview runs its standard Camera2 parameter setup. */
    public static void prepareCamera2(Preview preview) {
        if (!supportsProMode(preview)
                || !"windows".equals(LumiaControls.prefs().getString("lumia_ui", "windows"))) {
            return;
        }
        ProCameraControls controls = new ProCameraControls(preview);
        controls.restoreCamera2();
    }

    // review 23.11 #2: The dial and the restore path share the same camera-mode requirements.
    static boolean supportsProMode(Preview preview) {
        CameraController camera = preview.getCameraController();
        return camera != null && preview.usingCamera2API() && !camera.isCameraExtension();
    }

    private boolean hasPerCameraSetting(String name) {
        int count = preview.getCameraControllerManager().getNumberOfCameras();
        for (int cameraId = 0; cameraId < count; cameraId++) {
            if (prefs.contains(LumiaControls.key(cameraId, name))) {
                return true;
            }
        }
        return false;
    }

    private void restoreCamera2() {
        SharedPreferences.Editor editor = prefs.edit();
        if (hasPerCameraSetting("wb")) {
            String wb = value("wb", AUTO);
            if ("kelvin".equals(wb) && preview.supportsWhiteBalanceTemperature()) {
                editor.putString(PreferenceKeys.WhiteBalancePreferenceKey, "manual");
                int temperature = integerOption("kelvin", 5500); // Lumia catalogue's Kelvin default.
                editor.putInt(PreferenceKeys.WhiteBalanceTemperaturePreferenceKey, (int) clamp(temperature,
                        preview.getMinimumWhiteBalanceTemperature(), preview.getMaximumWhiteBalanceTemperature()));
            } else {
                editor.putString(PreferenceKeys.WhiteBalancePreferenceKey,
                        "rgb-unity".equals(wb) || "kelvin".equals(wb) ? AUTO : wb);
            }
        }
        if (!preview.isVideo() && preview.supportsISORange() && (hasPerCameraSetting("iso") || hasPerCameraSetting("shutter"))) {
            int iso = iso(value("iso", AUTO));
            long shutter = preview.supportsExposureTime() ? shutterFromOption(value("shutter", "0")) : 0;
            if (preview.supportsExposureTime()) {
                saveExposurePair(editor, exposurePair(iso, shutter, DEFAULT_METERED_ISO,
                        CameraController.EXPOSURE_TIME_DEFAULT,
                        preview.getMinimumISO(), preview.getMaximumISO(),
                        preview.getMinimumExposureTime(), preview.getMaximumExposureTime()));
            } else {
                editor.putString(PreferenceKeys.ISOPreferenceKey, iso == 0 ? AUTO : String.valueOf(
                        clamp(iso, preview.getMinimumISO(), preview.getMaximumISO())));
            }
        }
        if (hasPerCameraSetting("ev")) {
            // review 23.11 #5: Restore a clamped native index for the active camera.
            int index = evIndex(integerOption("ev", 0), preview.getExposureStep(),
                    preview.getMinimumExposure(), preview.getMaximumExposure());
            editor.putString(PreferenceKeys.ExposurePreferenceKey, String.valueOf(index));
        }
        String focus = value("focus", "");
        if (!focus.isEmpty() && camera.getFacing() != CameraController.Facing.FACING_FRONT) {
            List<String> supported = preview.getSupportedFocusValues();
            String mode = "manual".equals(focus) || "infinity".equals(focus)
                    ? MANUAL_FOCUS : "focus_mode_" + focus.replace('-', '_');
            if (preview.isVideo() && AUTO.equals(focus) && supported != null) {
                mode = videoAutoFocusMode(supported);
            }
            if (supported != null && mode != null && supported.contains(mode)) {
                editor.putString(PreferenceKeys.getFocusPreferenceKey(id, preview.isVideo()), mode);
                if (MANUAL_FOCUS.equals(mode)) {
                    int percent = "infinity".equals(focus) ? 100 : integerOption("focus_position", 50);
                    editor.putFloat(PreferenceKeys.FocusDistancePreferenceKey,
                            focusDistance(percent, preview.getMinimumFocusDistance()));
                }
            }
        }
        editor.apply();
    }

    private static void saveExposurePair(SharedPreferences.Editor editor, ExposurePair exposure) {
        editor.putString(PreferenceKeys.ISOPreferenceKey, exposure.automatic() ? AUTO : String.valueOf(exposure.iso));
        editor.putLong(PreferenceKeys.ExposureTimePreferenceKey,
                exposure.automatic() ? CameraController.EXPOSURE_TIME_DEFAULT : exposure.shutter);
    }

    private int integerOption(String name, int fallback) {
        try {
            return Integer.parseInt(value(name, String.valueOf(fallback)));
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }
}
