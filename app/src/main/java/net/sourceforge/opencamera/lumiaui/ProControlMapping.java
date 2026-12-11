// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.util.List;
import java.util.Locale;

/** Converts Windows dial stops and Lumia option values to Open Camera units. */
public final class ProControlMapping {
    static final String AUTO = "auto";
    static final String MANUAL_FOCUS = "focus_mode_manual2";
    private static final double NANOS_PER_SECOND = 1_000_000_000.0;
    private static final double NANOS_PER_MILLISECOND = 1_000_000.0;
    // ProDialSpec WHITE_BALANCE stop order, using the Android Camera1/Camera2 preset names.
    private static final String[] WHITE_BALANCE = {
            AUTO, "cloudy-daylight", "daylight", "fluorescent", "incandescent"
    };

    private ProControlMapping() {}

    static String whiteBalance(int index) {
        return WHITE_BALANCE[index];
    }

    static int iso(String value) {
        String number = value.toLowerCase(Locale.ROOT);
        if (number.startsWith("iso")) {
            number = number.substring(3);
        }
        try {
            return Math.max(0, Integer.parseInt(number));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    static String discreteIso(int iso, List<String> supported) {
        if (supported == null) {
            return null;
        }
        for (String value : supported) {
            if (iso == 0 ? AUTO.equalsIgnoreCase(value) : iso(value) == iso) {
                return value;
            }
        }
        return null;
    }

    static long shutterNanoseconds(String stop) {
        if (AUTO.equals(stop)) {
            return 0;
        }
        if (stop.startsWith("1/")) {
            return Math.round(NANOS_PER_SECOND / Integer.parseInt(stop.substring(2)));
        }
        return Math.round(NANOS_PER_SECOND * Double.parseDouble(stop.substring(0, stop.length() - 1)));
    }

    static long shutterFromOption(String milliseconds) {
        try {
            return Math.max(0, Math.round(Double.parseDouble(milliseconds) * NANOS_PER_MILLISECOND));
        } catch (NumberFormatException exception) {
            return 0;
        }
    }

    // review 23.11 #5: Lumia options store sixths of an EV.
    static int evIndex(int sixths, float evStep, int minimum, int maximum) {
        if (!(evStep > 0)) {
            return (int) clamp(0, minimum, maximum);
        }
        return (int) clamp(Math.round(sixths / (6f * evStep)), minimum, maximum);
    }

    static String videoAutoFocusMode(List<String> supported) {
        if (supported.contains("focus_mode_continuous_video")) {
            return "focus_mode_continuous_video";
        }
        return supported.contains("focus_mode_auto") ? "focus_mode_auto" : null;
    }

    static float focusDistance(int percent, float maxDiopters) {
        // ProDialSpec places the infinity stop at 100%; Android infinity is 0 diopters.
        return maxDiopters * (100 - clamp(percent, 0, 100)) / 100f;
    }

    static long clamp(long value, long minimum, long maximum) {
        return Math.max(minimum, Math.min(maximum, value));
    }

    static final class ExposurePair {
        final int iso;
        final long shutter;

        ExposurePair(int iso, long shutter) {
            this.iso = iso;
            this.shutter = shutter;
        }

        boolean automatic() {
            return iso == 0;
        }
    }

    static ExposurePair exposurePair(int iso, long shutter, int meteredIso, long meteredShutter,
                                     int minIso, int maxIso, long minTime, long maxTime) {
        if (iso == 0 && shutter == 0) {
            return new ExposurePair(0, 0);
        }
        return new ExposurePair((int) clamp(iso == 0 ? meteredIso : iso, minIso, maxIso),
                clamp(shutter == 0 ? meteredShutter : shutter, minTime, maxTime));
    }
}
