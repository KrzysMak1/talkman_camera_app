// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static net.sourceforge.opencamera.lumiaui.ZoomSliderState.*;
import static org.junit.Assert.*;

public class ZoomSliderStateTest {
    @Test
    public void fadeWaitsUntilGestureEndsAndIdleHoldExpires() {
        assertFalse(shouldHide(true, 5000));
        assertFalse(shouldHide(false, 1999));
        assertTrue(shouldHide(false, 2000));
    }

    @Test
    public void xamlGeometryAndFade() {
        assertEquals(8f, ROOT_MARGIN, 0f);
        assertEquals(8f, SLIDER_MARGIN, 0f);
        assertEquals(180f, SLIDER_LENGTH, 0f);
        assertEquals(40f, SLIDER_THICKNESS, 0f);
        assertEquals(36f, BUTTON_SIZE, 0f);
        assertEquals(24f, BUTTON_FACE, 0f);
        assertEquals(12f, BUTTON_RADIUS, 0f);
        assertEquals(0f, opacityAt(0f, true, 0), 0f);
        assertEquals(0.5f, opacityAt(0f, true, 150), 0f);
        assertEquals(1f, opacityAt(0f, true, 300), 0f);
        assertEquals(0.5f, opacityAt(1f, false, 150), 0f);
        assertEquals(0f, opacityAt(1f, false, 400), 0f);
        assertEquals(0.2f, opacityAt(0.4f, false, 150), 0f);
    }

    @Test
    public void recordedTrackAndThumbGeometry() {
        assertEquals(15f, GLYPH_SIZE, 0f);
        assertEquals(21f, 20f + TRACK_AXIS_OFFSET, 0f);
        assertEquals(2f, TRACK_STROKE, 0f);
        assertEquals(0x66FFFFFF, TRACK_COLOR);
        assertEquals(8f, THUMB_LENGTH, 0f);
        assertEquals(24f, THUMB_WIDTH, 0f);
        assertEquals(4f, THUMB_RADIUS, 0f);
        assertEquals(0xFF3E65FF, THUMB_COLOR);
    }

    @Test
    public void mappingClampingAndSteps() {
        ZoomSliderState state = new ZoomSliderState();
        state.setRange(2f, 12f);
        assertEquals(2f, state.getZoom(), 0f);
        assertEquals(7f, state.zoomAt(0.5f), 0f);
        assertEquals(2f, state.zoomAt(-1f), 0f);
        assertEquals(12f, state.zoomAt(2f), 0f);
        state.setZoom(7f);
        assertEquals(0.5f, state.fraction(), 0f);
        assertEquals(8f, state.steppedZoom(true), 0f);
        assertEquals(6f, state.steppedZoom(false), 0f);
        state.setZoom(99f);
        assertEquals(12f, state.getZoom(), 0f);
        assertEquals(12f, state.steppedZoom(true), 0f);
        state.setZoom(-99f);
        assertEquals(2f, state.getZoom(), 0f);
        assertEquals(2f, state.steppedZoom(false), 0f);
        state.setRange(4f, 4f);
        assertEquals(4f, state.getZoom(), 0f);
        assertEquals(0f, state.fraction(), 0f);
    }

    @Test
    public void trackEndsMapInBothDirections() {
        assertEquals(0f, fractionAt(10f, 10f, 190f), 0f);
        assertEquals(1f, fractionAt(190f, 10f, 190f), 0f);
        assertEquals(1f, fractionAt(5f, 190f, 10f), 0f);
        assertEquals(0f, fractionAt(200f, 190f, 10f), 0f);
        assertEquals(0.5f, fractionAt(100f, 190f, 10f), 0f);
    }
}
