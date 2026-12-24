// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.animation.LinearInterpolator;

import static net.sourceforge.opencamera.lumiaui.CurvedSliderState.*;

/**
 * A single dial layer. The host supplies the preview bounds above the system
 * navigation bar. In portrait the arc is centred at the bottom of those bounds.
 */
public final class CurvedSliderView extends View {
    public interface Listener {
        void onValueChanged(int index);
        void onDragEnd();
        void onDragCancel();
    }

    private static final int NO_POINTER = -1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect inkBounds = new Rect();
    private final RectF arcBounds = new RectF();
    private ProDialSpec spec;
    private CurvedSliderState state;
    private Listener listener;
    private int selectedIndex;
    private float pxPerEpx;
    private float centreX;
    private float centreY;

    private int dragPointer = NO_POINTER;
    private float dragAngle;
    private float lastTouchAngle;

    private ValueAnimator visibilityAnimator;
    private ValueAnimator orientationAnimator;
    private ValueAnimator titleAnimator;
    private ValueAnimator labelAnimator;
    private float dialOpacity;
    private float ringRotation;
    private float labelRotation;
    private float titleOpacity;
    private ProDialSpec.Value outgoingLabel;
    private float labelProgress = 1f;
    private float labelDirection;

    public CurvedSliderView(Context context) {
        this(context, null);
    }

    public CurvedSliderView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeCap(Paint.Cap.BUTT); // RingBG/RingAccent StrokeEndLineCap="Flat"
        setClickable(true);
        setSpec(ProDialSpec.WHITE_BALANCE);
        setVisibility(INVISIBLE); // CurvedSlider.xaml LayoutRoot.Visibility="Collapsed"
    }

    /** Load a dial at its Windows default selection. */
    public void setSpec(ProDialSpec spec) {
        if (spec == null) {
            throw new IllegalArgumentException("A dial specification is required");
        }
        finishDrag(false);
        settleLabel();
        this.spec = spec;
        state = new CurvedSliderState(spec.values.size());
        setValueIndex(spec.defaultIndex);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public int getValueIndex() {
        return selectedIndex;
    }

    /** Apply a selection from the host without notifying the listener. */
    public void setValueIndex(int index) {
        settleLabel();
        selectedIndex = state.clampIndex(index);
        updateDescription();
        invalidate();
    }

    /** Play BringIn, BringOut, AlphaIn or AlphaOut on the dial layer. */
    public void playVisibility(Storyboard storyboard) {
        if (storyboard.opacity == null) {
            throw new IllegalArgumentException("Use setLabelOrientation for Orientation");
        }
        boolean wasAnimating = visibilityAnimator != null;
        cancelVisibilityAnimation();

        float fromOpacity = wasAnimating ? dialOpacity : storyboard.opacity.from;
        Track rotation = storyboard.rotation(BRING_IN_ANGLE, BRING_OUT_ANGLE);
        float fromRotation = wasAnimating || rotation == null ? ringRotation : rotation.from;
        if (storyboard.showAtStart) {
            setVisibility(VISIBLE);
            showTitle();
        } else if (storyboard.opacity.to == 0f) {
            finishDrag(false);
            if (storyboard.collapseAtEnd) {
                hideTitle();
            }
        }

        ValueAnimator animator = fractionAnimator(storyboard.durationMs);
        visibilityAnimator = animator;
        animator.addUpdateListener(value -> {
            float fraction = (float) value.getAnimatedValue();
            dialOpacity = fromOpacity + (storyboard.opacity.to - fromOpacity)
                    * storyboard.opacity.easing.apply(fraction);
            ringRotation = rotation == null ? fromRotation
                    : fromRotation + (rotation.to - fromRotation) * rotation.easing.apply(fraction);
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (visibilityAnimator != animation) {
                    return;
                }
                visibilityAnimator = null;
                if (storyboard.collapseAtEnd) {
                    setVisibility(INVISIBLE);
                }
            }
        });
        animator.start();
    }

    /** The orientation storyboard rotates the value labels and thumb glyph in place. */
    public void setLabelOrientation(float clockwiseDegrees, boolean animate) {
        if (!Float.isFinite(clockwiseDegrees)) {
            throw new IllegalArgumentException("Orientation must be finite");
        }
        if (orientationAnimator != null) {
            orientationAnimator.cancel();
            orientationAnimator = null;
        }
        Track track = Storyboard.ORIENTATION.rotation(labelRotation, clockwiseDegrees);
        if (!animate || track.from == track.to) {
            labelRotation = wrapAngle(track.to);
            invalidate();
            return;
        }
        orientationAnimator = fractionAnimator(track.durationMs);
        orientationAnimator.addUpdateListener(value -> {
            labelRotation = wrapAngle(track.at((float) value.getAnimatedValue()));
            invalidate();
        });
        orientationAnimator.start();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        pxPerEpx = Epx.px(getContext(), 1f);
        centreX = width / 2f;
        centreY = height;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (dialOpacity > 0f) {
            int layer = dialOpacity == 1f ? canvas.save() : canvas.saveLayerAlpha(
                    0, 0, getWidth(), getHeight(), Math.round(255 * dialOpacity));
            canvas.rotate(ringRotation, centreX, centreY);
            drawRing(canvas, BACKGROUND_RADIUS, BACKGROUND_THICKNESS, RING_BG);
            drawRing(canvas, ACCENT_RADIUS, ACCENT_THICKNESS, RING_ACCENT);
            // RingGrabber is transparent. Its width is used by hit testing.
            drawValueLabels(canvas);
            drawThumb(canvas);
            canvas.restoreToCount(layer);
        }
        if (titleOpacity > 0f) {
            canvas.save();
            float baseline = centreY - px(TITLE_BASELINE_RADIUS);
            canvas.rotate(labelRotation, centreX, baseline);
            paint.setTypeface(WinFonts.LIGHT.get(getContext()));
            paint.setTextSize(px(TITLE_SIZE * TITLE_RENDER_SCALE));
            paint.setColor(LABEL);
            paint.setAlpha(Math.round(255 * titleOpacity));
            canvas.drawText(getContext().getString(spec.titleResId), centreX, baseline, paint);
            canvas.restore();
        }
    }

    private void drawRing(Canvas canvas, float radiusEpx, float strokeEpx, int color) {
        float radius = px(radiusEpx);
        arcBounds.set(centreX - radius, centreY - radius, centreX + radius, centreY + radius);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(px(strokeEpx));
        paint.setColor(color);
        canvas.drawArc(arcBounds, RING_START_ANGLE - 90f, RING_END_ANGLE - RING_START_ANGLE,
                false, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawValueLabels(Canvas canvas) {
        float y = centreY - px(LABEL_RADIUS);
        canvas.save();
        canvas.rotate(labelRotation, centreX, y);
        if (outgoingLabel != null) {
            float distance = labelDirection * px(VALUE_TRANSITION_DISTANCE);
            drawValueLabel(canvas, outgoingLabel, y + distance * labelProgress, 1f - labelProgress);
            y -= distance * (1f - labelProgress);
        }
        drawValueLabel(canvas, spec.values.get(selectedIndex), y, labelProgress);
        canvas.restore();
    }

    private void drawValueLabel(Canvas canvas, ProDialSpec.Value value, float y, float opacity) {
        paint.setColor(value.dimmed ? DEFAULT_LABEL : LABEL);
        paint.setAlpha(Math.round(paint.getAlpha() * opacity));
        float size = px(LABEL_SIZE * LABEL_RENDER_SCALE);
        if (value.cameraGlyph) {
            drawGlyph(canvas, value.label, centreX, y, size);
        } else {
            paint.setTypeface(WinFonts.REGULAR.get(getContext()));
            paint.setTextSize(size);
            canvas.drawText(value.label, centreX, y + px(LABEL_BASELINE_OFFSET), paint);
        }
    }

    private void drawThumb(Canvas canvas) {
        float angle = state.indexToAngle(selectedIndex);
        float x = centreX + xOffset(px(THUMB_ORBIT_RADIUS), angle);
        float y = centreY + yOffset(px(THUMB_ORBIT_RADIUS), angle);
        Interaction interaction = !isEnabled() ? Interaction.DISABLED : isPressed()
                ? Interaction.PRESSED : isHovered() ? Interaction.POINTER_OVER : Interaction.NORMAL;
        paint.setColor(interaction.thumbFill);
        canvas.drawCircle(x, y, px(THUMB_DIAMETER / 2f), paint);
        canvas.save();
        canvas.rotate(labelRotation, x, y);
        paint.setColor(interaction.thumbInk);
        drawGlyph(canvas, spec.thumbGlyph, x, y, px(THUMB_ICON_SIZE));
        canvas.restore();
    }

    private void drawGlyph(Canvas canvas, String glyph, float x, float y, float size) {
        glyph = WinFonts.glyph(WinFonts.CAM, glyph);
        paint.setTypeface(WinFonts.CAM.get(getContext()));
        paint.setTextSize(size);
        paint.getTextBounds(glyph, 0, glyph.length(), inkBounds);
        float xAdjustment = paint.measureText(glyph) / 2f - inkBounds.exactCenterX();
        canvas.drawText(glyph, x + xAdjustment, y - inkBounds.exactCenterY(), paint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!canInteract()) {
                return false;
            }
            float x = event.getX();
            float y = event.getY();
            boolean onThumb = isOnThumb(x, y);
            if (!onThumb && !isOnRing(x, y)) {
                return false;
            }
            dragPointer = event.getPointerId(0);
            lastTouchAngle = touchAngle(x, y);
            dragAngle = onThumb ? state.indexToAngle(selectedIndex) : lastTouchAngle;
            setPressed(true);
            interceptByParent(false);
            selectFromDrag();
            return true;
        }
        if (dragPointer == NO_POINTER) {
            return false;
        }
        if (action == MotionEvent.ACTION_CANCEL) {
            finishDrag(false);
            return true;
        }

        int index = event.findPointerIndex(dragPointer);
        if (index < 0) {
            finishDrag(false);
        } else if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_UP
                || (action == MotionEvent.ACTION_POINTER_UP && event.getActionIndex() == index)) {
            float angle = touchAngle(event.getX(index), event.getY(index));
            dragAngle += wrapAngle(angle - lastTouchAngle);
            lastTouchAngle = angle;
            selectFromDrag();
            if (action != MotionEvent.ACTION_MOVE) {
                finishDrag(true);
                if (action == MotionEvent.ACTION_UP) {
                    performClick();
                }
            }
        }
        return true;
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override
    public boolean onHoverEvent(MotionEvent event) {
        boolean wasOver = isHovered();
        boolean over = canInteract() && event.getActionMasked() != MotionEvent.ACTION_HOVER_EXIT
                && isOnThumb(event.getX(), event.getY());
        setHovered(over);
        return over || wasOver;
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        if (!enabled) {
            finishDrag(false);
            setHovered(false);
        }
        invalidate();
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }

    @Override
    protected void onDetachedFromWindow() {
        finishDrag(false);
        cancelVisibilityAnimation();
        settleLabel();
        hideTitle();
        if (orientationAnimator != null) {
            orientationAnimator.cancel();
            orientationAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    private boolean canInteract() {
        return isEnabled() && getVisibility() == VISIBLE && dialOpacity > 0f;
    }

    private boolean isOnThumb(float x, float y) {
        float angle = state.indexToAngle(selectedIndex) + ringRotation;
        float thumbX = centreX + xOffset(px(THUMB_ORBIT_RADIUS), angle);
        float thumbY = centreY + yOffset(px(THUMB_ORBIT_RADIUS), angle);
        float half = px(THUMB_HIT_SIZE / 2f);
        return Math.abs(x - thumbX) <= half && Math.abs(y - thumbY) <= half;
    }

    private boolean isOnRing(float x, float y) {
        float angle = touchAngle(x, y);
        double radius = Math.hypot(x - centreX, y - centreY);
        return angle >= RING_START_ANGLE && angle <= RING_END_ANGLE
                && radius >= px(ACCENT_RADIUS - GRABBER_THICKNESS / 2f)
                && radius <= px(BACKGROUND_OUTER_RADIUS);
    }

    private float touchAngle(float x, float y) {
        return wrapAngle(angleFromPoint(x, y, centreX, centreY) - ringRotation);
    }

    private void selectFromDrag() {
        int next = state.angleToIndex(dragAngle);
        if (next == selectedIndex) {
            return;
        }
        ProDialSpec.Value previousLabel = spec.values.get(selectedIndex);
        ProDialSpec.Value nextLabel = spec.values.get(next);
        float direction = next > selectedIndex ? 1f : -1f;
        selectedIndex = next;
        if (!previousLabel.label.equals(nextLabel.label)) {
            animateLabel(previousLabel, direction);
        }
        updateDescription();
        invalidate();
        if (listener != null) {
            listener.onValueChanged(next);
        }
    }

    // review 23.11 #6: Only a pointer release commits a drag.
    private void finishDrag(boolean commit) {
        if (dragPointer == NO_POINTER) {
            return;
        }
        dragPointer = NO_POINTER;
        setPressed(false);
        interceptByParent(true);
        if (listener != null) {
            if (commit) {
                listener.onDragEnd();
            } else {
                listener.onDragCancel();
            }
        }
    }

    private void interceptByParent(boolean allow) {
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(!allow);
        }
    }

    private void updateDescription() {
        setContentDescription(getContext().getString(spec.titleResId) + ", "
                + spec.values.get(selectedIndex).description);
    }

    private void animateLabel(ProDialSpec.Value previousLabel, float direction) {
        settleLabel();
        outgoingLabel = previousLabel;
        labelDirection = direction;
        labelProgress = 0f;
        labelAnimator = fractionAnimator(VALUE_TRANSITION_MS);
        labelAnimator.addUpdateListener(value -> {
            labelProgress = (float) value.getAnimatedValue();
            if (labelProgress == 1f) {
                outgoingLabel = null;
            }
            invalidate();
        });
        labelAnimator.start();
    }

    private void settleLabel() {
        if (labelAnimator != null) {
            labelAnimator.cancel();
            labelAnimator = null;
        }
        outgoingLabel = null;
        labelProgress = 1f;
    }

    private void showTitle() {
        hideTitle();
        titleAnimator = ValueAnimator.ofInt(0, TITLE_FADE_OUT_START_MS + TITLE_FADE_MS);
        titleAnimator.setInterpolator(new LinearInterpolator());
        titleAnimator.setDuration(TITLE_FADE_OUT_START_MS + TITLE_FADE_MS);
        titleAnimator.addUpdateListener(value -> {
            int ms = (int) value.getAnimatedValue();
            titleOpacity = Math.min(1f, Math.min(ms, TITLE_FADE_OUT_START_MS + TITLE_FADE_MS - ms)
                    / (float) TITLE_FADE_MS);
            invalidate();
        });
        titleAnimator.start();
    }

    private void hideTitle() {
        if (titleAnimator != null) {
            titleAnimator.cancel();
            titleAnimator = null;
        }
        titleOpacity = 0f;
        invalidate();
    }

    private void cancelVisibilityAnimation() {
        if (visibilityAnimator != null) {
            ValueAnimator previous = visibilityAnimator;
            visibilityAnimator = null;
            previous.cancel();
        }
    }

    private static ValueAnimator fractionAnimator(int durationMs) {
        ValueAnimator animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(durationMs);
        animator.setInterpolator(new LinearInterpolator());
        return animator;
    }

    private float px(float epx) {
        return epx * pxPerEpx;
    }
}
