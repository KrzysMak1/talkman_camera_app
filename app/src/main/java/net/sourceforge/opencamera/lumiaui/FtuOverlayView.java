// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import net.sourceforge.opencamera.R;

/** Windows contextual first-use hints (FTUScreen): Moment Capture, HDR/Rich Capture and Subzero, each shown once
 *  with its own flag (Windows IsMomentCaptureFTUShown / IsRichCaptureFTUShown / IsSubzeroFTUShown, ui-ftu-20261123).
 *  No first-run carousel exists in Windows. A tap anywhere dismisses (transparent DismissButton). */
@SuppressWarnings("deprecation") // Matches the app's default SharedPreferences.
public final class FtuOverlayView extends FrameLayout {

    private static final float OPACITY = 0.8f; // FTUScreen.xaml AnimationFadeIn.To.
    private static final long FADE_IN = 200; // AnimationFadeIn.Duration, milliseconds.
    private static final long FADE_OUT = 150; // AnimationFadeOut.Duration, milliseconds.
    private static final long SLIDE_DELAY = 50; // AnimationContentIn.BeginTime, milliseconds.
    private static final long SLIDE_IN = 150; // AnimationContentIn.Duration, milliseconds.
    private static final long SLIDE_OUT = 200; // AnimationContentOut.Duration, milliseconds.
    private static final float SLIDE_DISTANCE = 35; // AnimationContentIn.From / AnimationContentOut.To.
    private static final double EXPONENT = 2; // FTUScreen.xaml ExponentialEase default.
    private static final float PORTRAIT_ROTATION = -90; // FTUScreen.xaml TextRotateTransform.
    private static final float COPY_WIDTH = 320; // FTUScreen.xaml title and body grids.
    private static final float TITLE_TOP = -364; // FTUScreen.xaml title grid Canvas.Top.
    private static final float TITLE_HEIGHT = 320; // FTUScreen.xaml title grid Height.
    private static final float TITLE_SIZE = 32; // FTUScreen.xaml TitleBlock.FontSize.
    private static final float BODY_TOP = -24; // FTUScreen.xaml body grid Canvas.Top.
    private static final float BODY_HEIGHT = 600; // FTUScreen.xaml body grid Height.
    private static final float BODY_SIZE = 24; // FTUScreen.xaml TextBlock.FontSize.
    private static final float BODY_LINE_HEIGHT = 24; // FTUScreen.xaml TextBlock.LineHeight.
    private static final float ICON_SIZE = 122; // FTUScreen.xaml IconImage.Width / Height.
    private static final float ICON_TOP = -122; // FTUScreen.xaml IconImage.Canvas.Top.
    private static final float TITLE_CLEARANCE = 54; // Keeps the title clear of the fallback glyph.
    private static final float CANVAS_ORIGIN = BODY_TOP + BODY_HEIGHT; // Extent below the XAML origin.

    public interface OnFinishListener {
        void onFinish();
    }

    /** Windows CameraPage: ShowMomentCaptureFtu / ShowRichCaptureFtu / ShowSubzeroFtu. Moment and Rich set only
     *  the description and the icon (jit_moments.png / jit_rich_capture.png, 324 px in a 122 epx slot); Subzero
     *  loads its own title and text and has no image. */
    public enum Page {
        MOMENT_CAPTURE("lumia_ftu_moment", 0, R.string.win_NLNokiaCameraJITLongPressText, "win_jit_moments.png", R.drawable.ic_burst_mode_white_48dp),
        HDR(           "lumia_ftu_rich",   0, R.string.win_NLNokiaCameraJITHDRCaptureText, "win_jit_rich_capture.png", R.drawable.ic_hdr_on_white_48dp),
        RICH_HDR(      "lumia_ftu_rich",   0, R.string.win_NLNokiaCameraJITRichCaptureText, "win_jit_rich_capture.png", R.drawable.ic_hdr_on_white_48dp),
        // Windows JITSlowMotionText; no jit_*.png for slow motion in the package (Assets/Icons has moments and rich only).
        SLOW_MOTION("lumia_ftu_slow_motion", 0, R.string.win_NLNokiaCameraJITSlowMotionText, null, 0),
        SUBZERO(       "lumia_ftu_subzero", R.string.win_NLNokiaCameraColdModeFTUDialogTitleText,
                       R.string.win_NLNokiaCameraColdModeFTUDialogText, null, 0);

        final String flag;
        final int title;
        final int body;
        /** File name under /vendor/etc/lumiacamera/icons, or null for a page without an image. */
        final String image;
        /** Upstream drawable shown when the file is not installed. */
        final int fallbackImage;

        Page(String flag, int title, int body, String image, int fallbackImage) {
            this.flag = flag;
            this.title = title;
            this.body = body;
            this.image = image;
            this.fallbackImage = fallbackImage;
        }
    }

    private final SharedPreferences preferences;
    private final boolean remainingScreens;
    private final FrameLayout canvas;
    private final FrameLayout content;
    private final android.widget.ImageView icon;
    private final TextView heading;
    private final TextView body;
    private final Button dismiss;
    private Page page;
    private AnimatorSet animation;
    private boolean dismissing;
    private OnFinishListener listener;

    public FtuOverlayView(Context context) {
        this(context, false);
    }

    FtuOverlayView(Context context, boolean remainingScreens) {
        super(context);
        this.remainingScreens = remainingScreens;
        preferences = android.preference.PreferenceManager.getDefaultSharedPreferences(context);
        setBackgroundColor(Color.BLACK); // FTUScreen.xaml LayoutRoot.Background.
        setVisibility(GONE);
        setClipChildren(false);
        canvas = new FrameLayout(context);
        addView(canvas, new LayoutParams(px(COPY_WIDTH), px(2 * CANVAS_ORIGIN), Gravity.CENTER));
        content = new FrameLayout(context);
        canvas.addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        icon = new android.widget.ImageView(context);
        icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        LayoutParams iconParams = new LayoutParams(px(ICON_SIZE), px(ICON_SIZE), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        iconParams.topMargin = px(CANVAS_ORIGIN + ICON_TOP);
        content.addView(icon, iconParams);

        heading = text(TITLE_SIZE, WinFonts.SEMIBOLD, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        if (!remainingScreens) heading.setPadding(0, 0, 0, px(TITLE_CLEARANCE));
        place(heading, COPY_WIDTH, TITLE_HEIGHT, TITLE_TOP);
        body = text(BODY_SIZE, WinFonts.LIGHT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        float lineSpacing = Epx.px(context, BODY_LINE_HEIGHT) - body.getPaint().getFontSpacing();
        body.setLineSpacing(lineSpacing, 1f);
        place(body, COPY_WIDTH, BODY_HEIGHT, BODY_TOP);

        dismiss = new Button(context);
        // FTUScreen.xaml DismissButton is transparent but covers the whole page.
        dismiss.setBackgroundColor(Color.TRANSPARENT);
        dismiss.setTextColor(Color.TRANSPARENT);
        dismiss.setStateListAnimator(null);
        dismiss.setOnClickListener(v -> advance());
        addView(dismiss, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    public void setOnFinishListener(OnFinishListener listener) {
        this.listener = listener;
    }

    /** Shows this hint once (per-feature flag). Returns true when attached. Call on the UI thread. */
    public boolean show(ViewGroup parent, Page page) {
        if (preferences.getBoolean(page.flag, false) || getParent() != null) {
            return false;
        }
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (child instanceof FtuOverlayView && child.getVisibility() == VISIBLE) {
                FtuOverlayView overlay = (FtuOverlayView) child;
                if (overlay.page != null && page.flag.equals(overlay.page.flag)) {
                    return false;
                }
            }
        }
        this.page = page;
        dismissing = false;
        setAlpha(0f);
        setVisibility(VISIBLE);
        parent.addView(this, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        showPage();
        return true;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        canvas.setRotation(height > width ? PORTRAIT_ROTATION : 0f);
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelAnimation();
        super.onDetachedFromWindow();
    }

    private void showPage() {
        icon.setVisibility(page.image != null ? VISIBLE : GONE);
        if (page.image != null) {
            android.graphics.Bitmap bitmap = null;
            java.io.File file = WinAssets.icon(page.image);
            if (WinAssets.usable(file)) {
                try {
                    bitmap = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());
                } catch (RuntimeException | OutOfMemoryError e) {
                    bitmap = null;
                }
            }
            if (bitmap != null) {
                icon.setImageBitmap(bitmap);
            } else {
                icon.setImageResource(page.fallbackImage); // asset not installed: upstream drawable
            }
        }
        heading.setText(page.title != 0 ? getContext().getText(page.title) : "");
        body.setText(page.body);
        dismiss.setText(R.string.win_NLNokiaCameraJITCloseButtonText);
        animatePage(true, () -> { });
    }

    private void advance() {
        if (dismissing || (!remainingScreens && animation != null)) return;
        cancelAnimation();
        dismissing = true;
        animatePage(false, () -> {
            preferences.edit().putBoolean(page.flag, true).apply();
            if (remainingScreens) WindowsScreens.log("ftu dismissed " + page.name());
            remove();
            if (listener != null) listener.onFinish();
        });
    }

    void dismissHint() {
        advance();
    }

    void remove() {
        setVisibility(GONE);
        if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
    }

    private void cancelAnimation() {
        if (animation != null) {
            animation.removeAllListeners();
            animation.cancel();
            animation = null;
        }
    }

    private void animatePage(boolean entering, Runnable onEnd) {
        ObjectAnimator fade = ObjectAnimator.ofFloat(this, View.ALPHA,
                entering ? 0f : getAlpha(), entering ? OPACITY : 0f);
        fade.setDuration(entering ? FADE_IN : FADE_OUT);
        fade.setInterpolator(new LinearInterpolator());

        float offset = Epx.px(getContext(), SLIDE_DISTANCE);
        if (entering || !remainingScreens) content.setTranslationY(entering ? -offset : 0f);
        ObjectAnimator slide = ObjectAnimator.ofFloat(content, View.TRANSLATION_Y, entering ? 0f : offset);
        slide.setStartDelay(entering ? SLIDE_DELAY : 0);
        slide.setDuration(entering ? SLIDE_IN : SLIDE_OUT);
        slide.setInterpolator(t -> entering ? 1f - exponential(1f - t) : exponential(t));

        animation = new AnimatorSet();
        animation.playTogether(fade, slide);
        animation.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animator) {
                animation = null;
                onEnd.run();
            }
        });
        animation.start();
    }

    private static float exponential(float t) {
        return (float) (Math.expm1(EXPONENT * t) / Math.expm1(EXPONENT));
    }

    private void place(TextView text, float width, float height, float top) {
        LayoutParams params = new LayoutParams(px(width), px(height), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        params.topMargin = px(CANVAS_ORIGIN + top);
        content.addView(text, params);
    }

    private TextView text(float epx, WinFonts font, int gravity) {
        TextView text = new TextView(getContext());
        text.setTypeface(font.get(getContext()));
        text.setTextColor(WinPalette.GLYPH);
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(getContext(), epx));
        text.setIncludeFontPadding(false);
        text.setGravity(gravity);
        return text;
    }

    private int px(float epx) {
        return Math.round(Epx.px(getContext(), epx));
    }
}
