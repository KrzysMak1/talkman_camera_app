// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Pro dial index <-> Lumia option values (keys and formats of assets/lumia_features.json, read back by
 *  ProCameraControls at camera setup): iso "auto"/"ISO400", shutter milliseconds ("0" = auto), ev in 1/6 EV steps,
 *  wb preset name, focus "auto"/"manual"(+focus_position %)/"infinity". Pure Java. */
final class ProDialBinding {
    private ProDialBinding() {}

    static Map<String, String> options(ProDialSpec spec, int index) {
        Map<String, String> r = new HashMap<>();
        String label = spec.values.get(index).label;
        switch (spec) {
            case WHITE_BALANCE:
                r.put("wb", ProControlMapping.whiteBalance(index));
                break;
            case ISO:
                r.put("iso", index == 0 ? "auto" : "ISO" + label);
                break;
            case SHUTTER_SPEED:
                r.put("shutter", index == 0 ? "0" : milliseconds(ProControlMapping.shutterNanoseconds(label)));
                break;
            case EV:
                r.put("ev", String.valueOf(Math.round(Double.parseDouble(label) * 3) * 2));
                break;
            case FOCUS:
                if (index == 0) {
                    r.put("focus", "auto");
                } else if (index == spec.values.size() - 1) {
                    r.put("focus", "infinity");
                } else {
                    r.put("focus", "manual");
                    r.put("focus_position", String.valueOf(index - 1));
                }
                break;
        }
        return r;
    }

    /** Dial index for stored options; unknown or missing values give the spec default. */
    static int index(ProDialSpec spec, Map<String, String> stored) {
        for (int i = 0; i < spec.values.size(); i++) {
            Map<String, String> want = options(spec, i);
            boolean match = true;
            for (Map.Entry<String, String> e : want.entrySet()) {
                String have = stored.get(e.getKey());
                if (have == null || !same(have, e.getValue())) {
                    match = false;
                    break;
                }
            }
            if (match) {
                return i;
            }
        }
        return spec.defaultIndex;
    }

    private static boolean same(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        try {
            return Math.abs(Double.parseDouble(a) - Double.parseDouble(b)) < 1e-3;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static String milliseconds(long nanos) {
        double ms = nanos / 1_000_000.0;
        if (Math.abs(ms - Math.rint(ms)) < 1e-6) {
            return String.valueOf((long) Math.rint(ms));
        }
        return String.format(Locale.ROOT, "%.6f", ms).replaceAll("0+$", "");
    }
}
