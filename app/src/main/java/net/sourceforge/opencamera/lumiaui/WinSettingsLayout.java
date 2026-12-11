// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Settings geometry shared by the renderer and the host-side tests. All popup dimensions are in pixels. */
final class WinSettingsLayout {
    static final int POPUP_COLOR = 0xFF2B2B2B;
    static final int SELECTED_COLOR = 0xFF364EAA;

    private WinSettingsLayout() {}

    static int gapFromViewBottom(int anchorGap, int previousDescent) {
        return anchorGap - previousDescent;
    }

    static int rowColor(int index, int selected) {
        return index >= 0 && index == selected ? SELECTED_COLOR : 0;
    }

    static final class Popup {
        final int height;
        final int selectedCenter;
        final int scroll;
        final boolean loops;

        Popup(int count, int selected, int rowHeight, int topPadding, int bottomPadding, int limit) {
            int contentHeight = topPadding + count * rowHeight + bottomPadding;
            height = Math.min(contentHeight, limit);
            loops = height < contentHeight;
            int selectedRow = selected >= 0 && selected < count ? selected : 0;
            selectedCenter = topPadding + selectedRow * rowHeight + rowHeight / 2;
            int viewportCenter = (height + topPadding - bottomPadding) / 2;
            scroll = Math.max(0, Math.min(selectedCenter - viewportCenter, contentHeight - height));
        }

        int top(int desiredTop, int windowHeight) {
            return Math.max(0, Math.min(desiredTop, windowHeight - height));
        }
    }
}
