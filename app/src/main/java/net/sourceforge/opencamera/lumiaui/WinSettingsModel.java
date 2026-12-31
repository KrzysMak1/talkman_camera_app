// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Preference values and selection rules shared by the Windows settings rows. */
final class WinSettingsModel {
    private static final Set<String> WINDOWS_IDS = new HashSet<>(Arrays.asList(
            "camera_button_hold", "aspect", "grid", "resolution", "format", "focus_light",
            "interval", "living_images", "video_resolution", "video_fps", "video_stabilization",
            "storage", "location"));
    static final List<String> PHOTO_CHOICES =
            Collections.unmodifiableList(Arrays.asList("full/jpeg", "8/jpeg", "8/jpeg-dng"));

    private WinSettingsModel() {}

    static boolean isExtra(String id) {
        return !WINDOWS_IDS.contains(id);
    }

    // 0010–0014: native CamcorderProfile quality IDs paired with Windows frame rates.
    static List<String> videoChoices(boolean rear) {
        return rear
                ? Arrays.asList("8/30", "8/25", "8/24", "6/60", "6/30", "6/25", "6/24",
                        "5/60", "5/30", "5/25", "5/24")
                : Arrays.asList("6/30", "6/25", "6/24", "5/30", "5/25", "5/24");
    }

    /** Flicker reduction choices: Auto first (the default of the port), then 50 and 60 Hz. Empty when the camera offers no frequency.
     *  @param supported the engine's values, or null while no camera is open. */
    static List<String> antibandingChoices(List<String> supported, String current) {
        List<String> choices = new ArrayList<>();
        for (String value : Arrays.asList("auto", "50hz", "60hz")) {
            if (supported == null || supported.contains(value)) choices.add(value);
        }
        if (!choices.contains("50hz") && !choices.contains("60hz")) choices.clear();
        // A value set in the classic interface stays visible.
        else if ("off".equals(current)) choices.add(current);
        return choices;
    }

    /** XAML ExponentialEase EasingMode=EaseOut Exponent=6, for a progress of 0..1. */
    static float easeOut(float progress) {
        return (float) (1 - (Math.exp(6 * (1 - progress)) - 1) / (Math.exp(6) - 1));
    }

    static String videoSelection(String quality, String fps) {
        if (quality.endsWith("_r3840x2160")) quality = "8";
        else if (quality.endsWith("_r1920x1080")) quality = "6";
        else if (quality.endsWith("_r1280x720")) quality = "5";
        return quality + "/" + ("default".equals(fps) ? "30" : fps);
    }

    static String photoSelection(String resolution, String format) {
        return ("20".equals(resolution) ? "full" : resolution) + "/" + format;
    }

    /** Match the existing Lumia Camera1 size selection when opening through Camera2. */
    static String pictureSize(String aspect, String resolution, List<String> sizes) {
        double ratio = "16:9".equals(aspect) ? 16.0 / 9 : 4.0 / 3;
        long cap;
        try {
            cap = "full".equals(resolution) ? Long.MAX_VALUE : Long.parseLong(resolution) * 1_100_000;
        } catch (NumberFormatException e) {
            return null;
        }
        String best = null;
        long bestArea = 0;
        for (String size : sizes) {
            String[] dimensions = size.split(" ");
            if (dimensions.length != 2) continue;
            try {
                int width = Integer.parseInt(dimensions[0]);
                int height = Integer.parseInt(dimensions[1]);
                long area = (long) width * height;
                if (Math.abs((double) width / height - ratio) < 0.03 && area <= cap && area > bestArea) {
                    best = size;
                    bestArea = area;
                }
            } catch (NumberFormatException ignored) {
                // A stale size may survive a camera API change.
            }
        }
        return best;
    }
}
