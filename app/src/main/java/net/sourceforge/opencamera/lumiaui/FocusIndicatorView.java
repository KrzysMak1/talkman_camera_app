// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import net.sourceforge.opencamera.lumiaui.FocusIndicatorState.State;

import static net.sourceforge.opencamera.lumiaui.FocusIndicatorState.*;

/** Passive overlay. Lay it over the preview to display focus at any point in the preview. */
public final class FocusIndicatorView extends View {
    private static final int ACCENT = 0xFF3E65FF; // wp_ss_20261124_0042

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private State state = State.HIDDEN;
    private long shownAt;
    private long searchAt;
    private long timerDeadline;
    private float timerX, timerY;
    private boolean timerShowsLock;
    private long timerDurationMs;
    private float x;
    private float y;
    private boolean hasPoint;
    private float pixelsPerEpx;

    public FocusIndicatorView(Context context) {
        this(context, null);
    }

    public FocusIndicatorView(Context context, AttributeSet attrs) {
        super(context, attrs);
        paint.setStyle(Paint.Style.STROKE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(INVISIBLE);
    }

    /** Shows searching at a point expressed in local view pixels. */
    public void show(float x, float y) {
        this.x = x;
        this.y = y;
        hasPoint = true;
        shownAt = searchAt = SystemClock.uptimeMillis();
        state = State.SEARCHING;
        setVisibility(VISIBLE);
        invalidate();
    }

    public void setState(State state) {
        if (state == State.HIDDEN) {
            hide();
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (state != this.state) {
            shownAt = now;
        }
        if (state == State.SEARCHING && this.state != State.SEARCHING) {
            searchAt = now;
        }
        this.state = state;
        setVisibility(VISIBLE);
        invalidate();
    }

    public void startTimer(float x, float y, long deadline, long durationMs, boolean showLock) {
        timerX = x;
        timerY = y;
        timerDeadline = deadline;
        timerDurationMs = durationMs;
        timerShowsLock = showLock;
        setVisibility(VISIBLE);
        invalidate();
    }

    public void cancelTimer() {
        timerDurationMs = 0;
        setVisibility(state == State.HIDDEN ? INVISIBLE : VISIBLE);
        invalidate();
    }

    public void hide() {
        state = State.HIDDEN;
        cancelTimer();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        pixelsPerEpx = Epx.px(getContext(), 1f);
        int size = (int) Math.ceil(OUTER_SIZE * pixelsPerEpx);
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = SystemClock.uptimeMillis();
        if (timerDurationMs > 0) {
            if (timerShowsLock) {
                drawFocus(canvas, timerX, timerY, now);
            }
            setStroke(timerX, timerY, ARC_SIZE, ARC_STROKE, ARC_TRACK_COLOR, 1f);
            canvas.drawOval(bounds, paint);
            float sweep = timerAngleAt(now - timerDeadline + timerDurationMs, timerDurationMs);
            if (sweep > 0f) {
                paint.setColor(ACCENT);
                canvas.drawArc(bounds, ARC_START_ANGLE, sweep, false, paint);
                postInvalidateOnAnimation();
            }
        } else if (state != State.HIDDEN) {
            drawFocus(canvas, hasPoint ? x : getWidth() / 2f, hasPoint ? y : getHeight() / 2f, now);
        }
    }

    private void drawFocus(Canvas canvas, float cx, float cy, long now) {
        long showElapsed = now - shownAt;
        if (showOuter(state)) {
            float outerSize = outerSizeAt(showElapsed);
            float outerAlpha = outerOpacityAt(showElapsed);
            setStroke(cx, cy, outerSize - 2f * SHADOW_MARGIN, SHADOW_STROKE,
                    Color.BLACK, outerAlpha * SHADOW_OPACITY);
            canvas.drawOval(bounds, paint);
            setStroke(cx, cy, outerSize, OUTER_STROKE, Color.WHITE, outerAlpha);
            canvas.drawOval(bounds, paint);
        }

        // InnerCircle stays visible when focus locks. Only searching pulses its opacity.
        setStroke(cx, cy, INNER_SIZE, INNER_STROKE, Color.WHITE, innerOpacityAt(state, showElapsed, now - searchAt));
        float radius = (INNER_RADIUS - INNER_STROKE / 2f) * pixelsPerEpx;
        canvas.drawRoundRect(bounds, radius, radius, paint);

        if (showElapsed < SHOW_SIZE_MS) {
            postInvalidateOnAnimation();
        } else if (state == State.SEARCHING) {
            long untilPulse = SEARCH_DELAY_MS - (now - searchAt);
            if (untilPulse > 0) {
                postInvalidateDelayed(untilPulse);
            } else {
                postInvalidateOnAnimation();
            }
        }
    }

    private void setStroke(float cx, float cy, float size, float stroke, int color, float opacity) {
        float radius = (size - stroke) * pixelsPerEpx / 2f;
        bounds.set(cx - radius, cy - radius, cx + radius, cy + radius);
        paint.setStrokeWidth(stroke * pixelsPerEpx);
        paint.setColor(color);
        paint.setAlpha(Math.round(Color.alpha(color) * opacity));
    }
}
