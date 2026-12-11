// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class EpxTest {
    @Test
    public void referenceWidthFillsTheDisplay() {
        assertEquals(1440f, Epx.px(1440, 360), 0f);
        assertEquals(1080f, Epx.px(1080, 360), 0f);
    }

    @Test
    public void shutterMatchesTheLumiaMeasurements() {
        assertEquals(288f, Epx.px(1440, 72), 0f);
        assertEquals(8f, Epx.px(1440, 2), 0f);
    }

    @Test
    public void conversionPreservesFractionalPixels() {
        assertEquals(3f, Epx.px(1080, 1), 0f);
        assertEquals(1.5f, Epx.px(1080, 0.5f), 0f);
    }
}
