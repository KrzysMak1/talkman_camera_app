// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Geometry in epx and guidance derived from the Open Camera panorama target. */
final class PanoramaGuidanceState {
    enum Panning { CONTINUE, SLOWLY, SLOW_DOWN }
    enum Tilt { NONE, UP, DOWN }

    static final float BAND_HEIGHT = 126f;                 // wp_ss_20261124_0059–0062
    static final int BAND_COLOR = 0xCC000000;             // wp_ss_20261124_0059–0062
    static final float FRAME_OPACITY = 0.70f;             // PanoramaPreviewControl.xaml CaptureStartAnimation
    static final float GUIDE_STROKE = 1.75f;              // wp_ss_20261124_0059–0062
    static final int GUIDE_COLOR = 0x33FFFFFF;            // PanoramaPreviewControl.xaml guide line
    static final String ARROW = "\uE0AE";                // PanoramaPreviewControl.xaml Arrow
    static final float ARROW_EM = 24f;                    // PanoramaPreviewControl.xaml Arrow
    static final int WHITE = 0xFFFFFFFF;                  // PanoramaPreviewControl.xaml and GuidanceText.xaml
    static final float GUIDANCE_EM = 15f;                 // wp_ss_20261124_0060–0062
    static final float GUIDANCE_WIDTH = 292f;             // PanoramaPreviewControl.xaml guidance widths
    static final int READY_BAND_COLOR = 0x50000000;
    static final int PLACEHOLDER_COLOR = 0x70000000;
    static final float PLACEHOLDER_WIDTH = 70.75f;       // White bounds x=0..282 px in 0019.
    static final float PLACEHOLDER_STROKE = 1.75f;
    static final float READY_ARROW_X = 93f;
    static final long PLACEHOLDER_DURATION_MS = 500;
    static final long ARROW_DURATION_MS = 1000;

    private static final float ARROW_RIGHT_INSET = 22f;   // wp_ss_20261124_0059–0062, x≈338 of 360
    private static final float TOP_BASELINE_OFFSET = -86.25f; // wp_ss_20261124_0060–0062, y=233.75
    private static final float BOTTOM_BASELINE_OFFSET = 99.75f; // wp_ss_20261124_0060–0062, y=419.75

    // UNSURE: Windows motion rules are unknown. These port choices approximate
    // the prompts and arrow displacement in wp_ss_20261124_0059–0062.
    private static final float FAST_PAN_RAD_PER_SEC = (float) Math.toRadians(20);
    private static final float REVERSE_PAN_RAD_PER_SEC = (float) Math.toRadians(-2);
    private static final float ARROW_EPX_PER_DEGREE = 4f;

    private PanoramaGuidanceState() {}

    static Panning panning(float rightwardSpeed, boolean rejectedFrame) {
        if (rightwardSpeed > FAST_PAN_RAD_PER_SEC) return Panning.SLOW_DOWN;
        return rejectedFrame || rightwardSpeed < REVERSE_PAN_RAD_PER_SEC ? Panning.SLOWLY : Panning.CONTINUE;
    }

    static Tilt tilt(float pitchError, float targetTolerance) {
        if (pitchError > targetTolerance) return Tilt.UP;
        if (pitchError < -targetTolerance) return Tilt.DOWN;
        return Tilt.NONE;
    }

    static float bandTop(float centerY) {
        return centerY - BAND_HEIGHT / 2f;
    }

    static float bandBottom(float centerY) {
        return centerY + BAND_HEIGHT / 2f;
    }

    static float topBaseline(float centerY) {
        return centerY + TOP_BASELINE_OFFSET;
    }

    static float bottomBaseline(float centerY) {
        return centerY + BOTTOM_BASELINE_OFFSET;
    }

    static float placeholderOpacity(boolean capturing, long elapsedMs) {
        float progress = progress(elapsedMs, PLACEHOLDER_DURATION_MS);
        return capturing ? 1f - progress : progress;
    }

    static float frameOpacity(long elapsedMs) {
        return FRAME_OPACITY * progress(elapsedMs - 300, 200);
    }

    static float arrowX(float rightEdge, long elapsedMs) {
        float fraction = progress(elapsedMs, ARROW_DURATION_MS);
        float eased = (float) Math.sin(fraction * Math.PI / 2);
        return READY_ARROW_X + (arrowX(rightEdge) - READY_ARROW_X) * eased;
    }

    private static float progress(long elapsedMs, long durationMs) {
        return Math.max(0f, Math.min(1f, (float) elapsedMs / durationMs));
    }

    static float arrowX(float rightEdge) {
        return rightEdge - ARROW_RIGHT_INSET;
    }

    static float arrowY(float centerY, float pitchError) {
        float y = centerY - ARROW_EPX_PER_DEGREE * (float) Math.toDegrees(pitchError);
        return Math.max(bandTop(centerY) + ARROW_EM / 2f,
                Math.min(bandBottom(centerY) - ARROW_EM / 2f, y));
    }
}
