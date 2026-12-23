// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Camera API choice and the conversions between the Lumia options (written for the native
 *  Camera1/HAL1 parameters) and Camera2. Pure Java, for unit tests. */
public final class LumiaCameraApi {
    static final String CAMERA2 = "preference_camera_api_camera2";
    private static final int[] ISO_STOPS = {50, 100, 200, 400, 800, 1600, 3200};

    private LumiaCameraApi() {}

    /** Without native HAL1, "Camera1" would be the platform shim, which has none of the vendor
     *  parameters: use Camera2 then, whatever is stored. The stored value is not changed. */
    public static boolean useCamera2(boolean supportsCamera2, String stored, boolean hal1Unavailable) {
        return supportsCamera2 && (hal1Unavailable || CAMERA2.equals(stored));
    }

    /** Camera2 characteristics in the format of the HAL1 parameters kept in lumia_caps_*.
     *  Null arguments (not reported) leave their entries out. */
    static Map<String, String> capabilities(Long minExposureNs, Long maxExposureNs,
                                            Integer minCompensation, Integer maxCompensation,
                                            Integer minIso, Integer maxIso, Float maxZoom,
                                            boolean kelvin, boolean manualGains) {
        Map<String, String> caps = new LinkedHashMap<>();
        if (minExposureNs != null && maxExposureNs != null) {
            caps.put("min-exposure-time", Double.toString(minExposureNs / 1e6));
            caps.put("max-exposure-time", Double.toString(maxExposureNs / 1e6));
        }
        if (minCompensation != null && maxCompensation != null) {
            caps.put("min-exposure-compensation", Integer.toString(minCompensation));
            caps.put("max-exposure-compensation", Integer.toString(maxCompensation));
        }
        if (minIso != null && maxIso != null) {
            StringBuilder values = new StringBuilder("auto");
            for (int iso : ISO_STOPS) if (iso >= minIso && iso <= maxIso) values.append(",ISO").append(iso);
            caps.put("iso-values", values.toString());
        }
        if (maxZoom != null && maxZoom >= 1) caps.put("zoom-ratios", "100," + Math.round(maxZoom * 100));
        String modes = kelvin ? "color-temperature" : "";
        if (manualGains) modes += (modes.isEmpty() ? "" : ",") + "rbgb-gains";
        caps.put("manual-wb-modes", modes);
        return caps;
    }

    /** Still size for the Lumia aspect/resolution options from {width, height} candidates, or null. */
    static int[] pictureSize(String aspect, String resolution, int cameraId, List<int[]> sizes) {
        double desired = "16:9".equals(aspect) ? 16.0 / 9.0 : 4.0 / 3.0;
        long limit = "full".equals(resolution) ? Long.MAX_VALUE : (long) (Double.parseDouble(resolution) * 1100000);
        if (cameraId == 1) limit = Math.min(limit, 5500000);
        int[] best = null;
        for (int[] s : sizes) {
            long pixels = (long) s[0] * s[1];
            if (Math.abs((double) s[0] / s[1] - desired) < 0.03 && pixels <= limit
                    && (best == null || pixels > (long) best[0] * best[1])) best = s;
        }
        return best;
    }

    /** Index of the driver zoom step nearest to the option, or -1 when the module cannot zoom that far. */
    public static int zoomIndex(double zoom, List<Integer> ratios) {
        if (ratios == null || ratios.isEmpty() || zoom * 100 > ratios.get(ratios.size() - 1)) return -1;
        int best = 0;
        for (int i = 1; i < ratios.size(); i++)
            if (Math.abs(ratios.get(i) - zoom * 100) < Math.abs(ratios.get(best) - zoom * 100)) best = i;
        return best;
    }

    /** The stored shutter option (ms) if the native path would accept it, else "0" (automatic). */
    public static String shutterOption(String milliseconds, int cameraId) {
        try {
            double ms = Double.parseDouble(milliseconds);
            return ms >= 0 && ms <= (cameraId == 0 ? 4000 : 1000) ? milliseconds : "0";
        } catch (NumberFormatException e) {
            return "0";
        }
    }
}
