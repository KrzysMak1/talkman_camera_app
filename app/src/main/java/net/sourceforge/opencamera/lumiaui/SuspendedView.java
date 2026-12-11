// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.FrameLayout;
import android.widget.TextView;

import net.sourceforge.opencamera.R;

/** Add above the preview and show while the host cannot display the camera. */
public final class SuspendedView extends FrameLayout {
    private static final float TEXT_SIZE = 15; // Default Windows TextBlock size for SuspendedPage.xaml.
    private final TextView message;

    public SuspendedView(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK); // SuspendedPage.xaml root Background.
        setClickable(true);
        message = new TextView(context);
        message.setTypeface(WinFonts.REGULAR.get(context));
        message.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(context, TEXT_SIZE));
        message.setTextColor(WinPalette.GLYPH); // SuspendedPage.xaml TextBlock.Foreground.
        message.setGravity(Gravity.CENTER);
        message.setIncludeFontPadding(false);
        message.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        message.setText(R.string.win_WindowsCameraCameraUnavailableTitleText);
        addView(message, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        setVisibility(GONE);
    }

    /** Sets the host's reason, corresponding to the XAML ErrorMessage binding. */
    public void setMessage(CharSequence text) {
        message.setText(text);
    }

    public void show() {
        setVisibility(VISIBLE);
    }

    public void hide() {
        setVisibility(GONE);
    }
}
