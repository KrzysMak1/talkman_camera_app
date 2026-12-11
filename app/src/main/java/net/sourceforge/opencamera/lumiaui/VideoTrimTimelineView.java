// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;

import net.sourceforge.opencamera.R;

/** VideoTrimPage.xaml track with independently focusable trim and seek knobs. */
final class VideoTrimTimelineView extends FrameLayout {
    static final int BAR_BACKGROUND = 0xFF202020; // Dark fallback for AppBarBackgroundThemeBrush.
    static final float HEIGHT = 70; // VideoTrimPage.xaml TouchPressCapturer.Height.
    private static final float TRACK_HEIGHT = 3; // VideoTrimPage.xaml Track, TrackFill and PlayedTrackFill.
    private static final int SELECTION = 0xFF707070; // Dark fallback for AppBarItemDisabledForegroundThemeBrush.
    private static final int ACCENT = 0xFF3E65FF; // Lumia port accent for focused/dragged controls.
    private static final float TRIM_SIZE = 30; // VideoTrimPage.xaml LeftKnobGeometry and RightKnobGeometry.
    private static final float SEEK_SIZE = 40; // VideoTrimPage.xaml SeekKnobGeometry.
    private static final float SEEK_TOP = 30; // VideoTrimPage.xaml SeekKnobTransform.TranslateY.
    private static final float TRIM_STROKE = 4; // TrimKnobButton.xaml Ellipse.StrokeThickness.
    private static final float SEEK_STROKE = 2; // SeekKnobButton.xaml Ellipse.StrokeThickness.
    private static final float ARROW_HALF_WIDTH = 4; // SeekKnobButton.xaml Path.Data width 8.
    private static final float ARROW_HEIGHT = 6; // SeekKnobButton.xaml Path.Data height 6.
    private static final long KEY_STEP_US = 100_000; // Android keyboard/accessibility adjustment step.

    private enum Handle { START, END, SEEK }

    interface Listener {
        void onScrub(long positionUs);
    }

    private final boolean remainingScreens;
    private int activePointer = MotionEvent.INVALID_POINTER_ID;
    private final Path seekArrow = new Path();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float edge;
    private final Knob start;
    private final Knob end;
    private final Knob seek;
    private final Listener listener;
    private VideoTrimModel model;
    private Knob active;
    private float grabOffset;

    VideoTrimTimelineView(Context context, boolean remainingScreens, Listener listener) {
        super(context);
        this.listener = listener;
        this.remainingScreens = remainingScreens;
        setWillNotDraw(false);
        edge = px(SEEK_SIZE / 2);
        start = addKnob(Handle.START, R.string.win_WindowsCameraAccessibilityTrimStart);
        end = addKnob(Handle.END, R.string.win_WindowsCameraAccessibilityTrimEnd);
        seek = addKnob(Handle.SEEK, R.string.win_WindowsCameraAccessibilityTrimSeek);
    }

    void setModel(VideoTrimModel model) {
        this.model = model;
        refresh();
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        start.setEnabled(enabled);
        end.setEnabled(enabled);
        seek.setEnabled(enabled);
        if (!enabled) {
            releaseKnob();
        }
    }

    void refresh() {
        if (model != null) {
            start.setTranslationX(center(model.startUs()) - px(TRIM_SIZE) / 2);
            end.setTranslationX(center(model.endUs()) - px(TRIM_SIZE) / 2);
            seek.setTranslationX(center(model.seekUs()) - px(SEEK_SIZE) / 2);
        }
        invalidate();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        refresh();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (model == null || trackWidth() == 0) {
            return;
        }
        line(canvas, edge, getWidth() - edge, Color.BLACK); // ApplicationPageBackgroundThemeBrush.
        float left = center(model.startUs());
        line(canvas, left, center(model.endUs()), SELECTION);
        float seekX = center(model.seekUs());
        line(canvas, left, seekX, WinPalette.GLYPH); // AppBarItemForegroundThemeBrush.
        if (remainingScreens) {
            float top = px(SEEK_TOP);
            float half = px(ARROW_HALF_WIDTH);
            seekArrow.rewind();
            seekArrow.moveTo(seekX - half, top);
            seekArrow.lineTo(seekX + half, top);
            seekArrow.lineTo(seekX, top - px(ARROW_HEIGHT));
            seekArrow.close();
            paint.setColor(seek.isPressed() || seek.isFocused() ? ACCENT : WinPalette.GLYPH);
            canvas.drawPath(seekArrow, paint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled() || model == null || trackWidth() == 0) {
            return false;
        }
        if (remainingScreens && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            activePointer = event.getPointerId(0);
        }
        int index = remainingScreens ? event.findPointerIndex(activePointer) : 0;
        if (index < 0) return true;
        float x = event.getX(index);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                float startDistance = Math.abs(x - center(model.startUs()));
                float endDistance = Math.abs(x - center(model.endUs()));
                boolean trim = WindowsScreensState.useTrimHandle(event.getY(index), px(SEEK_TOP),
                        Math.min(startDistance, endDistance), px(TRIM_SIZE / 2));
                active = trim ? (startDistance <= endDistance ? start : end) : seek;
                grabOffset = trim ? x - center(active.timeUs()) : 0;
                active.setPressed(true);
                getParent().requestDisallowInterceptTouchEvent(true);
                move(active.handle, model.timeAt(x - grabOffset - edge, trackWidth()));
                return true;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                if (active != null) {
                    move(active.handle, model.timeAt(x - grabOffset - edge, trackWidth()));
                }
                if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                    releaseKnob();
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (remainingScreens && active != null && event.getActionIndex() == index) {
                    move(active.handle, model.timeAt(x - grabOffset - edge, trackWidth()));
                    releaseKnob();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                releaseKnob();
                return true;
            default:
                return true;
        }
    }

    private void move(Handle handle, long timeUs) {
        switch (handle) {
            case START:
                model.setStartUs(timeUs);
                model.setSeekUs(model.startUs());
                break;
            case END:
                model.setEndUs(timeUs);
                model.setSeekUs(model.endUs());
                break;
            case SEEK:
                model.setSeekUs(timeUs);
                break;
        }
        refresh();
        listener.onScrub(model.seekUs());
    }

    private void releaseKnob() {
        activePointer = MotionEvent.INVALID_POINTER_ID;
        if (active != null) {
            active.setPressed(false);
            active = null;
            if (remainingScreens) getParent().requestDisallowInterceptTouchEvent(false);
        }
    }

    private Knob addKnob(Handle handle, int label) {
        boolean cursor = handle == Handle.SEEK;
        int size = Math.round(px(cursor ? SEEK_SIZE : TRIM_SIZE));
        LayoutParams params = new LayoutParams(size, size, Gravity.TOP | Gravity.LEFT);
        params.topMargin = cursor ? Math.round(px(SEEK_TOP)) : 0;
        Knob knob = new Knob(handle, label);
        addView(knob, params);
        return knob;
    }

    private float center(long timeUs) {
        return edge + model.positionAt(timeUs, trackWidth());
    }

    private float trackWidth() {
        return WindowsScreensState.trimTrackWidth(getWidth(), edge);
    }

    private void line(Canvas canvas, float start, float end, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        float middle = px(TRIM_SIZE / 2);
        float half = px(TRACK_HEIGHT / 2);
        canvas.drawRect(start, middle - half, end, middle + half, paint);
    }

    private float px(float epx) {
        return Epx.px(getContext(), epx);
    }

    private final class Knob extends View {
        final Handle handle;
        private final Path arrow = new Path();

        Knob(Handle handle, int label) {
            super(VideoTrimTimelineView.this.getContext());
            this.handle = handle;
            setContentDescription(getContext().getText(label));
            setFocusable(true);
        }

        long timeUs() {
            switch (handle) {
                case START: return model.startUs();
                case END: return model.endUs();
                default: return model.seekUs();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            boolean cursor = handle == Handle.SEEK;
            boolean highlighted = isPressed() || isFocused();
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            float stroke = px(cursor ? SEEK_STROKE : TRIM_STROKE);
            float radius = Math.min(x, y) - stroke / 2;
            if (!cursor) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(highlighted ? ACCENT : WinPalette.GLYPH);
                canvas.drawCircle(x, y, radius, paint);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(cursor ? (highlighted ? ACCENT : WinPalette.GLYPH) : BAR_BACKGROUND);
            canvas.drawCircle(x, y, radius, paint);
            if (cursor && !remainingScreens) {
                paint.setStyle(Paint.Style.FILL);
                arrow.rewind();
                arrow.moveTo(x - px(ARROW_HALF_WIDTH), px(ARROW_HEIGHT));
                arrow.lineTo(x + px(ARROW_HALF_WIDTH), px(ARROW_HEIGHT));
                arrow.lineTo(x, 0);
                arrow.close();
                canvas.drawPath(arrow, paint);
            }
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
            if (remainingScreens) VideoTrimTimelineView.this.invalidate();
        }

        @Override
        public boolean onKeyDown(int keyCode, KeyEvent event) {
            if (model != null && isEnabled()
                    && (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                adjust(keyCode == KeyEvent.KEYCODE_DPAD_RIGHT);
                return true;
            }
            return super.onKeyDown(keyCode, event);
        }

        @Override
        @SuppressWarnings("deprecation") // RangeInfo.obtain is required below API 30.
        public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setClassName("android.widget.SeekBar");
            if (model != null && isEnabled()) {
                info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                        AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT, 0,
                        model.durationUs() / 1_000_000f, timeUs() / 1_000_000f));
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            }
        }

        @Override
        public boolean performAccessibilityAction(int action, Bundle args) {
            if (model != null && isEnabled() && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                adjust(action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                return true;
            }
            return super.performAccessibilityAction(action, args);
        }

        private void adjust(boolean forward) {
            move(handle, timeUs() + (forward ? KEY_STEP_US : -KEY_STEP_US));
            sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_SELECTED);
        }
    }
}
