// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** FocusIndicator.xaml geometry in epx and animation tracks in milliseconds. */
public final class FocusIndicatorState {
    public enum State { HIDDEN, SEARCHING, FOCUSED, FAILED }

    public static final float OUTER_SIZE = 101f; // OuterCircle.Width/Height
    public static final float OUTER_START_SIZE = 53f; // LockedAnimationStoryboard.Width/Height.From
    public static final float OUTER_STROKE = 2f; // OuterCircle white Ellipse.StrokeThickness
    public static final float SHADOW_MARGIN = 2f; // OuterCircle black Ellipse.Margin
    public static final float SHADOW_STROKE = 1f; // OuterCircle black Ellipse.StrokeThickness
    public static final float SHADOW_OPACITY = 0.1f; // OuterCircle black Ellipse.Opacity
    public static final float INNER_SIZE = 12f; // InnerCircle.Width/Height
    public static final float INNER_RADIUS = 3f; // InnerCircle.RadiusX/RadiusY
    public static final float INNER_STROKE = 1f; // InnerCircle.StrokeThickness
    public static final float ARC_SIZE = 97f; // ArcContainer.Width/Height
    public static final float ARC_STROKE = 7f; // wp_ss_20261124_0042
    public static final float ARC_START_ANGLE = 0f; // wp_ss_20261124_0042, 3 o'clock on Canvas
    public static final int ARC_TRACK_COLOR = 0x4D000000; // wp_ss_20261124_0042
    public static final int SHOW_FADE_MS = 50; // LockedAnimationStoryboard.Opacity.Duration
    public static final int SHOW_SIZE_MS = 150; // LockedAnimationStoryboard.Width/Height.Duration
    public static final int SEARCH_DELAY_MS = 1500; // SearchAnimationStoryboard.BeginTime
    public static final int SEARCH_PULSE_MS = 100; // SearchAnimationStoryboard.Opacity.Duration
    private static final float SEARCH_DIM_OPACITY = 0.1f; // SearchAnimationStoryboard.Opacity.To
    private static final float ARC_START_SWEEP = 359.99f; // CaptureAnimation.From
    private static final double EXPONENT = 2.0; // ExponentialEase default, as in CurvedSliderState

    private FocusIndicatorState() {}

    public static float outerOpacityAt(long elapsedMs) {
        return progress(elapsedMs, SHOW_FADE_MS);
    }

    public static float outerSizeAt(long elapsedMs) {
        float eased = 1f - exponentialIn(1f - progress(elapsedMs, SHOW_SIZE_MS));
        return OUTER_START_SIZE + (OUTER_SIZE - OUTER_START_SIZE) * eased;
    }

    static boolean showOuter(State state) {
        return state == State.FOCUSED;
    }

    static boolean holdAfterResult(State state, boolean hasFocusArea) {
        return showOuter(state) && hasFocusArea;
    }

    static boolean showCountdownLock(boolean hasFocusArea, boolean recentSuccess,
                                     State displayedState, boolean samePoint) {
        return hasFocusArea && (recentSuccess || (samePoint && displayedState == State.FOCUSED));
    }

    static float innerOpacityAt(State state, long showElapsed, long searchElapsed) {
        if (state == State.SEARCHING) {
            return searchElapsed < SEARCH_DELAY_MS ? 0f : searchOpacityAt(searchElapsed);
        }
        return state == State.HIDDEN ? 0f : outerOpacityAt(showElapsed);
    }

    public static float searchOpacityAt(long elapsedMs) {
        if (elapsedMs <= SEARCH_DELAY_MS) {
            return 1f;
        }
        int cycleMs = SEARCH_PULSE_MS * 2;
        long phaseMs = (elapsedMs - SEARCH_DELAY_MS) % cycleMs;
        long dimmingMs = Math.min(phaseMs, cycleMs - phaseMs);
        float eased = exponentialIn(progress(dimmingMs, SEARCH_PULSE_MS));
        return SEARCH_DIM_OPACITY + (1f - SEARCH_DIM_OPACITY) * (1f - eased);
    }

    public static float timerAngleAt(long elapsedMs, long durationMs) {
        return durationMs <= 0 ? 0f : ARC_START_SWEEP * (1f - progress(elapsedMs, durationMs));
    }

    private static float progress(long elapsedMs, long durationMs) {
        return (float) ((double) Math.max(0, Math.min(elapsedMs, durationMs)) / durationMs);
    }

    private static float exponentialIn(float fraction) {
        return (float) (Math.expm1(EXPONENT * fraction) / Math.expm1(EXPONENT));
    }
}
