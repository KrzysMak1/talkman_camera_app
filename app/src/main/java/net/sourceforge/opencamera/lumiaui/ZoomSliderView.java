// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

import static net.sourceforge.opencamera.lumiaui.ZoomSliderState.*;

/** Viewfinder zoom control. The host positions it and decides when to hide it. */
public final class ZoomSliderView extends View {
    public enum Orientation { HORIZONTAL, VERTICAL }

    public interface OnZoomChangedListener {
        void onZoomChanged(float zoom);
    }

    private enum Hit { NONE, MINUS, TRACK, PLUS }

    private static final String PLUS_GLYPH = "\uE710"; // CamMDL2, blok6.mp4 @12s, crop (14,244)-(36,266)
    private static final String MINUS_GLYPH = "\uE738"; // CamMDL2, blok6.mp4 @12s, crop (14,542)-(36,548)
    private static final int BUTTON_COLOR = 0x4D000000; // ZoomButton.xaml BackgroundBrush
    private static final int PRESSED_COLOR = 0x33FFFFFF; // ZoomButton.xaml Pressed, dark theme BaseLow

    private final ZoomSliderState zoom = new ZoomSliderState();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect glyphBounds = new Rect();
    private Orientation orientation = Orientation.HORIZONTAL;
    private OnZoomChangedListener listener;
    private ValueAnimator fade;
    private ValueAnimator rotation;
    private float glyphRotation;
    private int glyphRotationTarget;
    private boolean showing;
    private Hit gesture = Hit.NONE;
    private boolean buttonPressed;
    private int pointerId;
    private float pixelsPerEpx;
    private float buttonOffset;
    private float trackHalfLength;

    public ZoomSliderView(Context context) {
        this(context, null);
    }

    public ZoomSliderView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setTypeface(WinFonts.CAM.get(context));
        setAlpha(0f);
        setVisibility(INVISIBLE);
    }

    public void setOrientation(Orientation orientation) {
        if (orientation != this.orientation) {
            this.orientation = orientation;
            clearGesture();
            requestLayout();
            invalidate();
        }
    }

    public void setRange(float min, float max) {
        zoom.setRange(min, max);
        invalidate();
    }

    public void setZoom(float value) {
        zoom.setZoom(value);
        invalidate();
    }

    /** ZoomButton.xaml IconRotationStoryboard: the glyphs turn with the device, the slider stays. */
    void setGlyphRotation(int degrees) {
        if (degrees == glyphRotationTarget) {
            return;
        }
        glyphRotationTarget = degrees;
        if (rotation != null) {
            rotation.cancel();
        }
        float from = glyphRotation;
        float delta = ((degrees - from) % 360f + 540f) % 360f - 180f;
        rotation = ValueAnimator.ofFloat(from, from + delta);
        rotation.setDuration(ViewfinderMotion.ROTATION_MS);
        rotation.setInterpolator(ViewfinderMotion::easeInOut);
        rotation.addUpdateListener(animation -> {
            glyphRotation = (float) animation.getAnimatedValue();
            invalidate();
        });
        rotation.start();
    }

    public void setOnZoomChangedListener(OnZoomChangedListener listener) {
        this.listener = listener;
    }

    boolean isInteracting() {
        return gesture != Hit.NONE;
    }

    public void show() {
        fadeTo(true);
    }

    public void hide() {
        fadeTo(false);
    }

    private void fadeTo(boolean show) {
        if (showing == show && (!show || getVisibility() == VISIBLE)) {
            return;
        }
        showing = show;
        if (fade != null) {
            ValueAnimator interrupted = fade;
            fade = null;
            interrupted.cancel();
        }
        if (show) {
            setVisibility(VISIBLE);
        } else {
            clearGesture();
        }
        float from = getAlpha();
        ValueAnimator next = ValueAnimator.ofInt(0, FADE_MS);
        next.setDuration(FADE_MS);
        next.setInterpolator(new LinearInterpolator());
        next.addUpdateListener(animation ->
                setAlpha(opacityAt(from, show, (int) animation.getAnimatedValue())));
        next.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (fade != animation) {
                    return;
                }
                fade = null;
                if (!show) {
                    setVisibility(INVISIBLE);
                }
            }
        });
        fade = next;
        next.start();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        pixelsPerEpx = Epx.px(getContext(), 1f);
        int length = (int) Math.ceil(px(SLIDER_LENGTH + 2f * (ROOT_MARGIN + SLIDER_MARGIN + BUTTON_SIZE)));
        int thickness = (int) Math.ceil(px(SLIDER_THICKNESS + 2f * ROOT_MARGIN));
        int desiredWidth = isVertical() ? thickness : length;
        int desiredHeight = isVertical() ? length : thickness;
        setMeasuredDimension(resolveSize(desiredWidth, widthMeasureSpec),
                resolveSize(desiredHeight, heightMeasureSpec));

        float availableLength = isVertical() ? getMeasuredHeight() : getMeasuredWidth();
        float reserved = px(2f * (ROOT_MARGIN + SLIDER_MARGIN + BUTTON_SIZE));
        trackHalfLength = Math.max(0f, Math.min(px(SLIDER_LENGTH), availableLength - reserved)) / 2f;
        buttonOffset = trackHalfLength + px(SLIDER_MARGIN + BUTTON_SIZE / 2f);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float thumbOffset = (2f * zoom.fraction() - 1f) * trackHalfLength;
        float width = px(THUMB_WIDTH);
        float length = px(THUMB_LENGTH);
        float radius = px(THUMB_RADIUS);

        paint.setColor(TRACK_COLOR);
        paint.setStrokeWidth(px(TRACK_STROKE));
        if (isVertical()) {
            float trackX = cx + px(TRACK_AXIS_OFFSET);
            float thumbY = cy - thumbOffset;
            canvas.drawLine(trackX, cy - trackHalfLength, trackX, thumbY, paint);
            paint.setColor(THUMB_COLOR);
            canvas.drawLine(trackX, thumbY, trackX, cy + trackHalfLength, paint);
            canvas.drawRoundRect(trackX - width / 2f, thumbY - length / 2f,
                    trackX + width / 2f, thumbY + length / 2f, radius, radius, paint);
            drawButton(canvas, cx, cy - buttonOffset, Hit.PLUS, PLUS_GLYPH);
            drawButton(canvas, cx, cy + buttonOffset, Hit.MINUS, MINUS_GLYPH);
        } else {
            float thumbX = cx + thumbOffset;
            canvas.drawLine(thumbX, cy, cx + trackHalfLength, cy, paint);
            paint.setColor(THUMB_COLOR);
            canvas.drawLine(cx - trackHalfLength, cy, thumbX, cy, paint);
            canvas.drawRoundRect(thumbX - length / 2f, cy - width / 2f,
                    thumbX + length / 2f, cy + width / 2f, radius, radius, paint);
            drawButton(canvas, cx - buttonOffset, cy, Hit.MINUS, MINUS_GLYPH);
            drawButton(canvas, cx + buttonOffset, cy, Hit.PLUS, PLUS_GLYPH);
        }
    }

    private void drawButton(Canvas canvas, float x, float y, Hit button, String glyph) {
        glyph = WinFonts.glyph(WinFonts.CAM, glyph);
        float halfFace = px(BUTTON_FACE / 2f);
        float radius = px(BUTTON_RADIUS);
        // ZoomButton.xaml Disabled: nothing left to zoom in this direction.
        boolean disabled = button == Hit.PLUS ? zoom.fraction() >= 1f : zoom.fraction() <= 0f;
        paint.setColor(disabled ? WinPalette.DISABLED_FACE
                : gesture == button && buttonPressed ? PRESSED_COLOR : BUTTON_COLOR);
        canvas.drawRoundRect(x - halfFace, y - halfFace, x + halfFace, y + halfFace,
                radius, radius, paint);

        paint.setColor(disabled ? WinPalette.DISABLED_ZOOM_GLYPH : WinPalette.GLYPH);
        paint.setTextSize(px(GLYPH_SIZE));
        paint.getTextBounds(glyph, 0, glyph.length(), glyphBounds);
        canvas.save();
        canvas.rotate(glyphRotation, x, y);
        canvas.drawText(glyph, x - glyphBounds.exactCenterX(), y - glyphBounds.exactCenterY(), paint);
        canvas.restore();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!showing || !isEnabled()) {
            clearGesture();
            return false;
        }
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            gesture = hitAt(event.getX(), event.getY());
            if (gesture == Hit.NONE) {
                return false;
            }
            pointerId = event.getPointerId(0);
            if (getParent() != null) {
                getParent().requestDisallowInterceptTouchEvent(true);
            }
            updateGesture(event.getX(), event.getY());
            return true;
        }
        if (gesture == Hit.NONE) {
            return false;
        }
        int index = event.findPointerIndex(pointerId);
        if (action == MotionEvent.ACTION_CANCEL || index < 0) {
            clearGesture();
            return true;
        }
        boolean pointerUp = action == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == index;
        if (action == MotionEvent.ACTION_UP || pointerUp) {
            float x = event.getX(index);
            float y = event.getY(index);
            Hit pressed = gesture;
            clearGesture();
            if (pressed == Hit.TRACK) {
                changeZoom(zoomAtPosition(x, y));
            } else if (pressed == hitAt(x, y)) {
                performClick();
                changeZoom(zoom.steppedZoom(pressed == Hit.PLUS));
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            updateGesture(event.getX(index), event.getY(index));
        }
        return true;
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    private void updateGesture(float x, float y) {
        if (gesture == Hit.TRACK) {
            changeZoom(zoomAtPosition(x, y));
        } else {
            buttonPressed = gesture == hitAt(x, y);
            invalidate();
        }
    }

    private void clearGesture() {
        if (gesture != Hit.NONE && getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(false);
        }
        gesture = Hit.NONE;
        buttonPressed = false;
        invalidate();
    }

    private void changeZoom(float value) {
        if (value != zoom.getZoom()) {
            setZoom(value);
            if (listener != null) {
                listener.onZoomChanged(zoom.getZoom());
            }
        }
    }

    private Hit hitAt(float x, float y) {
        float along = along(x, y);
        float across = isVertical() ? x - getWidth() / 2f : y - getHeight() / 2f;
        float halfButton = px(BUTTON_SIZE / 2f);
        if (Math.abs(across) <= halfButton) {
            if (Math.abs(along + buttonOffset) <= halfButton) {
                return Hit.MINUS;
            }
            if (Math.abs(along - buttonOffset) <= halfButton) {
                return Hit.PLUS;
            }
        }
        float trackAcross = isVertical() ? across - px(TRACK_AXIS_OFFSET) : across;
        if (Math.abs(trackAcross) <= px(SLIDER_THICKNESS / 2f)
                && Math.abs(along) <= trackHalfLength + px(SLIDER_MARGIN)) {
            return Hit.TRACK;
        }
        return Hit.NONE;
    }

    private float zoomAtPosition(float x, float y) {
        return zoom.zoomAt(fractionAt(along(x, y), -trackHalfLength, trackHalfLength));
    }

    private float along(float x, float y) {
        return isVertical() ? getHeight() / 2f - y : x - getWidth() / 2f;
    }

    private boolean isVertical() {
        return orientation == Orientation.VERTICAL;
    }

    private float px(float epx) {
        return epx * pixelsPerEpx;
    }
}
