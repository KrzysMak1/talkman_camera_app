// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ViewfinderMotionTest {
    private static final float EPS = 1e-4f;

    @Test
    public void exponentialEasingStartsAndEndsOnTheTargets() {
        for (float t : new float[] {0f, 1f}) {
            assertEquals(t, ViewfinderMotion.easeIn(t), EPS);
            assertEquals(t, ViewfinderMotion.easeOut(t), EPS);
            assertEquals(t, ViewfinderMotion.easeInOut(t), EPS);
        }
        assertEquals(0.5f, ViewfinderMotion.easeInOut(0.5f), EPS);
        assertEquals((float) (Math.expm1(1) / Math.expm1(2)), ViewfinderMotion.easeIn(0.5f), EPS);
        assertTrue(ViewfinderMotion.easeOut(0.5f) > 0.5f);
    }

    @Test
    public void pulseFollowsTheStoryboardKeyTimes() {
        assertEquals(1f, ViewfinderMotion.pulseScale(0), EPS);
        assertEquals(1.2f, ViewfinderMotion.pulseScale(170), EPS);
        assertEquals(0.9f, ViewfinderMotion.pulseScale(340), EPS);
        assertEquals(1f, ViewfinderMotion.pulseScale(510), EPS);
        assertEquals(1f, ViewfinderMotion.pulseScale(2000), EPS);
    }

    @Test
    public void sidewaysTextKeepsItsFirstLineNearTheEdge() {
        assertTrue(ViewfinderMotion.sideways(-90));
        assertTrue(ViewfinderMotion.sideways(90));
        assertFalse(ViewfinderMotion.sideways(0));
        assertFalse(ViewfinderMotion.sideways(180));
        assertEquals(29f, ViewfinderMotion.sidewaysCentre(-90, 45, 45, 0), EPS);
        assertEquals(20f, ViewfinderMotion.sidewaysCentre(90, 45, 45, 0), EPS);
        assertEquals(29f + 45f, ViewfinderMotion.sidewaysCentre(-90, 135, 45, 0), EPS);
        assertEquals(20f + 49.6f, ViewfinderMotion.sidewaysCentre(90, 45, 45, 49.6f), EPS);
    }

    @Test
    public void controlsStayPutWhenTheNavigationBarHides() {
        // 1440x2560 display, 56 px gesture bar.
        assertEquals("bar shown, window ends above it", 0, ViewfinderMotion.bottomPadding(2504, 2560, 56));
        assertEquals("bar hidden, window grew", 56, ViewfinderMotion.bottomPadding(2560, 2560, 56));
        assertEquals("window smaller than the screen", 0, ViewfinderMotion.bottomPadding(1280, 2560, 56));
        assertEquals("no navigation bar", 0, ViewfinderMotion.bottomPadding(2560, 2560, 0));
        assertEquals("never more than the bar", 56, ViewfinderMotion.bottomPadding(2600, 2560, 56));
    }

    @Test
    public void newPreviewSlidesInOnlyWhenReadyOrAfterTheTimeout() {
        assertEquals(1, ViewfinderMotion.slideDirection(true));
        assertEquals(-1, ViewfinderMotion.slideDirection(false));
        assertFalse(ViewfinderMotion.slideIn(true, ViewfinderMotion.SLIDE_MS - 1));
        assertTrue(ViewfinderMotion.slideIn(true, ViewfinderMotion.SLIDE_MS));
        assertFalse(ViewfinderMotion.slideIn(false, 2999));
        assertTrue(ViewfinderMotion.slideIn(false, 3000));
    }

    @Test
    public void pressTiltPointsAtTheFinger() {
        assertEquals(0f, ViewfinderMotion.pressTilt(50, 100), EPS);
        assertEquals(-ViewfinderMotion.PRESS_TILT_DEGREES, ViewfinderMotion.pressTilt(0, 100), EPS);
        assertEquals(ViewfinderMotion.PRESS_TILT_DEGREES, ViewfinderMotion.pressTilt(500, 100), EPS);
        assertEquals(0f, ViewfinderMotion.pressTilt(10, 0), EPS);
    }
}
