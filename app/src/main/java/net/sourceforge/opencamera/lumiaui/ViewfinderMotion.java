// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Timing and geometry of the Windows viewfinder motion. Pure functions, no Android classes. */
final class ViewfinderMotion {
    /** ViewfinderButton.xaml / ZoomButton.xaml PulseStoryboard. */
    static final long PULSE_DELAY_MS = 300;
    static final long PULSE_MS = 510;
    private static final long PULSE_STEP_MS = 170;
    private static final float PULSE_HIGH = 1.2f;
    private static final float PULSE_LOW = 0.9f;

    /** ViewfinderButton.xaml Show/HideStoryboard. The distance is set in Windows code; 16 epx is
     *  estimated from blok3.mp4 @6.5 s. */
    static final long DOCK_MS = 300;
    static final float DOCK_SLIDE = 16f;

    /** DashboardButton.xaml / ZoomButton.xaml orientation storyboards. */
    static final long ROTATION_MS = 500;

    /** CaptureOverlay.xaml: black in 50 ms, out 50 ms. */
    static final long BLINK_HALF_MS = 50;

    /** PointerDownThemeAnimation values (WinJS pointerDown), matching blok3.mp4 @6.6 s. */
    static final float PRESS_SCALE = 0.975f;
    static final long PRESS_MS = 167;
    /** Tilt towards the touch point. Not in the XAML, chosen by eye. */
    static final float PRESS_TILT_DEGREES = 6f;

    /** blok12.mp4 @4.5 s: old preview leaves in 160 ms, new one arrives in 200 ms after a black gap. */
    static final long SLIDE_MS = 160;
    /** Never keep the preview off screen longer than this. */
    static final long SLIDE_TIMEOUT_MS = 3000;

    /** Sideways text: ink centre from the left edge, blok10.mp4, for -90 and +90 degrees. */
    static final float SIDEWAYS_CENTRE_CCW = 29f;
    static final float SIDEWAYS_CENTRE_CW = 20f;

    private ViewfinderMotion() {}

    /** XAML ExponentialEase with the default Exponent 2. */
    static float easeIn(float t) {
        return (float) (Math.expm1(2 * t) / Math.expm1(2));
    }

    static float easeOut(float t) {
        return 1f - easeIn(1f - t);
    }

    static float easeInOut(float t) {
        return t < 0.5f ? easeIn(t * 2f) / 2f : 1f - easeIn((1f - t) * 2f) / 2f;
    }

    /** Scale of a pulsing button, elapsed time counted after PULSE_DELAY_MS. */
    static float pulseScale(long elapsedMs) {
        if (elapsedMs <= 0 || elapsedMs >= PULSE_MS) return 1f;
        float t = (elapsedMs % PULSE_STEP_MS) / (float) PULSE_STEP_MS;
        if (elapsedMs < PULSE_STEP_MS) { // SineEase EaseOut
            return 1f + (PULSE_HIGH - 1f) * (float) Math.sin(t * Math.PI / 2);
        }
        if (elapsedMs < 2 * PULSE_STEP_MS) { // SineEase EaseInOut
            return PULSE_HIGH + (PULSE_LOW - PULSE_HIGH) * (float) (1 - Math.cos(t * Math.PI)) / 2f;
        }
        return PULSE_LOW + (1f - PULSE_LOW) * (float) (1 - Math.cos(t * Math.PI / 2)); // SineEase EaseIn
    }

    static boolean sideways(int rotation) {
        return Math.abs(rotation) == 90;
    }

    /**
     * Horizontal centre of a sideways text block, from the left edge. The line nearest the edge
     * stays at the measured centre, further lines grow towards the middle of the screen.
     *
     * @param inward extra distance towards the middle (paused label, guidance)
     */
    static float sidewaysCentre(int rotation, float blockHeight, float lineHeight, float inward) {
        float centre = rotation < 0 ? SIDEWAYS_CENTRE_CCW : SIDEWAYS_CENTRE_CW;
        return centre + Math.max(0f, blockHeight - lineHeight) / 2f + inward;
    }

    /**
     * Bottom padding that keeps the controls in one place: the part of the overlay reaching into
     * the navigation bar area, whether the bar is shown or not.
     */
    static int bottomPadding(int overlayBottom, int displayBottom, int navigationBar) {
        return Math.max(0, Math.min(navigationBar, overlayBottom - (displayBottom - navigationBar)));
    }

    /** +1: preview moves right (left button tapped), -1: preview moves left. */
    static int slideDirection(boolean leftButton) {
        return leftButton ? 1 : -1;
    }

    /** Whether the new preview may slide in. */
    static boolean slideIn(boolean previewReady, long elapsedMs) {
        return elapsedMs >= SLIDE_TIMEOUT_MS || (previewReady && elapsedMs >= SLIDE_MS);
    }

    /** Tilt in degrees for a touch at position (0..size) along one axis, positive towards the end. */
    static float pressTilt(float position, float size) {
        if (size <= 0) return 0f;
        float offset = Math.max(-1f, Math.min(1f, position / size * 2f - 1f));
        return offset * PRESS_TILT_DEGREES;
    }
}
