// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import net.sourceforge.opencamera.MainActivity.SystemOrientation;

/** LensTitle, TimerControl and GuidanceText, positioned from the recorded text baselines. */
final class ViewfinderInfoView extends FrameLayout {
    private static final int FADE_MS = 200;
    private static final int TITLE_FADE_OUT_START_MS = 850;
    private static final int GUIDANCE_HOLD_MS = 3000;
    private static final float INFO_SIZE = 33.6f; // 42 px em fitted to blok3 at 450x800.
    // Flat glyph bottoms end at y=1951/1952, 104 epx above the nav bar at y=2368.
    // wp_ss_20261124_0014, wp_ss_20261124_0018, wp_ss_20261124_0020, wp_ss_20261124_0058.
    private static final float INFO_BASELINE_BOTTOM = 104.0f;
    static final float TITLE_WRAP_WIDTH = 256f;
    private static final float GUIDANCE_BASELINE_BOTTOM = 174.4f;
    private static final float PAUSED_BASELINE_GAP = 49.6f; // y=548 to y=610.
    private static final int PAUSED_COUNTER_COLOR = 0xA6FFFFFF; // 65% white, blok3 frames 304–325.
    private final TextView title;
    private final TextView counter;
    private final TextView paused;
    private final TextView guidance;
    private final Runnable hideGuidance = this::hideGuidance;
    private AnimatorSet titleAnimation;
    private boolean counterWanted;
    private boolean counterShown;
    private int readingRotation;
    private final int[] screenLocation = new int[2];
    private final android.util.DisplayMetrics display = new android.util.DisplayMetrics();

    ViewfinderInfoView(Context context) {
        super(context);
        title = addText(INFO_SIZE, WinFonts.LIGHT);
        title.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        // LensTitle InfoTextBlock wraps (TextWrapping=Wrap, TextAlignment=Center) in a box narrower than the screen:
        // blok4.mp4 @33.3 s "Automatyczne / dynamiczne / efekty HDR" on three centred lines (ink 202.4 / 168.0 /
        // 155.2 epx). Fits "Szybkość migawki" (251.7) and wraps "dynamiczne efekty" (261.1) -> 256 epx (ui-text-fit-20261124).
        counter = addText(INFO_SIZE, WinFonts.REGULAR);
        paused = addText(INFO_SIZE, WinFonts.REGULAR);
        guidance = addText(15, WinFonts.REGULAR);
        guidance.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        int inset = px(24);
        guidance.setPadding(inset, 0, inset, 0);
        setOrientation(SystemOrientation.PORTRAIT);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        LayoutParams params = (LayoutParams) title.getLayoutParams();
        int width = title.getMaxLines() == 1 ? LayoutParams.MATCH_PARENT : px(TITLE_WRAP_WIDTH);
        if (width != LayoutParams.MATCH_PARENT && MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.UNSPECIFIED) {
            int available = MeasureSpec.getSize(widthMeasureSpec) - getPaddingLeft() - getPaddingRight()
                    - params.leftMargin - params.rightMargin;
            width = Math.min(width, Math.max(0, available));
        }
        if (params.width != width) {
            params.width = width;
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    /** Device turned (0, 90, -90 or 180 degrees): the activity stays portrait, the texts turn in place. */
    void setReadingRotation(int degrees) {
        if (readingRotation == degrees) {
            return;
        }
        readingRotation = degrees;
        placeSideways();
        // blok10.mp4: the old and new positions cross-fade.
        animate().cancel();
        setAlpha(0f);
        animate().alpha(1f).setDuration(FADE_MS).start();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        placeSideways();
    }

    private void placeSideways() {
        placeSideways(title, 0f);
        placeSideways(counter, 0f);
        placeSideways(paused, PAUSED_BASELINE_GAP);
        placeSideways(guidance, GUIDANCE_BASELINE_BOTTOM - INFO_BASELINE_BOTTOM);
    }

    /** blok10.mp4: in landscape the counter sits at the left edge, centred on the display, rotated like the
     *  icons. Titles share its slot; the paused label and guidance sit further towards the middle. */
    private void placeSideways(TextView view, float inward) {
        view.setRotation(readingRotation);
        if (!ViewfinderMotion.sideways(readingRotation) || view.getWidth() == 0) {
            view.setTranslationX(0f);
            view.setTranslationY(0f);
            return;
        }
        float epx = Epx.px(getContext(), 1f);
        float x = epx * ViewfinderMotion.sidewaysCentre(readingRotation, view.getHeight() / epx,
                view.getLineHeight() / epx, inward);
        ((android.view.WindowManager) getContext().getSystemService(Context.WINDOW_SERVICE))
                .getDefaultDisplay().getRealMetrics(display);
        getLocationOnScreen(screenLocation);
        float y = display.heightPixels / 2f - screenLocation[1];
        view.setTranslationX(x - (view.getLeft() + view.getWidth() / 2f));
        view.setTranslationY(y - (view.getTop() + view.getHeight() / 2f));
    }

    private TextView addText(float size, WinFonts font) {
        TextView text = new TextView(getContext());
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(getContext(), size));
        text.setTypeface(font.get(getContext()));
        text.setTextColor(WinPalette.GLYPH);
        text.setGravity(Gravity.CENTER);
        text.setIncludeFontPadding(false);
        text.setVisibility(INVISIBLE);
        addView(text, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        return text;
    }

    void setOrientation(SystemOrientation orientation) {
        // In the portrait-coordinate recording, the landscape counter stays near the
        // left glass edge, centred at y=400. It maps to the top in reverse landscape.
        // In the other rotation, keep the measured shutter clearance above the Android bottom dock.
        boolean top = orientation == SystemOrientation.REVERSE_LANDSCAPE;
        float baseline = top ? 41.6f : INFO_BASELINE_BOTTOM;
        place(title, baseline, top);
        place(counter, baseline, top);
        place(paused, baseline + PAUSED_BASELINE_GAP, top);
        place(guidance, GUIDANCE_BASELINE_BOTTOM, false); // blok12 frame 425 guidance baseline at y≈522.
    }

    private void place(TextView view, float baseline, boolean top) {
        LayoutParams params = (LayoutParams) view.getLayoutParams();
        int gravity = (top ? Gravity.TOP : Gravity.BOTTOM) | Gravity.CENTER_HORIZONTAL;
        int margin = top ? px(baseline) + view.getPaint().getFontMetricsInt().ascent
                : px(baseline) - view.getPaint().getFontMetricsInt().descent;
        if (params.gravity != gravity || (top ? params.topMargin : params.bottomMargin) != margin) {
            params.gravity = gravity;
            params.topMargin = top ? margin : 0;
            params.bottomMargin = top ? 0 : margin;
            view.setLayoutParams(params);
        }
    }

    void showTitle(int resource) {
        showTitle(getContext().getText(resource), false);
    }

    void showLensTitle(int resource) {
        showTitle(getContext().getText(resource), true);
    }

    /** LensTitle text; also the dashboard captions ("Lampa błyskowa włączona", HDR, timer — blok4.mp4 @0:28-0:52). */
    void showTitle(CharSequence text) {
        showTitle(text, false);
    }

    private void showTitle(CharSequence text, boolean singleLine) {
        cancelTitle();
        // Lens titles use the available width so both localizations fit on one line (wp_ss_20261124_0054).
        if (title.getMaxLines() != (singleLine ? 1 : Integer.MAX_VALUE)) {
            title.setMaxLines(singleLine ? 1 : Integer.MAX_VALUE);
        }
        title.setText(text);
        title.setAlpha(0f);
        title.setVisibility(VISIBLE);
        ObjectAnimator fadeIn = ObjectAnimator.ofFloat(title, View.ALPHA, 0f, 1f);
        ObjectAnimator fadeOut = ObjectAnimator.ofFloat(title, View.ALPHA, 1f, 0f);
        fadeOut.setStartDelay(TITLE_FADE_OUT_START_MS - FADE_MS);
        titleAnimation = new AnimatorSet();
        titleAnimation.playSequentially(fadeIn, fadeOut);
        titleAnimation.setDuration(FADE_MS);
        titleAnimation.setInterpolator(new LinearInterpolator());
        titleAnimation.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                titleAnimation = null;
                title.setVisibility(INVISIBLE);
                updateCounterVisibility();
            }
        });
        if (counterWanted) {
            updateCounterVisibility();
        }
        titleAnimation.start();
    }

    private void cancelTitle() {
        if (titleAnimation != null) {
            titleAnimation.removeAllListeners();
            titleAnimation.cancel();
            titleAnimation = null;
        }
        title.setVisibility(INVISIBLE);
    }

    void setVideoState(boolean visible, boolean recording, boolean isPaused, int pausedLabel) {
        if (recording && titleAnimation != null) {
            cancelTitle();
        }
        counterWanted = visible;
        if (isPaused && paused.getVisibility() != VISIBLE) {
            paused.setText(pausedLabel);
        }
        paused.setVisibility(isPaused ? VISIBLE : INVISIBLE);
        counter.setTextColor(isPaused ? PAUSED_COUNTER_COLOR : WinPalette.GLYPH);
        updateCounterVisibility();
    }

    void setCounterText(String time) {
        if (!time.contentEquals(counter.getText())) {
            counter.setText(time);
        }
    }

    private void updateCounterVisibility() {
        boolean show = counterWanted && titleAnimation == null;
        if (counterShown != show) {
            counterShown = show;
            fade(counter, show);
        }
    }

    void showGuidance(int resource) {
        showGuidance(getContext().getText(resource));
    }

    void showGuidance(CharSequence text) {
        guidance.setText(text);
        fade(guidance, true);
        removeCallbacks(hideGuidance);
        postDelayed(hideGuidance, FADE_MS + GUIDANCE_HOLD_MS);
    }

    private void hideGuidance() {
        fade(guidance, false);
    }

    private void fade(TextView text, boolean visible) {
        text.animate().cancel();
        if (visible && text.getVisibility() != VISIBLE) {
            text.setAlpha(0f);
            text.setVisibility(VISIBLE);
        }
        text.animate().alpha(visible ? 1f : 0f).setDuration(FADE_MS)
                .setInterpolator(new LinearInterpolator())
                .withEndAction(() -> {
                    if (!visible) {
                        text.setVisibility(INVISIBLE);
                    }
                }).start();
    }

    void clear() {
        cancelTitle();
        removeCallbacks(hideGuidance);
        for (TextView text : new TextView[] {counter, paused, guidance}) {
            text.animate().cancel();
            text.setVisibility(INVISIBLE);
        }
        counterWanted = false;
        counterShown = false;
    }

    private int px(float epx) {
        return Math.round(Epx.px(getContext(), epx));
    }
}
