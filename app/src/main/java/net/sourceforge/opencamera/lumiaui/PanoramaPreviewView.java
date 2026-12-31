// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import net.sourceforge.opencamera.GyroSensor;
import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyApplicationInterface;
import net.sourceforge.opencamera.R;

/** The PanoramaPreviewSlot in CameraPage.xaml. */
final class PanoramaPreviewView extends View {
    enum State { HIDDEN, READY, CAPTURING }

    private final MainActivity activity;
    private final boolean remainingScreens;
    private final GuidanceLine panLine = new GuidanceLine();
    private final GuidanceLine tiltLine = new GuidanceLine();
    private State state = State.HIDDEN;
    private long transitionStarted;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Point display = new Point();
    private final int[] screenLocation = new int[2];
    private final Rect arrowBounds = new Rect();
    private final RectF frameBounds = new RectF();

    PanoramaPreviewView(MainActivity activity, boolean remainingScreens) {
        super(activity);
        this.activity = activity;
        this.remainingScreens = remainingScreens;
        setVisibility(GONE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    boolean isCapturing() {
        return state == State.CAPTURING;
    }

    void setState(State next) {
        if (state == next) return;
        long now = SystemClock.uptimeMillis();
        transitionStarted = next == State.READY && state == State.HIDDEN
                ? now - PanoramaGuidanceState.PLACEHOLDER_DURATION_MS : now;
        state = next;
        panLine.reset();
        tiltLine.reset();
        setVisibility(next == State.HIDDEN ? GONE : VISIBLE);
        if (next != State.HIDDEN) {
            updateDisplaySize();
            invalidate();
        }
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        updateDisplaySize();
    }

    @SuppressWarnings("deprecation")
    private void updateDisplaySize() {
        activity.getWindowManager().getDefaultDisplay().getRealSize(display);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        MyApplicationInterface app = activity.getApplicationInterface();
        GyroSensor gyro = app.getGyroSensor();
        if (state == State.HIDDEN || display.x == 0 || display.y == 0) return;
        boolean capturing = state == State.CAPTURING;
        long elapsed = SystemClock.uptimeMillis() - transitionStarted;

        // Like the rail and timer ring, use the full physical display including the navigation area.
        getLocationOnScreen(screenLocation);
        float scale = Epx.px(Math.min(display.x, display.y), 1f);
        float right = display.x / scale;
        float centerX = right / 2f;
        float centerY = display.y / (2f * scale);
        float top = PanoramaGuidanceState.bandTop(centerY);
        float bottom = PanoramaGuidanceState.bandBottom(centerY);
        float pitch = capturing ? app.getWindowsPanoramaPitchError() : 0f;

        canvas.save();
        canvas.translate(-screenLocation[0], -screenLocation[1]);
        canvas.scale(scale, scale);

        paint.setColor(capturing ? PanoramaGuidanceState.BAND_COLOR : PanoramaGuidanceState.READY_BAND_COLOR);
        canvas.drawRect(0f, top, right, bottom, paint);
        canvas.save();
        canvas.clipRect(0f, top, right, bottom);
        if (capturing) {
            paint.setColor(PanoramaGuidanceState.WHITE);
            paint.setAlpha(Math.round(255 * PanoramaGuidanceState.frameOpacity(elapsed)));
            float x = 0f;
            for (Bitmap frame : app.getWindowsPanoramaFrames()) {
                float width = PanoramaGuidanceState.BAND_HEIGHT * frame.getWidth() / frame.getHeight();
                frameBounds.set(x, top, x + width, bottom);
                canvas.drawBitmap(frame, null, frameBounds, paint);
                x += width;
                if (x >= right) break;
            }
        }
        drawPlaceholder(canvas, top, bottom, PanoramaGuidanceState.placeholderOpacity(capturing, elapsed));
        paint.setColor(PanoramaGuidanceState.GUIDE_COLOR);
        paint.setStrokeWidth(PanoramaGuidanceState.GUIDE_STROKE);
        canvas.drawLine(0f, centerY, right, centerY, paint);

        paint.setColor(PanoramaGuidanceState.WHITE);
        paint.setTypeface(WinFonts.MDL2.get(getContext()));
        paint.setTextSize(PanoramaGuidanceState.ARROW_EM);
        String arrow = WinFonts.glyph(WinFonts.MDL2, PanoramaGuidanceState.ARROW);
        paint.getTextBounds(arrow, 0, arrow.length(), arrowBounds);
        float arrowX = capturing ? PanoramaGuidanceState.arrowX(right, elapsed) : PanoramaGuidanceState.READY_ARROW_X;
        canvas.drawText(arrow, arrowX - arrowBounds.exactCenterX(),
                PanoramaGuidanceState.arrowY(centerY, pitch) - arrowBounds.exactCenterY(), paint);
        canvas.restore();

        if (!capturing) {
            canvas.restore();
            if (elapsed < PanoramaGuidanceState.PLACEHOLDER_DURATION_MS) postInvalidateOnAnimation();
            return;
        }
        if (elapsed < PanoramaGuidanceState.ARROW_DURATION_MS) postInvalidateOnAnimation();

        paint.setTypeface(WinFonts.REGULAR.get(getContext()));
        paint.setTextSize(PanoramaGuidanceState.GUIDANCE_EM);
        PanoramaGuidanceState.Panning panning = PanoramaGuidanceState.panning(
                gyro.getRightwardAngularSpeed(), app.isWindowsPanoramaFrameRejected());
        int panningText = panning == PanoramaGuidanceState.Panning.SLOW_DOWN
                ? R.string.win_WindowsCameraPanoramaSlowDowWindowsCameraPanoramaSlowDown
                : panning == PanoramaGuidanceState.Panning.SLOWLY
                ? R.string.win_WindowsCameraPanoramaSlowlyRotateRight
                : R.string.win_WindowsCameraPanoramaContinueToRight;
        PanoramaGuidanceState.Tilt tilt = PanoramaGuidanceState.tilt(pitch, gyro.getTargetAngleTolerance());
        int tiltText = tilt == PanoramaGuidanceState.Tilt.NONE ? 0
                : tilt == PanoramaGuidanceState.Tilt.UP ? R.string.win_WindowsCameraPanoramaTiltUp
                : R.string.win_WindowsCameraPanoramaTiltDown;
        float upper = PanoramaGuidanceState.topBaseline(centerY);
        float lower = PanoramaGuidanceState.bottomBaseline(centerY);
        if (remainingScreens) {
            long now = SystemClock.uptimeMillis();
            panLine.draw(canvas, panningText, centerX, upper, now);
            tiltLine.draw(canvas, tiltText, centerX, lower, now);
        } else {
            drawGuidance(canvas, panningText, centerX, upper);
            if (tiltText != 0) drawGuidance(canvas, tiltText, centerX, lower);
        }
        canvas.restore();
    }

    private void drawPlaceholder(Canvas canvas, float top, float bottom, float opacity) {
        if (opacity <= 0f) return;
        float width = PanoramaGuidanceState.PLACEHOLDER_WIDTH;
        float halfStroke = PanoramaGuidanceState.PLACEHOLDER_STROKE / 2f;
        paint.setColor(PanoramaGuidanceState.PLACEHOLDER_COLOR);
        paint.setAlpha(Math.round(paint.getAlpha() * opacity));
        canvas.drawRect(0f, top, width, bottom, paint);
        paint.setColor(PanoramaGuidanceState.WHITE);
        paint.setAlpha(Math.round(255 * opacity));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(PanoramaGuidanceState.PLACEHOLDER_STROKE);
        canvas.drawRect(halfStroke, top + halfStroke, width - halfStroke, bottom - halfStroke, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private final class GuidanceLine {
        private int previous;
        private int current;
        private long changedAt;

        void reset() {
            previous = 0;
            current = 0;
        }

        void draw(Canvas canvas, int text, float x, float baseline, long now) {
            if (text != current) {
                previous = current;
                current = text;
                changedAt = now;
            }
            float fraction = WindowsScreensState.guidanceProgress(now - changedAt);
            if (previous != 0 && fraction < 1) {
                paint.setAlpha(Math.round(255 * (1 - fraction)));
                drawGuidance(canvas, previous, x, baseline);
            }
            if (current != 0) {
                paint.setAlpha(Math.round(255 * fraction));
                drawGuidance(canvas, current, x, baseline);
            }
            paint.setAlpha(255);
        }
    }

    private void drawGuidance(Canvas canvas, int resource, float centerX, float baseline) {
        String text = TextUtils.ellipsize(getResources().getText(resource), paint,
                PanoramaGuidanceState.GUIDANCE_WIDTH, TextUtils.TruncateAt.END).toString();
        canvas.drawText(text, centerX - paint.measureText(text) / 2f, baseline, paint);
    }
}
