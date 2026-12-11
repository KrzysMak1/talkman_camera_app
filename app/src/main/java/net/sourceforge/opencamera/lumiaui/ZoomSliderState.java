// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** ZoomSlider.xaml geometry in epx, value mapping and opacity animation. */
public final class ZoomSliderState {
    public static final float ROOT_MARGIN = 8f; // ZoomSlider.xaml ZoomRoot.Margin
    public static final float SLIDER_MARGIN = 8f; // ZoomSlider.xaml ZoomHandle.Margin
    public static final float SLIDER_LENGTH = 180f; // ZoomSlider.xaml ZoomHandle.Width
    public static final float SLIDER_THICKNESS = 40f; // ZoomSlider.xaml ZoomHandle.Height
    public static final float BUTTON_SIZE = 36f; // ZoomButton.xaml RootGrid.Width/Height
    public static final float BUTTON_FACE = 24f; // ZoomButton.xaml ContentGrid.Width/Height
    public static final float BUTTON_RADIUS = 12f; // ZoomButton.xaml ContentGrid.CornerRadius
    private static final int IDLE_HOLD_MS = 2000; // Existing hold time after interaction ends.
    public static final int FADE_MS = 300; // ZoomSlider.xaml ShowAnimation/HideAnimation.Duration
    public static final float GLYPH_SIZE = 15f; // wp_ss_20261124_0041
    public static final float TRACK_AXIS_OFFSET = 1f; // wp_ss_20261124_0041, vertical track x=21 vs buttons x=20
    public static final float TRACK_STROKE = 2f; // wp_ss_20261124_0041
    public static final int TRACK_COLOR = 0x66FFFFFF; // wp_ss_20261124_0041, unfilled track
    public static final float THUMB_LENGTH = 8f; // wp_ss_20261124_0041
    public static final float THUMB_WIDTH = 24f; // wp_ss_20261124_0041
    public static final float THUMB_RADIUS = 4f; // wp_ss_20261124_0041
    public static final int THUMB_COLOR = 0xFF3E65FF; // wp_ss_20261124_0041, thumb and filled track
    public static final float STEP_FRACTION = 0.1f; // Requested +/- step, 10% of the zoom range

    private float min = 1f;
    private float max = 1f;
    private float zoom = 1f;

    public void setRange(float min, float max) {
        if (!Float.isFinite(min) || !Float.isFinite(max) || min > max) {
            throw new IllegalArgumentException("Zoom range must have finite, ordered bounds");
        }
        this.min = min;
        this.max = max;
        setZoom(zoom);
    }

    public void setZoom(float zoom) {
        if (Float.isNaN(zoom)) {
            throw new IllegalArgumentException("Zoom cannot be NaN");
        }
        this.zoom = Math.max(min, Math.min(max, zoom));
    }

    public float getZoom() {
        return zoom;
    }

    public float fraction() {
        return min == max ? 0f : (float) ((zoom - (double) min) / (max - (double) min));
    }

    public float zoomAt(float fraction) {
        double position = unit(fraction);
        return (float) (min * (1.0 - position) + max * position);
    }

    public float steppedZoom(boolean increase) {
        double step = (max - (double) min) * STEP_FRACTION;
        double target = zoom + (increase ? step : -step);
        return (float) Math.max(min, Math.min(max, target));
    }

    public static float fractionAt(float position, float minEnd, float maxEnd) {
        return minEnd == maxEnd ? 0f : unit((position - minEnd) / (maxEnd - minEnd));
    }

    static boolean shouldHide(boolean interacting, long idleMs) {
        return !interacting && idleMs >= IDLE_HOLD_MS;
    }

    public static float opacityAt(float from, boolean show, long elapsedMs) {
        float progress = unit((float) elapsedMs / FADE_MS);
        return from + ((show ? 1f : 0f) - from) * progress;
    }

    private static float unit(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
