// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Decisions of the Windows-like assure-focus before a still (re16.cafwait), after
 *  FocusEngine.AssureFocusAsync (Microsoft.CameraApp.WP.dll 0x70a478): focused: shoot; searching:
 *  wait for CAF (0x707a5c); no focus: one AF sweep (0x7099cc); no focus after the sweep and a
 *  hyperfocal distance: move the lens there (0x7093a4). No Android types, so that it can be tested
 *  on the host. */
public final class LumiaAssureFocus {
    /** CaptureFocusTask: CancelAfter(5000) around the whole sequence. */
    public static final long TOTAL_MS = 5000;
    /** FocusEngine field +0x20, set to 1000 at 0x6a8150. */
    public static final long CAF_WAIT_MS = 1000;
    /** NOT 1:1 with Windows: there the focus call completes by itself. Longest wait for the lens. */
    public static final long HYPERFOCAL_SETTLE_MS = 500;
    public static final long HYPERFOCAL_POLL_MS = 33;
    /** NOT 1:1 with Windows: this many results in a row must show the lens at rest. */
    public static final int SETTLED_FRAMES = 3;

    public enum Step { SHOOT, WAIT_CAF, SWEEP, HYPERFOCAL }

    private LumiaAssureFocus() {}

    /** state is one of CameraController2.LUMIA_FOCUS_*. */
    public static Step start(int state) {
        if( state == CameraController2.LUMIA_FOCUS_FOCUSED )
            return Step.SHOOT;
        return state == CameraController2.LUMIA_FOCUS_SEARCHING ? Step.WAIT_CAF : Step.SWEEP;
    }

    public static Step afterCafWait(boolean focused) {
        return focused ? Step.SHOOT : Step.SWEEP;
    }

    /** elapsedMs counts from the press; hyperfocal is null when the camera cannot be set to it. */
    public static Step afterSweep(boolean focused, long elapsedMs, Float hyperfocal) {
        if( focused || elapsedMs >= TOTAL_MS || hyperfocal == null )
            return Step.SHOOT;
        return Step.HYPERFOCAL;
    }

    /** The value for LENS_FOCUS_DISTANCE, or null. Both arguments are the camera characteristics
     *  (diopters); the hyperfocal distance can't be nearer than the nearest focus distance. */
    public static Float usableHyperfocal(Float hyperfocal, Float minimumFocusDistance, boolean supportsAfOff) {
        if( !supportsAfOff || hyperfocal == null || minimumFocusDistance == null
                || !(hyperfocal > 0.0f) || !(hyperfocal <= minimumFocusDistance) )
            return null;
        return hyperfocal;
    }

    /** End of the wait for the lens (same clock as startMs and nowMs), inside the total limit. */
    public static long settleDeadline(long startMs, long nowMs) {
        return Math.min(nowMs + HYPERFOCAL_SETTLE_MS, startMs + TOTAL_MS);
    }

    /** True if one result shows the lens at rest at target. moving and distance are null when the
     *  camera does not report them. */
    public static boolean atRest(boolean requestMatches, Boolean moving, Float distance, float target) {
        if( !requestMatches || Boolean.TRUE.equals(moving) )
            return false;
        return distance == null || Math.abs(distance - target) <= Math.max(0.05f, 0.1f * target);
    }
}
