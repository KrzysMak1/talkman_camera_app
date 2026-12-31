// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.app.Activity;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Short message inside the screen in the Windows notification style (instead of an Android toast). */
public final class WinNotice {
    private static final String TAG = "lumia_win_notice";
    private static final long SHOW_MS = 3500;

    private WinNotice() {}

    public static void show(Activity activity, CharSequence message) {
        ViewGroup root = activity.findViewById(android.R.id.content);
        if (root == null) return;
        View old = root.findViewWithTag(TAG);
        if (old != null) root.removeView(old);
        TextView notice = new TextView(activity);
        notice.setTag(TAG);
        notice.setText(message);
        notice.setTypeface(WinFonts.REGULAR.get(activity));
        notice.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(activity, 15));
        notice.setTextColor(0xFFFFFFFF);
        notice.setBackgroundColor(0xFF1F1F1F);
        int side = Math.round(Epx.px(activity, 12));
        notice.setPadding(side, side + side / 2, side, side + side / 2);
        notice.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        notice.setOnClickListener(v -> root.removeView(notice));
        root.addView(notice, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        notice.postDelayed(() -> {
            if (notice.getParent() == root) root.removeView(notice);
        }, SHOW_MS);
    }
}
