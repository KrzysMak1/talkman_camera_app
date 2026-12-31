// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.Button;

import static net.sourceforge.opencamera.lumiaui.CaptureButtonState.Interaction;
import static net.sourceforge.opencamera.lumiaui.CaptureButtonState.Mode;

/** Draws the CaptureButton.xaml shutter state. */
public final class CaptureButtonView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect glyphBounds = new Rect();
    private Mode mode = Mode.PHOTO;
    private CaptureButtonState state = CaptureButtonState.of(mode, Interaction.NORMAL);
    private ValueAnimator orientationAnimator;
    private float iconRotation;
    private boolean countdown;
    private boolean shrunk;
    private float touchX = Float.NaN, touchY;

    public CaptureButtonView(Context context) {
        super(context);
        paint.setTypeface(CaptureButtonState.GLYPH_FONT.get(context));
        setFocusable(true);
    }

    public void setMode(Mode mode) {
        if (this.mode != mode) {
            this.mode = mode;
            updateState();
        }
    }

    void setCountdown(boolean countdown) {
        if (this.countdown != countdown) {
            this.countdown = countdown;
            updateState();
        }
    }

    void animateIconRotation(int startRotation) {
        if (orientationAnimator != null) {
            orientationAnimator.cancel();
        }
        orientationAnimator = ValueAnimator.ofFloat(startRotation, 0f);
        orientationAnimator.setDuration(CaptureButtonState.ORIENTATION_MS);
        orientationAnimator.setInterpolator(new LinearInterpolator());
        orientationAnimator.addUpdateListener(animation -> {
            iconRotation = (float) animation.getAnimatedValue();
            invalidate();
        });
        orientationAnimator.start();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        if (paint != null) {
            updateState();
            press(isPressed() && isEnabled());
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            touchX = event.getX();
            touchY = event.getY();
        }
        return super.onTouchEvent(event);
    }

    /** CaptureButton.xaml PointerDownThemeAnimation: shrink and tilt towards the finger. */
    private void press(boolean down) {
        if (shrunk == down) {
            return;
        }
        shrunk = down;
        // A press from a key has no touch point: shrink without tilt.
        boolean tilt = down && !Float.isNaN(touchX);
        float scale = down ? ViewfinderMotion.PRESS_SCALE : 1f;
        animate().scaleX(scale).scaleY(scale)
                .rotationY(tilt ? ViewfinderMotion.pressTilt(touchX, getWidth()) : 0f)
                .rotationX(tilt ? -ViewfinderMotion.pressTilt(touchY, getHeight()) : 0f)
                .setDuration(ViewfinderMotion.PRESS_MS)
                .setInterpolator(new PathInterpolator(0.1f, 0.9f, 0.2f, 1f))
                .start();
        if (!down) {
            touchX = Float.NaN;
        }
    }

    private void updateState() {
        Interaction interaction = !isEnabled() ? Interaction.DISABLED
                : countdown ? Interaction.COUNTDOWN : isPressed() ? Interaction.PRESSED : Interaction.NORMAL;
        state = CaptureButtonState.of(mode, interaction);
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (orientationAnimator != null) {
            orientationAnimator.cancel();
        }
        iconRotation = 0f;
        super.onDetachedFromWindow();
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return Button.class.getName();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0f) {
            return;
        }
        canvas.save();
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        float unit = size / CaptureButtonState.DIAMETER;
        canvas.scale(unit, unit);
        float half = CaptureButtonState.DIAMETER / 2f;
        float halfStroke = CaptureButtonState.RING_STROKE / 2f;
        float ring = half - halfStroke;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(state.semiBackground);
        canvas.drawOval(-half, -half, half, half, paint);

        paint.setColor(state.stroke);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(CaptureButtonState.RING_STROKE);
        canvas.drawCircle(0f, 0f, ring, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(state.fill);
        float face = CaptureButtonState.CONTENT_SIZE / 2f;
        canvas.drawRoundRect(-face, -face, face, face, CaptureButtonState.CONTENT_RADIUS,
                CaptureButtonState.CONTENT_RADIUS, paint);

        paint.setColor(state.icon);
        canvas.rotate(iconRotation);
        if (state.stopMark) {
            float mark = state.glyphSize / 2f;
            canvas.drawRoundRect(-mark, -mark, mark, mark, CaptureButtonState.STOP_RADIUS,
                    CaptureButtonState.STOP_RADIUS, paint);
        } else {
            paint.setTextSize(state.glyphSize);
            final String glyphText = WinFonts.glyph(CaptureButtonState.GLYPH_FONT, state.glyph);
            paint.getTextBounds(glyphText, 0, glyphText.length(), glyphBounds);
            canvas.drawText(glyphText, -glyphBounds.exactCenterX(), -glyphBounds.exactCenterY(), paint);
        }
        canvas.restore();
    }
}
