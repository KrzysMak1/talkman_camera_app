// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class WinSettingsLoopTest {
    @Test
    public void wrapsAcrossCyclesInBothDirections() {
        assertEquals(11, WinSettingsLoop.itemIndex(-2, 12));
        assertEquals(0, WinSettingsLoop.itemIndex(13, 12));
        assertEquals(11, WinSettingsLoop.itemIndex(24, 12));
        assertEquals(0, WinSettingsLoop.itemIndex(-26, 12));
    }

    @Test
    public void gapIsExactlyOneSlotAndCannotBeSelected() {
        assertEquals(-1, WinSettingsLoop.itemIndex(12, 12));
        assertEquals(-1, WinSettingsLoop.itemIndex(-1, 12));
        assertEquals(11, itemAt(527));
        assertEquals(-1, itemAt(528));
        assertEquals(-1, itemAt(571));
        assertEquals(0, itemAt(572));
        assertEquals(-1, itemAt(-44));
        assertEquals(-1, itemAt(-1));
    }

    @Test
    public void offsetPreservesThePartialRowAndMapsTaps() {
        // Opening with 23 epx above the first row leaves part of the gap visible.
        assertEquals(-1, WinSettingsLoop.slotAtOffset(-23, 44));
        assertEquals(-21, WinSettingsLoop.rowTopAtOffset(-23, 44));
        assertEquals(-1, itemAt(-23 + 22));
        assertEquals(0, itemAt(-23 + 23));

        // After scrolling, the first visible row is partially clipped.
        assertEquals(6, WinSettingsLoop.slotAtOffset(270, 44));
        assertEquals(-6, WinSettingsLoop.rowTopAtOffset(270, 44));
        assertEquals(6, itemAt(270 + 37));
        assertEquals(7, itemAt(270 + 38));
    }

    private static int itemAt(int offset) {
        return WinSettingsLoop.itemIndex(WinSettingsLoop.slotAtOffset(offset, 44), 12);
    }
}
