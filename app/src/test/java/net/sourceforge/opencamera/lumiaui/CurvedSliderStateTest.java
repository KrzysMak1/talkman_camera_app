// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import net.sourceforge.opencamera.lumiaui.CurvedSliderState.Easing;
import net.sourceforge.opencamera.lumiaui.CurvedSliderState.Storyboard;
import net.sourceforge.opencamera.lumiaui.CurvedSliderState.Track;
import org.junit.Test;

import static org.junit.Assert.*;

public class CurvedSliderStateTest {
    private static final float EPSILON = 0.0001f;

    @Test
    public void roundTripsEveryStopThroughItsAngleAndPoint() {
        for (ProDialSpec spec : ProDialSpec.values()) {
            CurvedSliderState state = new CurvedSliderState(spec.values.size());
            for (int index = 0; index < spec.values.size(); index++) {
                float angle = state.indexToAngle(index);
                float x = 225f + CurvedSliderState.xOffset(1.25f * CurvedSliderState.THUMB_ORBIT_RADIUS, angle);
                float y = 740f + CurvedSliderState.yOffset(1.25f * CurvedSliderState.THUMB_ORBIT_RADIUS, angle);
                assertEquals(index, state.angleToIndex(angle));
                assertEquals(index, state.angleToIndex(
                        CurvedSliderState.angleFromPoint(x, y, 225f, 740f)));
            }
        }
    }

    @Test
    public void clampsIndicesAndAnglesAndSnapsHalfwayClockwise() {
        CurvedSliderState wb = new CurvedSliderState(5);
        assertEquals(-49f, wb.indexToAngle(-1), EPSILON);
        assertEquals(49f, wb.indexToAngle(5), EPSILON);
        assertEquals(0, wb.angleToIndex(-110f));
        assertEquals(4, wb.angleToIndex(110f));
        assertEquals(-24.5f, wb.snapAngle(-12.26f), EPSILON);
        assertEquals(0f, wb.snapAngle(-12.25f), EPSILON);
        assertEquals(24.5f, wb.snapAngle(20f), EPSILON);
    }

    @Test
    public void keepsASingleValueCentred() {
        CurvedSliderState state = new CurvedSliderState(1);
        assertEquals(0f, state.indexToAngle(2), EPSILON);
        assertEquals(0, state.angleToIndex(75f));
    }

    @Test
    public void thumbOrbitIsInsideTheAccentArc() {
        assertEquals(130f, CurvedSliderState.THUMB_ORBIT_RADIUS, EPSILON);
        assertEquals(130.5f, CurvedSliderState.ACCENT_RADIUS, EPSILON);
    }

    @Test
    public void mapsRepresentativeMeasuredStops() {
        checkThumb(5, 0, 103, 633);
        checkThumb(5, 1, 157.5f, 592.5f);
        checkThumb(8, 2, 166.5f, 588.5f);
        checkThumb(47, 34, 289.5f, 590.5f);
        checkThumb(19, 12, 270.5f, 584f);
    }

    private void checkThumb(int count, int index, float x, float y) {
        float angle = new CurvedSliderState(count).indexToAngle(index);
        assertEquals(x, 225f + CurvedSliderState.xOffset(1.25f * CurvedSliderState.THUMB_ORBIT_RADIUS, angle), 1f);
        assertEquals(y, 740f + CurvedSliderState.yOffset(1.25f * CurvedSliderState.THUMB_ORBIT_RADIUS, angle), 1f);
    }

    @Test
    public void modelsBringAndAlphaStoryboards() {
        checkTrack(Storyboard.BRING_IN.opacity, 500, 0f, 1f, Easing.LINEAR);
        checkTrack(Storyboard.BRING_OUT.opacity, 500, 1f, 0f, Easing.LINEAR);
        checkTrack(Storyboard.ALPHA_IN.opacity, 300, 0f, 1f, Easing.LINEAR);
        checkTrack(Storyboard.ALPHA_OUT.opacity, 300, 1f, 0f, Easing.LINEAR);
        checkTrack(Storyboard.BRING_IN.rotation(180, 100), 500, 180f, 0f, Easing.EXPONENTIAL_OUT);
        checkTrack(Storyboard.BRING_OUT.rotation(100, -180), 500, 0f, -180f, Easing.EXPONENTIAL_OUT);
        assertTrue(Storyboard.BRING_IN.showAtStart);
        assertTrue(Storyboard.BRING_OUT.collapseAtEnd);
        assertFalse(Storyboard.ALPHA_OUT.collapseAtEnd);
        assertNull(Storyboard.ALPHA_IN.rotation(0f, 0f));
        assertEquals(0.5f, Storyboard.ALPHA_OUT.opacity.at(0.5f), EPSILON);
        assertEquals(0.7310586f, Easing.EXPONENTIAL_OUT.apply(0.5f), EPSILON);
    }

    @Test
    public void rotatesBothOrientationTargetsAlongTheShorterPath() {
        assertNull(Storyboard.ORIENTATION.opacity);
        Track orientation = Storyboard.ORIENTATION.rotation(170f, -170f);
        checkTrack(orientation, 500, 170f, 190f, Easing.EXPONENTIAL_IN_OUT);
        assertEquals(180f, orientation.at(0.5f), EPSILON);
        assertTrue(orientation.at(0.25f) < 175f);
        assertTrue(orientation.at(0.75f) > 185f);
        assertEquals(170f, orientation.at(-0.1f), EPSILON);
        assertEquals(190f, orientation.at(1.1f), EPSILON);
    }

    private void checkTrack(Track track, int duration, float from, float to, Easing easing) {
        assertEquals(duration, track.durationMs);
        assertEquals(from, track.from, EPSILON);
        assertEquals(to, track.to, EPSILON);
        assertEquals(easing, track.easing);
    }
}
