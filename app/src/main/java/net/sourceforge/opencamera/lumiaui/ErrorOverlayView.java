// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import net.sourceforge.opencamera.R;

import java.util.IdentityHashMap;
import java.util.Map;

/** Modal view for camera errors. Add to the host above the camera preview. */
public final class ErrorOverlayView extends FrameLayout {
    private static final int SCRIM = 0xCC000000; // ErrorOverlay.xaml root Background.
    private static final int BODY_COLOR = 0xFFD3D3D3; // AccessibleBodyTextBlock.xaml Foreground.
    private static final float TOP = 80; // ErrorOverlay.xaml grid Margin.Top.
    private static final float INSET = 50; // ErrorOverlay.xaml TitleCtrl and MsgCtrl horizontal padding.
    private static final float TITLE_MARGIN = 12; // ErrorOverlay.xaml TitleCtrl vertical margin.
    private static final float BODY_TOP = 20; // ErrorOverlay.xaml MsgCtrl Padding.Top.
    private static final float BUTTON_WIDTH = 160; // ErrorOverlay.xaml ButtonCtrl MinWidth.
    private static final float BUTTON_HEIGHT = 36; // ErrorOverlay.xaml ButtonCtrl MinHeight.
    private static final float BUTTON_MARGIN = 24; // ErrorOverlay.xaml ButtonCtrl vertical margin.
    private static final float TITLE_SIZE = 24; // Dark-theme fallback for TitleTextBlockStyle.
    private static final float BODY_SIZE = 15; // Dark-theme fallback for BodyTextBlockStyle.

    private final TextView title;
    private final TextView message;
    private final Button dismiss;
    private final ScrollView scroll;
    private Runnable onDismiss;
    private final Map<View, Integer> siblingAccessibility = new IdentityHashMap<>();

    public ErrorOverlayView(Context context) {
        super(context);
        setBackgroundColor(SCRIM);
        setClickable(true);
        setVisibility(GONE);

        scroll = new ScrollView(context);
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER));
        LinearLayout panel = new LinearLayout(context);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(0, px(TOP), 0, 0);
        scroll.addView(panel);
        title = new TextView(context);
        style(title, TITLE_SIZE, WinFonts.SEMILIGHT, WinPalette.GLYPH);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            title.setAccessibilityHeading(true);
        }
        title.setPadding(px(INSET), 0, px(INSET), 0);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        titleParams.setMargins(0, px(TITLE_MARGIN), 0, px(TITLE_MARGIN));
        panel.addView(title, titleParams);

        message = new TextView(context);
        style(message, BODY_SIZE, WinFonts.REGULAR, BODY_COLOR);
        message.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_ASSERTIVE);
        message.setPadding(px(INSET), px(BODY_TOP), px(INSET), 0);
        panel.addView(message, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);

        dismiss = new Button(context) {
            @Override
            public View focusSearch(int direction) {
                // The only interactive control in this pane keeps keyboard focus until dismissal.
                return this;
            }
        };
        style(dismiss, BODY_SIZE, WinFonts.REGULAR, WinPalette.GLYPH);
        dismiss.setAllCaps(false);
        dismiss.setMinimumWidth(px(BUTTON_WIDTH));
        dismiss.setMinimumHeight(px(BUTTON_HEIGHT));
        dismiss.setPadding(0, 0, 0, 0);
        // ErrorOverlay.xaml uses the default Windows Button: flat, no ripple.
        StateListDrawable face = new StateListDrawable();
        face.addState(new int[] {android.R.attr.state_pressed}, new ColorDrawable(WinPalette.BUTTON_PRESSED_FACE));
        face.addState(new int[0], new ColorDrawable(WinPalette.BUTTON_FACE));
        dismiss.setBackground(face);
        dismiss.setStateListAnimator(null);
        dismiss.setText(R.string.win_NLNokiaCameraOkButtonText);
        dismiss.setOnClickListener(v -> dismiss());
        LinearLayout.LayoutParams buttonParams = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        buttonParams.gravity = Gravity.CENTER_HORIZONTAL;
        buttonParams.setMargins(0, px(BUTTON_MARGIN), 0, px(BUTTON_MARGIN));
        panel.addView(dismiss, buttonParams);
    }

    public void show(CharSequence title, CharSequence text) {
        this.title.setText(title);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            setAccessibilityPaneTitle(title);
        }
        setVisibility(VISIBLE);
        concealSiblings();
        message.setText(text);
        dismiss.requestFocus();
    }

    void setOnDismiss(Runnable action) {
        onDismiss = action;
    }

    void setContentRotation(float angle) {
        if (scroll.getRotation() == angle) return;
        scroll.setRotation(angle);
        updateContentSize(getWidth(), getHeight());
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateContentSize(width, height);
    }

    private void updateContentSize(int width, int height) {
        boolean sideways = Math.abs(scroll.getRotation() % 180) == 90;
        LayoutParams params = (LayoutParams) scroll.getLayoutParams();
        int targetWidth = sideways ? height : LayoutParams.MATCH_PARENT;
        int targetHeight = sideways ? width : LayoutParams.MATCH_PARENT;
        if (params.width != targetWidth || params.height != targetHeight) {
            params.width = targetWidth;
            params.height = targetHeight;
            scroll.setLayoutParams(params);
        }
    }

    void dismiss() {
        hide();
        if (onDismiss != null) onDismiss.run();
    }

    public void hide() {
        setVisibility(GONE);
        restoreSiblings();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (getVisibility() == VISIBLE) {
            concealSiblings();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        restoreSiblings();
        super.onDetachedFromWindow();
    }

    private void concealSiblings() {
        if (getParent() instanceof ViewGroup) {
            ViewGroup parent = (ViewGroup) getParent();
            for (int i = 0; i < parent.getChildCount(); i++) {
                View sibling = parent.getChildAt(i);
                if (sibling != this && !siblingAccessibility.containsKey(sibling)) {
                    siblingAccessibility.put(sibling, sibling.getImportantForAccessibility());
                    sibling.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                }
            }
        }
    }

    private void restoreSiblings() {
        for (Map.Entry<View, Integer> entry : siblingAccessibility.entrySet()) {
            View sibling = entry.getKey();
            if (sibling.getImportantForAccessibility() == IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS) {
                sibling.setImportantForAccessibility(entry.getValue());
            }
        }
        siblingAccessibility.clear();
    }

    private void style(TextView text, float epx, WinFonts font, int color) {
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(getContext(), epx));
        text.setTypeface(font.get(getContext()));
        text.setTextColor(color);
        text.setGravity(Gravity.CENTER);
        text.setIncludeFontPadding(false);
    }

    private int px(float epx) {
        return Math.round(Epx.px(getContext(), epx));
    }
}
