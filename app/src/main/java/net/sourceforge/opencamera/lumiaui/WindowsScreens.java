// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.util.Log;
import net.sourceforge.opencamera.LumiaWindowsArc;

final class WindowsScreens {
    static final String PROPERTY = "persist.debug.lumia.ui3";
    private static final String TAG = "LumiaUi3";

    private WindowsScreens() {}

    static boolean enabled() {
        return LumiaWindowsArc.flag(PROPERTY);
    }

    static void log(String event) {
        Log.i(TAG, event);
    }
}
