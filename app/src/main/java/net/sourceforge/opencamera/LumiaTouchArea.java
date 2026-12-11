// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** R03/R04: touch focus/metering area of the Windows Lumia Camera. Windows makernotes (AF.Results.AFWindow, 20-21.11.2026)
 *  after a touch: WindowWidthTarget 0.2, WindowHeightTarget 0.35 of the sensor frame (about 1060 px square on the
 *  5344x3008 still), 14x14 block grid; without a touch the window is centred, 0.55 x 0.55. Open Camera used
 *  100 x 100 of -1000..1000. Returns {left, top, right, bottom} in camera area coordinates, kept inside the frame. */
public final class LumiaTouchArea {
    static final int HALF_W = 200, HALF_H = 350;

    private LumiaTouchArea() {
    }

    public static int[] rect(int x, int y) {
        int l = Math.max(-1000, Math.min(1000 - 2 * HALF_W, x - HALF_W));
        int t = Math.max(-1000, Math.min(1000 - 2 * HALF_H, y - HALF_H));
        return new int[]{l, t, l + 2 * HALF_W, t + 2 * HALF_H};
    }
}
