// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.SharedPreferences;

import net.sourceforge.opencamera.LumiaCameraApi;
import net.sourceforge.opencamera.LumiaControls;
import net.sourceforge.opencamera.LumiaWindowsArc;
import net.sourceforge.opencamera.cameracontroller.ProExposure;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.cameracontroller.CameraController2;
import net.sourceforge.opencamera.preview.Preview;

import java.util.ArrayList;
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
        if (preview.getCameraController() instanceof CameraController2) {
            ((CameraController2) preview.getCameraController()).setProExposure(null);
        }
        boolean parity = LumiaControls.camera2Controls();
        if (!supportsProMode(preview)
                || !(parity || "windows".equals(LumiaControls.prefs().getString("lumia_ui", "windows")))) {
            return;
        }
        ProCameraControls controls = new ProCameraControls(preview);
        if (parity) {
            controls.restoreSelections();
        }
        controls.restoreCamera2(parity);
    }

    /** The options which need a running preview, as LumiaControls.beforePreview/afterPreview apply them
     *  to native Camera1. */
    public static void afterPreview(Preview preview) {
        if (!LumiaControls.camera2Controls() || !supportsProMode(preview)
                || !(preview.getCameraController() instanceof CameraController2)) {
            return;
        }
        ProCameraControls c = new ProCameraControls(preview);
        CameraController2 controller = (CameraController2) c.camera;
        if (c.prefs.contains(c.key("ae_lock"))) {
            preview.lumiaSetExposureLock(Boolean.parseBoolean(c.value("ae_lock", "false")));
        }
        if (c.prefs.contains(c.key("awb_lock"))) {
            preview.lumiaSetWhiteBalanceLock(Boolean.parseBoolean(c.value("awb_lock", "false")));
        }
        if (c.prefs.contains(c.key("zoom")) && preview.supportsZoom()) {
            List<Integer> ratios = new ArrayList<>();
            for (int i = 0; i <= preview.getMaxZoom(); i++) {
                ratios.add(Math.round(preview.getZoomRatio(i) * 100));
            }
            try {
                int index = LumiaCameraApi.zoomIndex(Double.parseDouble(c.value("zoom", "1")), ratios);
                if (index >= 0) {
                    preview.zoomTo(index, false, false);
                }
            } catch (NumberFormatException ignored) {
                // a malformed option leaves the zoom alone
            }
        }
        if ("rgb-unity".equals(c.value("wb", AUTO)) && LumiaControls.manualWhiteBalance(c.id, "rbgb-gains")) {
            controller.lumiaSetUnityWhiteBalance();
        }
    }

    /** Same preference writes as after a native Camera1 open, including aspect and resolution. */
    private void restoreSelections() {
        List<int[]> sizes = new ArrayList<>();
        List<CameraController.Size> supported = preview.getSupportedPictureSizes(false);
        if (supported != null) {
            for (CameraController.Size size : supported) {
                sizes.add(new int[]{size.width, size.height});
            }
        }
        LumiaControls.applyStoredSelections(id, sizes);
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

    private void restoreCamera2(boolean parity) {
        SharedPreferences.Editor editor = prefs.edit();
        if (hasPerCameraSetting("wb")) {
            String wb = value("wb", AUTO);
            if ("kelvin".equals(wb) && preview.supportsWhiteBalanceTemperature()
                    // never replace the ROM's Kelvin mode with Open Camera's approximation
                    && (!parity || LumiaControls.manualWhiteBalance(id, "color-temperature"))) {
                editor.putString(PreferenceKeys.WhiteBalancePreferenceKey, "manual");
                int temperature = integerOption("kelvin", 5500); // Lumia catalogue's Kelvin default.
                if (parity) {
                    temperature = (int) clamp(temperature, 2300, 7500); // Windows driver range
                }
                editor.putInt(PreferenceKeys.WhiteBalanceTemperaturePreferenceKey, (int) clamp(temperature,
                        preview.getMinimumWhiteBalanceTemperature(), preview.getMaximumWhiteBalanceTemperature()));
            } else {
                editor.putString(PreferenceKeys.WhiteBalancePreferenceKey,
                        "rgb-unity".equals(wb) || "kelvin".equals(wb) ? AUTO : wb);
            }
        }
        if (!preview.isVideo() && preview.supportsISORange() && (hasPerCameraSetting("iso") || hasPerCameraSetting("shutter"))) {
            int iso = iso(value("iso", AUTO));
            String option = value("shutter", "0");
            if (parity) {
                option = LumiaCameraApi.shutterOption(option, id);
            }
            long shutter = preview.supportsExposureTime() ? shutterFromOption(option) : 0;
            if (preview.supportsExposureTime()) {
                ProExposure priority = restoreExposure(editor, LumiaWindowsArc.winPro(), iso, shutter,
                        preview.getMinimumISO(), preview.getMaximumISO(),
                        preview.getMinimumExposureTime(), preview.getMaximumExposureTime());
                if (priority != null) ((CameraController2) camera).setProExposure(priority);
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
        if (parity && preview.isVideo()) {
            // As the native path: a manual video focus wins; otherwise the video focus option stays
            // unless the Pro focus is manual.
            if ("manual".equals(value("video_focus", ""))) {
                focus = "manual";
            } else if (prefs.contains(key("video_focus")) && !"manual".equals(focus) && !"infinity".equals(focus)) {
                focus = "";
            }
        }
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

    // NOT 1:1 with Windows. Never persist the partner solved for one frame.
    static ProExposure restoreExposure(SharedPreferences.Editor editor, boolean enabled, int iso,
                                       long shutter, int minIso, int maxIso, long minTime, long maxTime) {
        ProExposure priority = ProExposure.select(enabled, iso, shutter, minIso, maxIso, minTime, maxTime);
        if (priority != null) {
            editor.putString(PreferenceKeys.ISOPreferenceKey,
                    priority.iso == 0 ? AUTO : String.valueOf(priority.iso));
            editor.putLong(PreferenceKeys.ExposureTimePreferenceKey, priority.time);
        } else {
            saveExposurePair(editor, exposurePair(iso, shutter, DEFAULT_METERED_ISO,
                    CameraController.EXPOSURE_TIME_DEFAULT, minIso, maxIso, minTime, maxTime));
        }
        return priority;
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
