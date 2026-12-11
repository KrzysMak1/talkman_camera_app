// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Point;
import android.view.WindowManager;

public final class Epx {
    private static final float REFERENCE_WIDTH = 360f;

    private Epx() {}

    public static float px(Context context, float epx) {
        WindowManager windowManager = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        Point displaySize = new Point();
        windowManager.getDefaultDisplay().getRealSize(displaySize);
        // Keep the unit fixed to the physical portrait width as the device rotates.
        return px(Math.min(displaySize.x, displaySize.y), epx);
    }

    public static float px(int displayWidthPx, float epx) {
        return epx * displayWidthPx / REFERENCE_WIDTH;
    }
}
