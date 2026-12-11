// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** A repeating sequence of item rows followed by one empty row of the same height. */
final class WinSettingsLoop {
    private WinSettingsLoop() {}

    static int itemIndex(int slot, int itemCount) {
        int index = Math.floorMod(slot, itemCount + 1);
        return index == itemCount ? -1 : index;
    }

    static int slotAtOffset(int offset, int rowHeight) {
        return Math.floorDiv(offset, rowHeight);
    }

    static int rowTopAtOffset(int offset, int rowHeight) {
        return -Math.floorMod(offset, rowHeight);
    }
}
