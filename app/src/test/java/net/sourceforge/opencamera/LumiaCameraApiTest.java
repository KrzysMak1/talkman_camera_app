// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class LumiaCameraApiTest {
    private static final String OLD = "preference_camera_api_old";
    private static final String NEW = "preference_camera_api_camera2";

    @Test public void storedChoiceKeptWhileNativeCamera1Works() {
        assertFalse(LumiaCameraApi.useCamera2(true, OLD, false));
        assertTrue(LumiaCameraApi.useCamera2(true, NEW, false));
    }

    @Test public void camera2WhenNativeCamera1IsMissing() {
        assertTrue(LumiaCameraApi.useCamera2(true, OLD, true));
    }

    @Test public void deviceWithoutCamera2StaysOnCamera1() {
        assertFalse(LumiaCameraApi.useCamera2(false, OLD, true));
        assertFalse(LumiaCameraApi.useCamera2(false, NEW, true));
    }

    @Test public void capabilitiesUseHal1Format() {
        Map<String, String> caps = LumiaCameraApi.capabilities(62500L, 4000000000L, -12, 12,
                100, 1600, 4f, true, true);
        assertEquals("0.0625", caps.get("min-exposure-time"));
        assertEquals("4000.0", caps.get("max-exposure-time"));
        assertEquals("-12", caps.get("min-exposure-compensation"));
        assertEquals("12", caps.get("max-exposure-compensation"));
        assertEquals("auto,ISO100,ISO200,ISO400,ISO800,ISO1600", caps.get("iso-values"));
        assertEquals("100,400", caps.get("zoom-ratios"));
        assertEquals("color-temperature,rbgb-gains", caps.get("manual-wb-modes"));
    }

    @Test public void unreportedCapabilitiesAreLeftOut() {
        Map<String, String> caps = LumiaCameraApi.capabilities(null, null, null, null, null, null, null, false, false);
        assertEquals(1, caps.size());
        assertEquals("", caps.get("manual-wb-modes"));
    }

    @Test public void pictureSizeFollowsAspectAndLimit() {
        List<int[]> sizes = Arrays.asList(new int[]{4992, 3744}, new int[]{5344, 3008},
                new int[]{3072, 2304}, new int[]{2592, 1944});
        assertArrayEquals(new int[]{4992, 3744}, LumiaCameraApi.pictureSize("4:3", "full", 0, sizes));
        assertArrayEquals(new int[]{5344, 3008}, LumiaCameraApi.pictureSize("16:9", "full", 0, sizes));
        assertArrayEquals(new int[]{3072, 2304}, LumiaCameraApi.pictureSize("4:3", "8", 0, sizes));
        assertArrayEquals(new int[]{2592, 1944}, LumiaCameraApi.pictureSize("4:3", "full", 1, sizes));
        assertNull(LumiaCameraApi.pictureSize("16:9", "5", 0, sizes));
    }

    @Test public void zoomPicksNearestStep() {
        List<Integer> ratios = Arrays.asList(100, 147, 205, 400);
        assertEquals(0, LumiaCameraApi.zoomIndex(1.0, ratios));
        assertEquals(1, LumiaCameraApi.zoomIndex(1.5, ratios));
        assertEquals(3, LumiaCameraApi.zoomIndex(4.0, ratios));
        assertEquals(-1, LumiaCameraApi.zoomIndex(4.5, ratios));
        assertEquals(-1, LumiaCameraApi.zoomIndex(1.0, null));
    }

    @Test public void shutterLimitsMatchNativePath() {
        assertEquals("4000", LumiaCameraApi.shutterOption("4000", 0));
        assertEquals("0", LumiaCameraApi.shutterOption("2000", 1));
        assertEquals("0.0625", LumiaCameraApi.shutterOption("0.0625", 1));
        assertEquals("0", LumiaCameraApi.shutterOption("x", 0));
    }
}
