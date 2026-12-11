// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class ProItemViewTest {
    @Test
    public void automaticValueIsHalfWhiteInActiveOrClosedDial() {
        assertEquals(0x80FFFFFF, ProItemView.valueColor(true, true, false));
    }

    @Test
    public void otherOpenDialDimsBothAutomaticAndManualValues() {
        assertEquals(0x40FFFFFF, ProItemView.valueColor(true, true, true));
        assertEquals(0x80FFFFFF, ProItemView.valueColor(true, false, true));
        assertEquals(0xFFFFFFFF, ProItemView.valueColor(true, false, false));
    }

    @Test
    public void disabledValueStaysQuarterWhite() {
        assertEquals(0x40FFFFFF, ProItemView.valueColor(false, false, false));
    }
}
