// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static net.sourceforge.opencamera.lumiaui.WindowsScreensState.CameraPage.*;
import static net.sourceforge.opencamera.lumiaui.WindowsScreensState.*;
import static org.junit.Assert.*;

public class WindowsScreensStateTest {
    @Test
    public void cameraErrorTakesPriorityOverBusyAndSuspended() {
        assertEquals(ERROR, cameraPage(true, true, false, true, 3000));
        assertEquals(BUSY, cameraPage(false, true, false, false, 0));
        assertEquals(VIEWFINDER, cameraPage(false, false, false, false, 3000));
    }

    @Test
    public void openingAndGalleryReturnWaitUntilThePreviewSettles() {
        assertEquals(VIEWFINDER, cameraPage(false, false, null, true, 1499));
        assertEquals(SUSPENDED, cameraPage(false, false, null, true, 1500));
        assertEquals(VIEWFINDER, cameraPage(false, false, null, false, 1501));
        assertEquals(VIEWFINDER, cameraPage(false, true, null, true, 1499));
        assertEquals(ERROR, cameraPage(false, true, null, true, 1500));
        assertEquals(ERROR, cameraPage(false, true, true, false, 1500));
    }

    @Test
    public void panoramaWaitsForBothStopAnimationAndSaveQueue() {
        assertTrue(panoramaFinishing(499, false));
        assertFalse(panoramaFinishing(500, false));
        assertTrue(panoramaFinishing(2000, true));
        assertFalse(panoramaFinishing(2000, false));
    }

    @Test
    public void guidanceEntersAndLeavesOverTwoHundredMs() {
        assertEquals(0f, guidanceProgress(-1), 0f);
        assertEquals(.5f, guidanceProgress(100), 0f);
        assertEquals(1f, guidanceProgress(201), 0f);
    }

    @Test
    public void sdStartsAfterDelayAndRepeatsWithAutoReverse() {
        assertEquals(0f, sdOpacity(199), 0f);
        assertEquals(1f, sdOpacity(200), 0f);
        assertEquals(.5f, sdOpacity(450), 0f);
        assertEquals(0f, sdOpacity(700), 0f);
        assertEquals(.5f, sdOpacity(950), 0f);
        assertEquals(1f, sdOpacity(1200), 0f);
    }

    @Test
    public void trimGeometryPreservesHandleHitBandsAndTrackRoom() {
        assertEquals(40, trimLabelInset(640, 40, 44, 80, 20), 0f);
        assertEquals(36, trimLabelInset(360, 40, 44, 80, 20), 0f);
        assertEquals(0, trimLabelInset(240, 40, 44, 80, 20), 0f);
        assertEquals(0, trimTrackWidth(39, 20), 0f);
        assertEquals(80, trimTrackWidth(120, 20), 0f);
        assertTrue(useTrimHandle(29, 30, 15, 15));
        assertFalse(useTrimHandle(30, 30, 15, 15));
        assertFalse(useTrimHandle(29, 30, 15.1f, 15));
    }
}
