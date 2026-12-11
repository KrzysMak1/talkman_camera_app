// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ViewfinderGeometryTest {
    @Test
    public void portraitPreviewCoversDockWithCenteredCrop() {
        float scale = ViewfinderGeometry.coverScale(1440, 2504, 1440, 1920);
        assertEquals(2504f / 1920f, scale, 0.0001f);
        assertEquals(-292f, ViewfinderGeometry.scaleFromCenter(0, 1920, scale), 0.001f);
        assertEquals(960f, ViewfinderGeometry.scaleFromCenter(960, 1920, scale), 0.001f);
        assertEquals(2212f, ViewfinderGeometry.scaleFromCenter(1920, 1920, scale), 0.001f);
    }

    @Test
    public void widePreviewCanCoverWidthAndUnlaidViewKeepsUnitScale() {
        assertEquals(1.25f, ViewfinderGeometry.coverScale(1000, 400, 800, 400), 0f);
        assertEquals(1f, ViewfinderGeometry.coverScale(0, 0, 1440, 1920), 0f);
        assertEquals(1f, ViewfinderGeometry.coverScale(1440, 2504, 0, 0), 0f);
        assertEquals(100f, ViewfinderGeometry.scaleFromCenter(100, 1920, 1f), 0f);
    }

    @Test
    public void windowsFacesAndRecordingPauseMatchReferenceGeometry() {
        assertEquals(128f, Epx.px(1440, ViewfinderGeometry.MODE_FACE), 0f);
        assertEquals(144f, Epx.px(1440, ViewfinderGeometry.VIEWFINDER_FACE), 0f);
        assertEquals(4f, Epx.px(1440, ViewfinderGeometry.THUMBNAIL_BORDER), 0f);
        assertEquals(968f, 720 + Epx.px(1440, ViewfinderGeometry.PAUSE_X), 0f);
        assertEquals(2144f, 2368 - Epx.px(1440, ViewfinderGeometry.PAUSE_BOTTOM), 0f);
        assertEquals(60f, Epx.px(1440, ViewfinderGeometry.PAUSE_GLYPH), 0f);
    }
}
