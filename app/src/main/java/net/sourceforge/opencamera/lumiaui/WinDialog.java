// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.app.Activity;
import android.app.Dialog;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Windows 10 Mobile ContentDialog: a dark panel across the top of a dimmed screen with flat buttons. */
public final class WinDialog {
    private WinDialog() {}

    /** @param cancel null for a dialog with one button. Back and the second button only dismiss. */
    public static Dialog show(Activity activity, CharSequence title, CharSequence message,
                              CharSequence accept, Runnable accepted, CharSequence cancel) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && dialog.getWindow() != null
                && activity.getIntent().getBooleanExtra("lumia_secure", false)) {
            dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        }
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xFF2B2B2B);
        int side = px(activity, 24);
        panel.setPadding(side, px(activity, 18), side, side);
        panel.setClickable(true);

        TextView heading = text(activity, title, WinFonts.SEMILIGHT, 20);
        panel.addView(heading);
        ScrollView scroll = new ScrollView(activity);
        TextView body = text(activity, message, WinFonts.REGULAR, 15);
        body.setTextIsSelectable(true);
        scroll.addView(body);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, -2, 1f);
        bodyParams.topMargin = px(activity, 12);
        panel.addView(scroll, bodyParams);

        LinearLayout buttons = new LinearLayout(activity);
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, px(activity, 32));
        row.topMargin = px(activity, 24);
        panel.addView(buttons, row);
        buttons.addView(button(activity, accept, v -> {
            dialog.dismiss();
            if (accepted != null) accepted.run();
        }), new LinearLayout.LayoutParams(0, -1, 1f));
        LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -1, 1f);
        second.leftMargin = px(activity, 4);
        View other = button(activity, cancel == null ? "" : cancel, v -> dialog.dismiss());
        if (cancel == null) other.setVisibility(View.INVISIBLE);
        buttons.addView(other, second);

        FrameLayout scrim = new FrameLayout(activity);
        scrim.setBackgroundColor(0x99000000);
        scrim.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        dialog.setContentView(scrim, new ViewGroup.LayoutParams(-1, -1));
        dialog.show();
        return dialog;
    }

    private static TextView button(Activity activity, CharSequence label, View.OnClickListener action) {
        TextView button = text(activity, label, WinFonts.REGULAR, 15);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundColor(0x33FFFFFF);
        button.setFocusable(true);
        button.setOnClickListener(action);
        return button;
    }

    private static TextView text(Activity activity, CharSequence content, WinFonts face, float size) {
        TextView view = new TextView(activity);
        view.setText(content);
        view.setTypeface(face.get(activity));
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(activity, size));
        view.setTextColor(0xFFFFFFFF);
        return view;
    }

    private static int px(Activity activity, float epx) {
        return Math.round(Epx.px(activity, epx));
    }
}
