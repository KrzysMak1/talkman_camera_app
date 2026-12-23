// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

/** From Android 15 an app targeting SDK 35+ always draws under the system bars. Keeps the Lumia
 *  screens where they are on Android 12L; does nothing before Android 15. */
public final class LumiaSystemBars {
    private LumiaSystemBars() {}

    /** Adds the system bar and cutout insets to the view's own padding. */
    public static void pad(View view) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return;
        final int left = view.getPaddingLeft(), top = view.getPaddingTop();
        final int right = view.getPaddingRight(), bottom = view.getPaddingBottom();
        view.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(left + bars.left, top + bars.top, right + bars.right, bottom + bars.bottom);
            return insets;
        });
        view.requestApplyInsets();
    }
}
