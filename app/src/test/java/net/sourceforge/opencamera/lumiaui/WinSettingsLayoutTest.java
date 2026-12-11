// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.*;

public class WinSettingsLayoutTest {
    @Test
    public void anchorsUseBaselineRatherThanTextViewBottom() {
        assertEquals(34, WinSettingsLayout.gapFromViewBottom(50, 16));
        assertEquals(50, WinSettingsLayout.gapFromViewBottom(50, 0));
    }

    @Test
    public void shortListCentersSelectedRowOverReferenceCombo() {
        WinSettingsLayout.Popup popup = new WinSettingsLayout.Popup(3, 2, 176, 32, 32, 2368);
        assertFalse(popup.loops);
        assertEquals(592, popup.height);
        assertEquals(472, popup.selectedCenter);
        assertEquals(0, popup.scroll);
        assertEquals(388, popup.top(860 - popup.selectedCenter, 2368));
        assertEquals(0, popup.top(-50, 2368));
        assertEquals(1776, popup.top(2000, 2368));
    }

    @Test
    public void longListCentersSelectionInClippedViewport() {
        WinSettingsLayout.Popup popup = new WinSettingsLayout.Popup(15, 6, 176, 92, 60, 1736);
        assertTrue(popup.loops);
        assertEquals(1736, popup.height);
        assertEquals(884, popup.selectedCenter - popup.scroll);
    }

    @Test
    public void selectionColorDoesNotHighlightSeamOrUnknownValue() {
        assertEquals(0xFF2B2B2B, WinSettingsLayout.POPUP_COLOR);
        assertEquals(0xFF364EAA, WinSettingsLayout.rowColor(2, 2));
        assertEquals(0, WinSettingsLayout.rowColor(1, 2));
        assertEquals(0, WinSettingsLayout.rowColor(-1, -1));
        WinSettingsLayout.Popup unknown = new WinSettingsLayout.Popup(3, 99, 176, 32, 32, 2368);
        assertEquals(120, unknown.selectedCenter);
    }
}
