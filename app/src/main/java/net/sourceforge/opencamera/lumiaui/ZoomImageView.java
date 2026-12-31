// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewParent;

/** One page of the viewer: a fit-centred bitmap with pinch and double-tap zoom. While zoomed it pans;
 *  at an edge the pager takes the swipe over. */
public final class ZoomImageView extends View {
    public interface Listener {
        void onTap();
        /** The user zoomed past the fit size; a sharper bitmap may be supplied. */
        void onZoomed();
    }

    private static final float MAX_ZOOM = 5f;
    private static final float DOUBLE_TAP_ZOOM = 2.5f;

    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix matrix = new Matrix();
    private final GestureDetector gestures;
    private final ScaleGestureDetector scaling;
    private Bitmap bitmap;
    private Listener listener;
    private boolean zoomable = true;
    private float zoom = 1f;
    private float x, y;

    public ZoomImageView(Context context) {
        super(context);
        setClickable(true);
        gestures = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                performClick();
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                if (!zoomable || bitmap == null) return false;
                if (zoom > 1.01f) resetZoom();
                else zoomTo(DOUBLE_TAP_ZOOM, e.getX(), e.getY());
                return true;
            }

            @Override public boolean onScroll(MotionEvent from, MotionEvent to, float dx, float dy) {
                if (zoom <= 1f || scaling.isInProgress()) return false;
                x -= dx;
                y -= dy;
                apply();
                return true;
            }
        });
        scaling = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector detector) {
                zoomTo(zoom * detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                return true;
            }
        });
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void setZoomable(boolean zoomable) {
        this.zoomable = zoomable;
        if (!zoomable) resetZoom();
    }

    public boolean isZoomed() {
        return zoom > 1.01f;
    }

    public boolean hasBitmap() {
        return bitmap != null;
    }

    /** Replaces the picture; a sharper copy of the same picture keeps the current zoom. */
    public void setBitmap(Bitmap next, boolean keepZoom) {
        bitmap = next;
        if (!keepZoom) {
            zoom = 1f;
            x = y = 0;
        }
        apply();
    }

    public void resetZoom() {
        zoom = 1f;
        apply();
    }

    private float fit() {
        return Math.min((float) getWidth() / bitmap.getWidth(), (float) getHeight() / bitmap.getHeight());
    }

    private void zoomTo(float target, float focusX, float focusY) {
        if (!zoomable || bitmap == null) return;
        float next = ViewerModel.clampZoom(target, MAX_ZOOM);
        float ratio = next / zoom;
        x = focusX - (focusX - x) * ratio;
        y = focusY - (focusY - y) * ratio;
        boolean started = zoom <= 1.01f && next > 1.01f;
        zoom = next;
        apply();
        if (started && listener != null) listener.onZoomed();
    }

    private void apply() {
        if (bitmap != null && getWidth() > 0 && getHeight() > 0) {
            float scale = fit() * zoom;
            x = ViewerModel.clampOffset(x, bitmap.getWidth() * scale, getWidth());
            y = ViewerModel.clampOffset(y, bitmap.getHeight() * scale, getHeight());
            matrix.setScale(scale, scale);
            matrix.postTranslate(x, y);
        }
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        zoom = 1f;
        apply();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (bitmap != null && !bitmap.isRecycled()) canvas.drawBitmap(bitmap, matrix, paint);
    }

    @Override public boolean canScrollHorizontally(int direction) {
        return bitmap != null && isZoomed()
                && ViewerModel.canPan(x, bitmap.getWidth() * fit() * zoom, getWidth(), direction);
    }

    @Override public boolean performClick() {
        super.performClick();
        if (listener != null) listener.onTap();
        return true;
    }

    @SuppressLint("ClickableViewAccessibility") // taps go through performClick from the gesture detector
    @Override public boolean onTouchEvent(MotionEvent event) {
        ViewParent parent = getParent();
        if (zoomable && event.getPointerCount() > 1 && parent != null) parent.requestDisallowInterceptTouchEvent(true);
        scaling.onTouchEvent(event);
        gestures.onTouchEvent(event);
        return true;
    }
}
