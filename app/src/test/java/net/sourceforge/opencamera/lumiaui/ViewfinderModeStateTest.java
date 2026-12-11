// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static net.sourceforge.opencamera.lumiaui.ViewfinderModeState.Mode;
import static org.junit.Assert.*;

public class ViewfinderModeStateTest {
    @Test
    public void photoIdleOffersPanoramaAndVideo() {
        assertIdle(Mode.PHOTO, WinGlyphs.PANORAMA, WinGlyphs.VIDEO, false);
    }

    @Test
    public void videoIdleOffersPhotoAndPanoramaWithZeroCounter() {
        assertIdle(Mode.VIDEO, WinGlyphs.PHOTO, WinGlyphs.PANORAMA, true);
        assertEquals("00:00", ViewfinderModeState.of(Mode.VIDEO, false, false).counterText(12345));
    }

    @Test
    public void existingPanoramaModeCanReturnToPhotoOrVideo() {
        assertIdle(Mode.PANORAMA, WinGlyphs.VIDEO, WinGlyphs.PHOTO, false);
    }

    @Test
    public void videoStartupHidesIdleControlsBeforePauseIsAvailable() {
        ViewfinderModeState state = ViewfinderModeState.of(Mode.VIDEO, false, false, true);
        assertTrue(state.startingVideo);
        assertFalse(state.showIdleControls);
        assertEquals(CaptureButtonState.Mode.VIDEO, state.captureMode);
        assertTrue(state.showCounter);
        assertNull(state.pauseGlyph);
        assertEquals("00:00", state.counterText(5000));
    }

    @Test
    public void recordingReplacesIdleControlsWithStopAndPause() {
        ViewfinderModeState state = ViewfinderModeState.of(Mode.VIDEO, true, false);
        assertFalse(state.showIdleControls);
        assertEquals(CaptureButtonState.Mode.VIDEO_RECORDING, state.captureMode);
        assertTrue(CaptureButtonState.of(state.captureMode, CaptureButtonState.Interaction.NORMAL).stopMark);
        assertEquals(WinGlyphs.PAUSE, state.pauseGlyph);
        assertTrue(state.showCounter);
        assertFalse(state.showPausedLabel);
        assertEquals("00:03", state.counterText(3999));
        assertEquals("00:04", state.counterText(4000));
    }

    @Test
    public void pausedKeepsStopAndUsesSelectedTwoBarGlyph() {
        ViewfinderModeState state = ViewfinderModeState.of(Mode.VIDEO, true, true);
        assertFalse(state.showIdleControls);
        assertEquals(CaptureButtonState.Mode.VIDEO_RECORDING, state.captureMode);
        assertTrue(state.showCounter);
        assertTrue(state.showPausedLabel);
        assertEquals(WinGlyphs.RESUME, state.pauseGlyph);
        assertEquals("\uE769", state.pauseGlyph.text);
        // Preview supplies accumulated recording time while paused.
        assertEquals("01:03", state.counterText(63000));
    }

    @Test
    public void pausedFlagWithoutRecordingDoesNotDisplayPausedState() {
        ViewfinderModeState state = ViewfinderModeState.of(Mode.VIDEO, false, true);
        assertTrue(state.showIdleControls);
        assertFalse(state.showPausedLabel);
        assertNull(state.pauseGlyph);
    }

    @Test
    public void counterClampsNegativeTimeAndKeepsMinutesBeyondAnHour() {
        ViewfinderModeState state = ViewfinderModeState.of(Mode.VIDEO, true, false);
        assertEquals("00:00", state.counterText(-2000));
        assertEquals("59:59", state.counterText(3599999));
        assertEquals("60:00", state.counterText(3600000));
    }

    private static void assertIdle(Mode mode, WinGlyphs left, WinGlyphs right, boolean counter) {
        ViewfinderModeState state = ViewfinderModeState.of(mode, false, false);
        assertEquals(mode, state.title);
        assertEquals(left, state.leftGlyph);
        assertEquals(right, state.rightGlyph);
        assertTrue(state.showIdleControls);
        assertEquals(counter, state.showCounter);
        assertFalse(state.showPausedLabel);
        assertNull(state.pauseGlyph);
    }
}
