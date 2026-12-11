// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

import net.sourceforge.opencamera.R;

final class DashboardView extends LinearLayout {
    private static final int SLIDE_MS = 300; // Dashboard.DAStoryBoardIndicatorButtonsIn/Out
    private static final float HIDDEN_OFFSET = -44; // Dashboard.ButtonsTransformPos.Y
    private static final float SHOWN_OFFSET = 2; // Dashboard.DAStoryBoardIndicatorButtonsIn.To
    private static final int EXPONENT = 2; // Default ExponentialEase exponent
    private static final int ORIENTATION_MS = 500; // DashboardButton.DAOrientation
    private static final float ITEM_SIZE = 48; // DashboardProButton.LayoutRoot minimum size
    // Full-res wp_ss_20261124 (ui-fullres-20261124): rail buttons (flash, HDR, timer, chevron) on a 44 epx pitch,
    // Pro items on 48; 15 epx between the pill edge and the first/last slot; pill 44 epx wide collapsed (0002,
    // 1256-1432 px) and 48 epx in Pro (0021, 1240-1432 px), right edge always 2 epx from the screen edge, round
    // ends (radius = half the width). Glyph centres shift from 336 to 334 epx (wp_ss_20261124_0044 / wp_ss_20261124_0043).
    private static final float BUTTON_SIZE = 44;
    private static final float PAD = 15;
    private static final float COLLAPSED_INSET = ITEM_SIZE - BUTTON_SIZE;

    final DashboardButtonView flash;
    final DashboardButtonView rich;
    final DashboardButtonView timer;
    final DashboardButtonView slowMotion;
    private final DashboardButtonView chevron;
    /** Pro controls (WB, focus, ISO, shutter, EV): shown when the dashboard is expanded, as in Windows where
     *  expanding the dashboard enters Pro (wp_ss_20261120_0016; HDR/Rich is not in the Pro rail). */
    final ProItemView[] proItems;

    interface Listener {
        void onProChanged(boolean pro);
    }

    private Listener listener;
    private final int itemSize;
    private final int buttonSize;
    private final RailBackground background;
    private final float slideDistance;
    private boolean expanded;
    private boolean video;
    private ValueAnimator animator;
    private float fraction;

    DashboardView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        itemSize = Math.round(Epx.px(context, ITEM_SIZE));
        buttonSize = Math.round(Epx.px(context, BUTTON_SIZE));
        slideDistance = Epx.px(context, SHOWN_OFFSET - HIDDEN_OFFSET);
        int pad = Math.round(Epx.px(context, PAD));
        setPadding(0, pad, 0, pad);
        setMinimumWidth(itemSize);

        background = new RailBackground();
        setBackground(background);

        flash = addButton(WinGlyphs.FLASH_OFF, R.string.win_NLNokiaCameraDashboardCustomSlotsFlashText);
        rich = addButton(WinGlyphs.HDR_OFF, R.string.win_WindowsCameraRichHDRTitle);
        timer = addButton(WinGlyphs.TIMER_OFF, R.string.win_NLNokiaCameraMenuTimerText);
        slowMotion = addButton(WinGlyphs.SLOW_MOTION_OFF, R.string.win_NLNokiaCameraDashboardCustomSlotsSlowMotionText);
        slowMotion.setEnabled(false);
        ProDialSpec[] specs = ProDialSpec.values();
        proItems = new ProItemView[specs.length];
        for (int i = 0; i < specs.length; i++) {
            proItems[i] = new ProItemView(context, specs[i]);
            addView(proItems[i], new LayoutParams(itemSize, itemSize));
        }
        chevron = addButton(WinGlyphs.CHEVRON_DOWN, R.string.lumia_ui_show_controls);
        chevron.setOnClickListener(v -> setExpanded(!expanded));
        applyExpansion(0f);
    }

    private DashboardButtonView addButton(WinGlyphs icon, int label) {
        DashboardButtonView button = new DashboardButtonView(getContext(), icon, label, icon == WinGlyphs.CHEVRON_DOWN ? 9 : 20);
        addView(button, new LayoutParams(buttonSize, buttonSize));
        return button;
    }

    void setActiveDial(ProItemView active) {
        for (ProItemView item : proItems) {
            item.setSelected(item == active);
            item.setOtherDialOpen(active != null && item != active);
        }
    }

    void setListener(Listener listener) {
        this.listener = listener;
    }

    boolean isExpanded() {
        return expanded;
    }

    void collapse() {
        if (animator != null) {
            animator.cancel();
        }
        expanded = false;
        chevron.setContentDescription(getContext().getString(R.string.lumia_ui_show_controls));
        applyExpansion(0f);
    }

    private void setExpanded(boolean expanded) {
        this.expanded = expanded;
        chevron.setContentDescription(getContext().getString(expanded
                ? R.string.lumia_ui_hide_controls : R.string.lumia_ui_show_controls));
        if (animator != null) {
            animator.cancel();
        }
        animator = ValueAnimator.ofFloat(fraction, expanded ? 1f : 0f);
        animator.setDuration(SLIDE_MS);
        // ExponentialEase with EasingMode=EaseOut, applied to the portrait rail.
        animator.setInterpolator(t -> 1f - exponentialIn(1f - t));
        animator.addUpdateListener(animation -> applyExpansion((float) animation.getAnimatedValue()));
        animator.start();
        if (listener != null) {
            listener.onProChanged(expanded);
        }
    }

    void animateIconRotation(int startRotation) {
        // The chevron stays aligned with the rail (wp_ss_20261124_0048 and wp_ss_20261124_0049).
        for (DashboardButtonView button : new DashboardButtonView[] {flash, rich, timer, slowMotion}) {
            button.animate().cancel();
            button.setRotation(startRotation);
            button.animate().rotation(0).setDuration(ORIENTATION_MS)
                    .setInterpolator(t -> t < 0.5f ? exponentialIn(t * 2) / 2
                            : (2 - exponentialIn((1 - t) * 2)) / 2)
                    .start();
        }
    }

    private static float exponentialIn(float t) {
        return (float) (Math.expm1(EXPONENT * t) / Math.expm1(EXPONENT));
    }

    void setVideo(boolean video) {
        if (this.video != video) {
            this.video = video;
            applyExpansion(fraction);
        }
    }

    private void applyExpansion(float value) {
        fraction = value;
        // wp_ss_20261124_0050 and wp_ss_20261124_0058: video light, slow motion, optional Pro items, chevron.
        timer.setVisibility(video ? GONE : VISIBLE);
        slowMotion.setVisibility(video ? VISIBLE : GONE);
        for (ProItemView item : proItems) {
            boolean visible = !video || (item.spec != ProDialSpec.ISO && item.spec != ProDialSpec.SHUTTER_SPEED);
            reveal(item, visible ? value : 0f, itemSize);
        }
        reveal(rich, video ? 0f : 1f - value, buttonSize);

        float inset = Epx.px(getContext(), COLLAPSED_INSET) * (1f - value);
        background.setLeftInset(inset);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).setTranslationX(inset / 2f);
        }
        chevron.setGlyph(value >= 0.5f ? WinGlyphs.CHEVRON_UP : WinGlyphs.CHEVRON_DOWN);
    }

    /** Grow/shrink one rail item with the expansion fraction. */
    private void reveal(View view, float value, int size) {
        view.setAlpha(value);
        view.setVisibility(value == 0f ? GONE : VISIBLE);
        view.setClickable(value == 1f);
        LayoutParams params = (LayoutParams) view.getLayoutParams();
        int height = Math.round(size * value);
        if (params.height != height) {
            params.height = height;
            view.setLayoutParams(params);
        }
    }

    /** Pill with round ends; its left edge moves in by 4 epx when the rail is collapsed (44 instead of 48 epx). */
    private static final class RailBackground extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private float leftInset;

        RailBackground() {
            paint.setColor(WinPalette.RAIL);
        }

        void setLeftInset(float inset) {
            if (inset != leftInset) {
                leftInset = inset;
                invalidateSelf();
            }
        }

        @Override
        public void draw(Canvas canvas) {
            rect.set(getBounds());
            rect.left += leftInset;
            float radius = rect.width() / 2f;
            canvas.drawRoundRect(rect, radius, radius, paint);
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        collapse();
        super.onDetachedFromWindow();
    }
}
