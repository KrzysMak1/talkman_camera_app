// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class WinSettingsModelTest {
    @Test
    public void windowsBindingsDoNotRepeatInExtras() {
        for (String id : Arrays.asList("camera_button_hold", "aspect", "grid", "resolution",
                "format", "focus_light", "interval", "living_images", "video_resolution",
                "video_fps", "video_stabilization", "storage", "location")) {
            assertFalse(id, WinSettingsModel.isExtra(id));
        }
        assertTrue(WinSettingsModel.isExtra("timer"));
        assertTrue(WinSettingsModel.isExtra("living_motion"));
    }

    @Test
    public void rearVideoChoicesFollowWindowsOrderAndKeepBothPreferenceValues() {
        assertEquals(Arrays.asList("8/30", "8/25", "8/24", "6/60", "6/30", "6/25", "6/24",
                "5/60", "5/30", "5/25", "5/24"), WinSettingsModel.videoChoices(true));
        assertEquals(Arrays.asList("6/30", "6/25", "6/24", "5/30", "5/25", "5/24"),
                WinSettingsModel.videoChoices(false));
        assertEquals("6/30", WinSettingsModel.videoSelection("6", "default"));
        assertEquals("6/30", WinSettingsModel.videoSelection("1_r1920x1080", "default"));
        assertEquals("5/120", WinSettingsModel.videoSelection("5", "120"));
    }

    @Test
    public void photoSelectionRecognizesExistingValuesWithoutChangingOtherModes() {
        assertEquals("full/jpeg", WinSettingsModel.photoSelection("20", "jpeg"));
        assertEquals("full/jpeg-dng", WinSettingsModel.photoSelection("full", "jpeg-dng"));
        assertEquals("8/jpeg-dng", WinSettingsModel.photoSelection("8", "jpeg-dng"));
        assertEquals("5/jpeg", WinSettingsModel.photoSelection("5", "jpeg"));
        assertEquals("full/dng", WinSettingsModel.photoSelection("full", "dng"));
    }

    @Test
    public void nativePictureSizeUsesLargestMatchingRatioUnderCap() {
        String[] sizes = {"broken", "4992 3744", "3840 2160", "1920 1080", "5120 2880", "3264 2448"};
        assertEquals("3840 2160", WinSettingsModel.pictureSize("16:9", "8", Arrays.asList(sizes)));
        assertEquals("3264 2448", WinSettingsModel.pictureSize("4:3", "8", Arrays.asList(sizes)));
        assertEquals("4992 3744", WinSettingsModel.pictureSize("4:3", "full", Arrays.asList(sizes)));
        assertNull(WinSettingsModel.pictureSize("16:9", "8", Collections.singletonList("640 480")));
        assertNull(WinSettingsModel.pictureSize("16:9", "old", Arrays.asList(sizes)));
    }

    @Test public void flickerReductionFollowsTheEngine() {
        assertEquals(java.util.Arrays.asList("auto", "50hz", "60hz"),
                WinSettingsModel.antibandingChoices(null, "auto"));
        assertEquals(java.util.Arrays.asList("auto", "50hz", "60hz", "off"), WinSettingsModel.antibandingChoices(
                java.util.Arrays.asList("off", "50hz", "60hz", "auto"), "off"));
        assertEquals(java.util.Arrays.asList("auto", "50hz"), WinSettingsModel.antibandingChoices(
                java.util.Arrays.asList("auto", "50hz"), "auto"));
        assertEquals(java.util.Collections.emptyList(), WinSettingsModel.antibandingChoices(
                java.util.Arrays.asList("auto"), "off"));
    }

    @Test public void settingsSlideUsesTheExponentialEaseOut() {
        assertEquals(0f, WinSettingsModel.easeOut(0), 1e-6f);
        assertEquals(1f, WinSettingsModel.easeOut(1), 1e-6f);
        assertEquals(0.9526f, WinSettingsModel.easeOut(0.5f), 1e-3f);
    }
}
