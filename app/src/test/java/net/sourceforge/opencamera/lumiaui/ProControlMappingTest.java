// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import java.util.Arrays;

import static net.sourceforge.opencamera.lumiaui.ProControlMapping.*;
import static org.junit.Assert.*;

public class ProControlMappingTest {
    @Test
    public void videoAutoFocusPrefersContinuousAndFallsBackToAuto() {
        assertEquals("focus_mode_continuous_video", ProControlMapping.videoAutoFocusMode(
                java.util.Arrays.asList("focus_mode_auto", "focus_mode_continuous_video", "focus_mode_manual2")));
        assertEquals("focus_mode_auto", ProControlMapping.videoAutoFocusMode(
                java.util.Arrays.asList("focus_mode_auto", "focus_mode_manual2")));
        assertNull(ProControlMapping.videoAutoFocusMode(java.util.Collections.singletonList("focus_mode_manual2")));
    }

    @Test
    public void whiteBalanceUsesWindowsOrderAndAndroidPresets() {
        assertEquals("auto", whiteBalance(0));
        assertEquals("cloudy-daylight", whiteBalance(1));
        assertEquals("daylight", whiteBalance(2));
        assertEquals("fluorescent", whiteBalance(3));
        assertEquals("incandescent", whiteBalance(4));
    }

    @Test
    public void isoUsesVendorSpellingAndRejectsUnlistedStops() {
        assertEquals(0, iso("auto"));
        assertEquals(0, iso("ISO_HJR"));
        assertEquals(50, iso("ISO50"));
        assertEquals(800, iso("800"));
        assertEquals("ISO800", discreteIso(800, Arrays.asList("auto", "100", "ISO800")));
        assertEquals("auto", discreteIso(0, Arrays.asList("ISO_HJR", "auto", "100")));
        assertNull(discreteIso(50, Arrays.asList("auto", "ISO100")));
    }

    @Test
    public void shutterConvertsSpecStopsAndLegacyMilliseconds() {
        assertEquals(0, shutterNanoseconds("auto"));
        assertEquals(62_500, shutterNanoseconds("1/16000"));
        assertEquals(2_500_000, shutterNanoseconds("1/400"));
        assertEquals(16_666_667, shutterNanoseconds("1/60"));
        assertEquals(300_000_000, shutterNanoseconds("0.3s"));
        assertEquals(4_000_000_000L, shutterNanoseconds("4s"));
        assertEquals(16_666_667, shutterFromOption("16.666667"));
        assertEquals(0, shutterFromOption("0"));
        assertEquals(0, shutterFromOption("bad"));
        long previous = 0;
        for (ProDialSpec.Value stop : ProDialSpec.SHUTTER_SPEED.values.subList(1,
                ProDialSpec.SHUTTER_SPEED.values.size())) {
            long nanoseconds = shutterNanoseconds(stop.label);
            assertTrue(stop.label, nanoseconds > previous);
            previous = nanoseconds;
        }
    }

    @Test
    public void evConvertsSixthsToTheActiveCameraStep() {
        // review 23.11 #5
        assertEquals(6, evIndex(6, 1f / 6f, -18, 18));
        assertEquals(3, evIndex(6, 1f / 3f, -18, 18));
        assertEquals(2, evIndex(6, 1f / 2f, -18, 18));
        assertEquals(-2, evIndex(-5, 1f / 2f, -18, 18));
        assertEquals(3, evIndex(12, 1f / 3f, -2, 3));
        assertEquals(-2, evIndex(-12, 1f / 3f, -2, 3));
        assertEquals(0, evIndex(1, 0f, -3, 3));
    }

    @Test
    public void focusMovesFromNearToInfinityAndClamps() {
        assertEquals(8f, focusDistance(-1, 8f), 0f);
        assertEquals(6f, focusDistance(25, 8f), 0f);
        assertEquals(0f, focusDistance(101, 8f), 0f);
    }

    @Test
    public void camera2ExposurePairReturnsToAeAndClampsEitherManualChoice() {
        ExposurePair automatic = exposurePair(0, 0, 200, 10_000, 100, 1600, 100_000, 1_000_000_000);
        assertTrue(automatic.automatic());
        assertEquals(0, automatic.shutter);
        ExposurePair isoOnly = exposurePair(50, 0, 200, 10_000, 100, 1600, 100_000, 1_000_000_000);
        assertEquals(100, isoOnly.iso);
        assertEquals(100_000, isoOnly.shutter);
        ExposurePair shutterOnly = exposurePair(0, 4_000_000_000L, 3200, 10_000,
                100, 1600, 100_000, 1_000_000_000);
        assertEquals(1600, shutterOnly.iso);
        assertEquals(1_000_000_000, shutterOnly.shutter);
    }
}
