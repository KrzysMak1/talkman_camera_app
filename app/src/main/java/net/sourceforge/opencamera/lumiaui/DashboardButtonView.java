// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.widget.Button;

final class DashboardButtonView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Rect glyphBounds = new Rect();
    private final Rect bitmapSource = new Rect();
    private final RectF bitmapDestination = new RectF();
    private final float glyphSize;
    private final float faceSize;
    private final float ringStroke;
    private final float thumbnailBorder;
    private final float chevronOffset;
    private WinGlyphs glyph;
    private Bitmap thumbnail;
    private ObjectAnimator iconRotation;
    private ValueAnimator pulse;
    private boolean dockVisible = true;
    private boolean suppressed;
    /** Way to the nearest screen edge for the show/hide slide: -1 up, +1 down. */
    private int slideSign = 1;

    /** Disc behind the glyph (Windows viewfinder buttons: semi-transparent dark circle over the preview). */
    private final boolean disc;

    DashboardButtonView(Context context, WinGlyphs glyph, int label, float glyphSize) {
        this(context, glyph, label, glyphSize, 36, false);
    }

    DashboardButtonView(Context context, WinGlyphs glyph, int label, float glyphSize, float faceEpx, boolean disc) {
        super(context);
        this.glyph = glyph;
        this.disc = disc;
        this.glyphSize = Epx.px(context, glyphSize);
        this.faceSize = Epx.px(context, faceEpx);
        this.ringStroke = Epx.px(context, 1);
        this.thumbnailBorder = Epx.px(context, ViewfinderGeometry.THUMBNAIL_BORDER);
        this.chevronOffset = Epx.px(context, 0.5f);
        setContentDescription(context.getString(label));
        setFocusable(true);
    }

    void setGlyph(WinGlyphs glyph) {
        if (this.glyph != glyph) {
            this.glyph = glyph;
            invalidate();
        }
    }

    void setDockVisible(boolean visible) {
        if (dockVisible == visible) {
            return;
        }
        dockVisible = visible;
        // No cancel(): it would also stop a running rotation. The new alpha and slide replace the old ones.
        float away = slideSign * Epx.px(getContext(), ViewfinderMotion.DOCK_SLIDE);
        if (visible) {
            if (getVisibility() != VISIBLE) {
                setAlpha(0f);
                setTranslationY(away);
            }
            setVisibility(suppressed ? INVISIBLE : VISIBLE);
        }
        animate().alpha(visible ? 1f : 0f).translationY(visible ? 0f : away)
                .setDuration(ViewfinderMotion.DOCK_MS)
                .setInterpolator(t -> visible ? ViewfinderMotion.easeOut(t) : ViewfinderMotion.easeIn(t))
                .withEndAction(() -> {
                    if (!dockVisible) {
                        setVisibility(GONE);
                    }
                }).start();
    }

    /** Buttons at the top slide up when hidden, the others slide down. */
    void slideUp() {
        slideSign = -1;
    }

    /** Start hidden, so the first show slides in. */
    void hideNow() {
        dockVisible = false;
        animate().cancel();
        setAlpha(0f);
        setTranslationY(slideSign * Epx.px(getContext(), ViewfinderMotion.DOCK_SLIDE));
        setVisibility(GONE);
    }

    /** Windows hides the mode buttons at once while a photo is taken and brings them back the same way. */
    void setSuppressed(boolean suppress) {
        suppressed = suppress;
        if (dockVisible) {
            setVisibility(suppress ? INVISIBLE : VISIBLE);
        }
    }

    /** ViewfinderButton.xaml PulseStoryboard: the value behind the button changed. */
    void pulse() {
        if (pulse != null) {
            pulse.cancel();
        }
        pulse = ValueAnimator.ofInt(0, (int) ViewfinderMotion.PULSE_MS);
        pulse.setStartDelay(ViewfinderMotion.PULSE_DELAY_MS);
        pulse.setDuration(ViewfinderMotion.PULSE_MS);
        pulse.setInterpolator(new android.view.animation.LinearInterpolator());
        pulse.addUpdateListener(animation -> setScale(
                ViewfinderMotion.pulseScale((int) animation.getAnimatedValue())));
        pulse.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                setScale(1f);
            }
        });
        pulse.start();
    }

    private void setScale(float scale) {
        setScaleX(scale);
        setScaleY(scale);
    }

    @Override
    protected void onDetachedFromWindow() {
        if (pulse != null) {
            pulse.cancel();
        }
        super.onDetachedFromWindow();
    }

    void animateIconRotation(int startRotation) {
        if (iconRotation != null) {
            iconRotation.cancel();
        }
        iconRotation = ObjectAnimator.ofFloat(this, ROTATION, startRotation, 0f);
        iconRotation.setDuration(500);
        iconRotation.setInterpolator(ViewfinderMotion::easeInOut);
        iconRotation.start();
    }

    void setThumbnail(Bitmap bitmap) {
        thumbnail = bitmap;
        if (bitmap != null) {
            int side = Math.min(bitmap.getWidth(), bitmap.getHeight());
            int x = (bitmap.getWidth() - side) / 2;
            int y = (bitmap.getHeight() - side) / 2;
            bitmapSource.set(x, y, x + side, y + side);
        }
        invalidate();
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
        super.onDraw(canvas);
        float x = getWidth() / 2f;
        float y = getHeight() / 2f;
        if (thumbnail != null) {
            float half = faceSize / 2f;
            bitmapDestination.set(x - half, y - half, x + half, y + half);
            paint.setColor(WinPalette.THUMBNAIL_BORDER);
            paint.setAlpha(isEnabled() ? 255 : WinPalette.DISABLED_GLYPH >>> 24);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(thumbnailBorder);
            bitmapDestination.inset(thumbnailBorder / 2f, thumbnailBorder / 2f);
            canvas.drawRect(bitmapDestination, paint);
            paint.setStyle(Paint.Style.FILL);
            bitmapDestination.inset(thumbnailBorder / 2f, thumbnailBorder / 2f);
            canvas.drawBitmap(thumbnail, bitmapSource, bitmapDestination, paint);
            return;
        }

        boolean highlighted = isEnabled() && isSelected();
        if (highlighted) {
            paint.setColor(WinPalette.SELECTED_FACE);
            canvas.drawCircle(x, y, faceSize / 2f, paint);
        } else if (isEnabled() && isPressed()) {
            // ViewfinderButton.xaml Pressed: BaseLow face, the glyph stays white.
            paint.setColor(WinPalette.PRESSED_FACE);
            canvas.drawCircle(x, y, faceSize / 2f, paint);
        } else if (disc) {
            paint.setColor(WinPalette.DOCK);
            canvas.drawCircle(x, y, faceSize / 2f, paint);
        }
        if (glyph == WinGlyphs.PAUSE && !highlighted) {
            paint.setColor(WinPalette.GLYPH);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ringStroke);
            canvas.drawCircle(x, y, (faceSize - ringStroke) / 2f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        paint.setColor(!isEnabled() ? WinPalette.DISABLED_GLYPH
                : highlighted ? WinPalette.SELECTED_GLYPH : WinPalette.GLYPH);
        paint.setTypeface(glyph.font.get(getContext()));
        paint.setTextSize(glyphSize);
        final String glyphText = WinFonts.glyph(glyph.font, glyph.text);
        paint.getTextBounds(glyphText, 0, glyphText.length(), glyphBounds);
        // Full-res 24.11/0002, 0010 and 0043: the ink centre is 2 px towards the tip.
        float glyphY = y;
        if (glyph == WinGlyphs.CHEVRON_DOWN) {
            glyphY += chevronOffset;
        } else if (glyph == WinGlyphs.CHEVRON_UP) {
            glyphY -= chevronOffset;
        }
        canvas.drawText(glyphText, x - glyphBounds.exactCenterX(),
                glyphY - glyphBounds.exactCenterY(), paint);
    }
}
