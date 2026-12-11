// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

public class LumiaTouchAreaTest {
    @Test
    public void windowsSizeAroundTouch() {
        // Windows AF.Results.AFWindow after a touch: 0.2 x 0.35 of the frame -> half sizes 200 / 350 in -1000..1000
        assertArrayEquals(new int[]{-100, -450, 300, 250}, LumiaTouchArea.rect(100, -100));
    }

    @Test
    public void keptInsideTheFrame() {
        assertArrayEquals(new int[]{-1000, -1000, -600, -300}, LumiaTouchArea.rect(-990, -990));
        assertArrayEquals(new int[]{600, 300, 1000, 1000}, LumiaTouchArea.rect(990, 990));
    }
}
