// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import static net.sourceforge.opencamera.lumiaui.CaptureButtonState.Interaction;
import static net.sourceforge.opencamera.lumiaui.CaptureButtonState.Mode;
import static net.sourceforge.opencamera.lumiaui.CaptureButtonState.Orientation;
import static org.junit.Assert.assertEquals;

public class CaptureButtonStateTest {
    @Test
    public void photoUsesPhotoGlyphForAllInteractions() {
        assertDefaultGlyphStates(Mode.PHOTO, "\uE722");
    }

    @Test
    public void countdownHighlightsThePhotoFillAndKeepsTheWhiteOutline() {
        assertState(Mode.PHOTO, Interaction.COUNTDOWN, "\uE722", 24, 0x99FFFFFF, 0xFF000000, false, -1);
    }

    @Test
    public void videoUsesVideoGlyphForAllInteractions() {
        assertDefaultGlyphStates(Mode.VIDEO, "\uE714");
    }

    @Test
    public void panoramaUsesPanoramaGlyphForAllInteractions() {
        assertDefaultGlyphStates(Mode.PANORAMA, "\uE7B0");
    }

    @Test
    public void recordingUsesTheCaptureRectangleUntilBlocked() {
        assertState(Mode.VIDEO_RECORDING, Interaction.NORMAL, "", 20, 0xFFFFFFFF, 0xFFEC1C24, true, -1);
        assertState(Mode.VIDEO_RECORDING, Interaction.PRESSED, "", 20, 0x99FFFFFF, 0xFFEC1C24, true, -1);
        assertState(Mode.VIDEO_RECORDING, Interaction.DISABLED, "\uE714", 24, 0x99FFFFFF, 0xFF000000, false, 0);
    }

    @Test
    public void geometryMatchesTheTemplate() {
        assertEquals(72, CaptureButtonState.DIAMETER, 0f);
        assertEquals(2, CaptureButtonState.RING_STROKE, 0f);
        assertEquals(64, CaptureButtonState.CONTENT_SIZE, 0f);
        assertEquals(32, CaptureButtonState.CONTENT_RADIUS, 0f);
        assertEquals(2, CaptureButtonState.STOP_RADIUS, 0f);
    }

    @Test
    public void orientationAndVisibilityUseGeneratedTransitionDurations() {
        assertEquals(500, CaptureButtonState.ORIENTATION_MS);
        assertEquals(200, CaptureButtonState.VISIBILITY_MS);
        assertEquals(-90, Orientation.PORTRAIT.xamlAngle);
        assertEquals(90, Orientation.PORTRAIT_FLIPPED.xamlAngle);
        assertEquals(0, Orientation.LANDSCAPE.xamlAngle);
        assertEquals(180, Orientation.LANDSCAPE_FLIPPED.xamlAngle);
        assertEquals(270, Orientation.PORTRAIT.transitionTargetFrom(Orientation.LANDSCAPE_FLIPPED));
        assertEquals(-180, Orientation.LANDSCAPE_FLIPPED.transitionTargetFrom(Orientation.PORTRAIT));
        assertEquals(-90, Orientation.PORTRAIT.transitionTargetFrom(Orientation.LANDSCAPE));
    }

    private static void assertDefaultGlyphStates(Mode mode, String glyph) {
        assertState(mode, Interaction.NORMAL, glyph, 24, 0xFFFFFFFF, 0xFF000000, false, -1);
        assertState(mode, Interaction.PRESSED, glyph, 24, 0x99FFFFFF, 0xFF000000, false, -1);
        assertState(mode, Interaction.DISABLED, glyph, 24, 0x99FFFFFF, 0xFF000000, false, 0);
    }

    private static void assertState(Mode mode, Interaction interaction, String glyph, int glyphSize,
                                    int fill, int icon, boolean stopMark, int transitionMs) {
        CaptureButtonState state = CaptureButtonState.of(mode, interaction);
        assertEquals(glyph, state.glyph);
        assertEquals(glyphSize, state.glyphSize, 0f);
        assertEquals(fill, state.fill);
        assertEquals(icon, state.icon);
        assertEquals(0xFFFFFFFF, state.stroke);
        assertEquals(0x99000000, state.semiBackground);
        assertEquals(stopMark, state.stopMark);
        assertEquals(transitionMs, state.pointerTransitionMs);
    }

    @Test public void shutterIsDisabledWhileTheSaveQueueIsFull() {
        assertTrue(CaptureButtonState.enabled(true, false, false));
        assertFalse(CaptureButtonState.enabled(true, false, true));
        assertTrue(CaptureButtonState.enabled(true, true, true)); // a burst or timer can still be cancelled
        assertFalse(CaptureButtonState.enabled(false, false, false));
    }
}
