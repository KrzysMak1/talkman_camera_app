// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import net.sourceforge.opencamera.lumiaui.ViewerModel.Action;
import net.sourceforge.opencamera.lumiaui.ViewerModel.Edit;
import net.sourceforge.opencamera.lumiaui.ViewerModel.Kind;

import org.junit.Test;
import java.util.Collections;
import static org.junit.Assert.assertArrayEquals;

import java.util.Arrays;

public class ViewerModelTest {
    @Test public void photoMenuIsTheWindowsOneWithOwnEntriesBeforeFileInfo() {
        assertEquals(Arrays.asList(Action.SLIDESHOW, Action.PRINT, Action.SET_AS, Action.OPEN_GALLERY, Action.INFO),
                ViewerModel.menu(Kind.PHOTO, false, false, 3, true));
        // one photo has no slide show, a phone without printing no "print"
        assertEquals(Arrays.asList(Action.SET_AS, Action.SAVE_VERSION, Action.OPEN_GALLERY, Action.INFO),
                ViewerModel.menu(Kind.PHOTO, false, true, 1, false));
    }

    @Test public void livingImageOffersMotionAndTogglesStill() {
        assertEquals(Arrays.asList(Action.PRINT, Action.SHOW_STILL, Action.SET_AS, Action.PLAY_MOTION,
                Action.PICK_FRAME, Action.SAVE_MOTION, Action.OPEN_GALLERY, Action.INFO),
                ViewerModel.menu(Kind.LIVING, false, false, 1, true));
        assertTrue(ViewerModel.menu(Kind.LIVING, true, false, 1, true).contains(Action.SHOW_LIVING));
        assertFalse(ViewerModel.menu(Kind.LIVING, true, false, 1, true).contains(Action.SHOW_STILL));
    }

    @Test public void videoHasNoPhotoEntries() {
        assertEquals(Arrays.asList(Action.OPEN_GALLERY, Action.INFO),
                ViewerModel.menu(Kind.VIDEO, false, false, 5, true));
        assertEquals(Arrays.asList(Edit.SAVE_FRAMES, Edit.TRIM), ViewerModel.videoEdits(true));
        assertEquals(Arrays.asList(Edit.SAVE_FRAMES), ViewerModel.videoEdits(false));
    }

    @Test public void userChoiceBeatsTheFile() {
        assertTrue(ViewerModel.still(null, true));
        assertFalse(ViewerModel.still(null, false));
        assertFalse(ViewerModel.still(false, true));
        assertTrue(ViewerModel.still(true, false));
    }

    @Test public void transportTime() {
        assertEquals("00:00", ViewerModel.time(-5));
        assertEquals("00:05", ViewerModel.time(5999));
        assertEquals("1:01:00", ViewerModel.time(3660_000));
    }

    @Test public void deletingShowsTheOlderItemElseTheNewer() {
        assertEquals(1, ViewerModel.indexAfterDelete(1, 3));
        assertEquals(1, ViewerModel.indexAfterDelete(2, 2));
        assertEquals(0, ViewerModel.indexAfterDelete(0, 1));
        assertEquals(-1, ViewerModel.indexAfterDelete(0, 0));
    }

    @Test public void slideShowSkipsVideosAndWraps() {
        boolean[] photo = {true, false, true};
        assertEquals(2, ViewerModel.nextSlide(0, photo));
        assertEquals(0, ViewerModel.nextSlide(2, photo));
        assertEquals(-1, ViewerModel.nextSlide(0, new boolean[] {true, false}));
        assertEquals(-1, ViewerModel.nextSlide(0, new boolean[] {true}));
    }

    @Test public void zoomedImageStaysInsideTheView() {
        assertEquals(25f, ViewerModel.clampOffset(-300, 50, 100), 0f);
        assertEquals(0f, ViewerModel.clampOffset(10, 200, 100), 0f);
        assertEquals(-100f, ViewerModel.clampOffset(-500, 200, 100), 0f);
        assertEquals(1f, ViewerModel.clampZoom(0.2f, 5f), 0f);
        assertEquals(5f, ViewerModel.clampZoom(9f, 5f), 0f);
    }

    @Test public void pagerTakesOverAtTheEdge() {
        assertFalse(ViewerModel.canPan(0, 100, 100, 1));
        assertTrue(ViewerModel.canPan(-50, 200, 100, -1));
        assertTrue(ViewerModel.canPan(-50, 200, 100, 1));
        assertFalse(ViewerModel.canPan(0, 200, 100, -1));
        assertFalse(ViewerModel.canPan(-100, 200, 100, 1));
    }

    @Test public void deleteOffersRawOnlyAsItsOwnChoice() {
        assertEquals(Collections.singletonList(ViewerModel.DeleteChoice.PHOTO), ViewerModel.deleteChoices(false));
        assertEquals(Arrays.asList(ViewerModel.DeleteChoice.PHOTO, ViewerModel.DeleteChoice.PHOTO_AND_RAW),
                ViewerModel.deleteChoices(true));
        assertArrayEquals(new String[] {"IMG_1.dng", "IMG_1.DNG"}, ViewerModel.rawNames("IMG_1.jpg"));
        assertEquals(0, ViewerModel.rawNames("IMG_1").length);
        assertEquals(0, ViewerModel.rawNames(null).length);
    }
}
