// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.View;
import android.widget.Button;

/** One Pro control in the expanded dashboard rail (icon + current value), measured on wp_ss_20261120_0016
 *  (1440x2560, 1 epx = 4 px): 48 epx pitch (WB 233, focus 282, ISO 330, shutter 378, EV 426 epx from the top),
 *  icon centre 11 epx below the slot top, value centre 25.5 epx below the icon centre; value "auto" 22 epx wide
 *  = Segoe UI Regular 11 epx; "auto" (dimmed) ~50% white, set values white (blok5 @59.00 "400"). */
final class ProItemView extends View {
    static final float SLOT = 48;
    private static final float PRESSED_FACE_EPX = 36;
    private static final float ICON_Y = 11;
    private static final float VALUE_Y = 11 + 25.5f;
    // Full-res wp_ss_20261124: icon ink WB 13.5x7.0, ISO 14.5x7.0, shutter/EV 14x14 epx = CamMDL2 16 em (0021);
    // value "400" ink 19.0x8.75 epx = Segoe UI 12 (0026); focus value glyph EA7C 8x8 epx = 16 em (0023).
    private static final float ICON_SIZE = 16;
    private static final float VALUE_SIZE = 12;
    private static final int DIMMED = 0x80FFFFFF; // wp_ss_20261124_0043
    private static final int DISABLED_VALUE = 0x40FFFFFF; // wp_ss_20261124_0057 and wp_ss_20261124_0058

    final ProDialSpec spec;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect bounds = new Rect();
    private ProDialSpec.Value value;
    private boolean countdown;
    private boolean otherDialOpen;

    ProItemView(Context context, ProDialSpec spec) {
        super(context);
        this.spec = spec;
        this.value = spec.values.get(spec.defaultIndex);
        setContentDescription(context.getString(spec.titleResId));
        setFocusable(true);
    }

    void setValueIndex(int index) {
        ProDialSpec.Value v = spec.values.get(Math.max(0, Math.min(spec.values.size() - 1, index)));
        if (v != value) {
            value = v;
            invalidate();
        }
    }

    void setCountdown(boolean countdown) {
        if (this.countdown != countdown) {
            this.countdown = countdown;
            invalidate();
        }
    }

    void setOtherDialOpen(boolean open) {
        if (otherDialOpen != open) {
            otherDialOpen = open;
            invalidate();
        }
    }

    static int valueColor(boolean enabled, boolean automatic, boolean otherDialOpen) {
        if (!enabled || (automatic && otherDialOpen)) {
            return DISABLED_VALUE;
        }
        return automatic || otherDialOpen ? DIMMED : WinPalette.GLYPH;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float cx = getWidth() / 2f;
        float scale = getHeight() / Epx.px(getContext(), SLOT);
        boolean enabled = isEnabled();
        // DashboardProButton.xaml declares no pressed state; same BaseLow face as the other buttons.
        if (enabled && isPressed()) {
            paint.setColor(WinPalette.PRESSED_FACE);
            canvas.drawCircle(cx, getHeight() / 2f, Epx.px(getContext(), PRESSED_FACE_EPX / 2f), paint);
        }
        // icon (CamMDL2 thumb glyph of the dial)
        paint.setTypeface(WinFonts.CAM.get(getContext()));
        paint.setTextSize(Epx.px(getContext(), ICON_SIZE));
        paint.setColor(enabled || countdown ? WinPalette.GLYPH : WinPalette.DISABLED_GLYPH);
        drawCentred(canvas, WinFonts.CAM, spec.thumbGlyph, cx, Epx.px(getContext(), ICON_Y) * scale);
        // value
        boolean glyph = value.cameraGlyph;
        WinFonts valueFont = glyph ? WinFonts.CAM : WinFonts.REGULAR;
        paint.setTypeface(valueFont.get(getContext()));
        paint.setTextSize(Epx.px(getContext(), glyph ? ICON_SIZE : VALUE_SIZE));
        paint.setColor(valueColor(enabled, value.dimmed, otherDialOpen));
        drawCentred(canvas, valueFont, value.label, cx, Epx.px(getContext(), VALUE_Y) * scale);
    }

    private void drawCentred(Canvas canvas, WinFonts font, String text, float cx, float cy) {
        text = WinFonts.glyph(font, text);
        paint.getTextBounds(text, 0, text.length(), bounds);
        canvas.drawText(text, cx - bounds.exactCenterX(), cy - bounds.exactCenterY(), paint);
    }
}
