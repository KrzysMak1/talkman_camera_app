// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class PanoramaGuidanceStateTest {
    @Test
    public void pitchUsesBothSignsAndTheCurrentTargetTolerance() {
        float tolerance = radians(1);
        assertEquals(PanoramaGuidanceState.Tilt.NONE, PanoramaGuidanceState.tilt(tolerance, tolerance));
        assertEquals(PanoramaGuidanceState.Tilt.NONE, PanoramaGuidanceState.tilt(-tolerance, tolerance));
        assertEquals(PanoramaGuidanceState.Tilt.UP, PanoramaGuidanceState.tilt(radians(1.1f), tolerance));
        assertEquals(PanoramaGuidanceState.Tilt.DOWN, PanoramaGuidanceState.tilt(radians(-1.1f), tolerance));
        assertEquals(PanoramaGuidanceState.Tilt.NONE, PanoramaGuidanceState.tilt(radians(1.1f), radians(2)));
    }

    @Test
    public void panningGuidanceDistinguishesFastReverseAndRejectedMotion() {
        assertEquals(PanoramaGuidanceState.Panning.CONTINUE, PanoramaGuidanceState.panning(0f, false));
        assertEquals(PanoramaGuidanceState.Panning.CONTINUE, PanoramaGuidanceState.panning(radians(20), false));
        assertEquals(PanoramaGuidanceState.Panning.SLOW_DOWN, PanoramaGuidanceState.panning(radians(20.1f), false));
        assertEquals(PanoramaGuidanceState.Panning.SLOW_DOWN, PanoramaGuidanceState.panning(radians(30), true));
        assertEquals(PanoramaGuidanceState.Panning.CONTINUE, PanoramaGuidanceState.panning(radians(-2), false));
        assertEquals(PanoramaGuidanceState.Panning.SLOWLY, PanoramaGuidanceState.panning(radians(-2.1f), false));
        assertEquals(PanoramaGuidanceState.Panning.SLOWLY, PanoramaGuidanceState.panning(0f, true));
    }

    @Test
    public void bandAndRowsUseTheFullDisplayMidline() {
        assertEquals(257f, PanoramaGuidanceState.bandTop(320f), 0f);
        assertEquals(383f, PanoramaGuidanceState.bandBottom(320f), 0f);
        assertEquals(233.75f, PanoramaGuidanceState.topBaseline(320f), 0f);
        assertEquals(419.75f, PanoramaGuidanceState.bottomBaseline(320f), 0f);
    }

    @Test
    public void arrowTracksPitchAndKeepsTheWholeGlyphInsideTheBand() {
        assertEquals(338f, PanoramaGuidanceState.arrowX(360f), 0f);
        assertEquals(320f, PanoramaGuidanceState.arrowY(320f, 0f), 0f);
        assertEquals(312f, PanoramaGuidanceState.arrowY(320f, radians(2)), 0.001f);
        assertEquals(328f, PanoramaGuidanceState.arrowY(320f, radians(-2)), 0.001f);
        assertEquals(269f, PanoramaGuidanceState.arrowY(320f, radians(30)), 0f);
        assertEquals(371f, PanoramaGuidanceState.arrowY(320f, radians(-30)), 0f);
    }

    @Test
    public void activePanoramaUsesTheRedStopSquare() {
        CaptureButtonState state = CaptureButtonState.of(CaptureButtonState.Mode.PANORAMA_RECORDING,
                CaptureButtonState.Interaction.NORMAL);
        assertTrue(state.stopMark);
        assertEquals(20f, state.glyphSize, 0f);
        assertEquals(0xFFEC1C24, state.icon);
    }

    @Test
    public void readyPlaceholderFadesOutAtStartAndBackInAtStop() {
        assertEquals(70.75f, PanoramaGuidanceState.PLACEHOLDER_WIDTH, 0f);
        assertEquals(1f, PanoramaGuidanceState.placeholderOpacity(true, 0), 0f);
        assertEquals(0.5f, PanoramaGuidanceState.placeholderOpacity(true, 250), 0f);
        assertEquals(0f, PanoramaGuidanceState.placeholderOpacity(true, 500), 0f);
        assertEquals(0f, PanoramaGuidanceState.placeholderOpacity(false, 0), 0f);
        assertEquals(1f, PanoramaGuidanceState.placeholderOpacity(false, 500), 0f);
    }

    @Test
    public void imageFadeWaitsThreeHundredMilliseconds() {
        assertEquals(0f, PanoramaGuidanceState.frameOpacity(299), 0f);
        assertEquals(0.35f, PanoramaGuidanceState.frameOpacity(400), 0.0001f);
        assertEquals(0.70f, PanoramaGuidanceState.frameOpacity(500), 0.0001f);
    }

    @Test
    public void startArrowUsesSineEaseOutAndStopsAtRightInset() {
        assertEquals(93f, PanoramaGuidanceState.arrowX(360f, 0), 0f);
        assertEquals(266.241f, PanoramaGuidanceState.arrowX(360f, 500), 0.001f);
        assertEquals(338f, PanoramaGuidanceState.arrowX(360f, 1000), 0f);
        assertEquals(338f, PanoramaGuidanceState.arrowX(360f, 1200), 0f);
    }

    private static float radians(float degrees) {
        return (float) Math.toRadians(degrees);
    }
}
