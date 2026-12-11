// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Presentation decisions that do not depend on an Android View or the camera service. */
final class WindowsScreensState {
    enum CameraPage { VIEWFINDER, SUSPENDED, BUSY, ERROR }

    static final long SUSPEND_DELAY_MS = 1500;
    static final long PANORAMA_STOP_MS = 500;
    static final long SD_DELAY_MS = 200;
    static final long SD_HALF_PERIOD_MS = 500;
    private static final long GUIDANCE_FADE_MS = 200;

    private WindowsScreensState() {}

    static CameraPage cameraPage(boolean error, boolean failed, Boolean available,
                                 boolean waiting, long waitMs) {
        if (error) return CameraPage.ERROR;
        if (failed && Boolean.FALSE.equals(available)) return CameraPage.BUSY;
        if (waitMs < SUSPEND_DELAY_MS) return CameraPage.VIEWFINDER;
        if (failed) return CameraPage.ERROR;
        return waiting ? CameraPage.SUSPENDED : CameraPage.VIEWFINDER;
    }

    static boolean panoramaFinishing(long sinceStopMs, boolean queued) {
        return sinceStopMs < PANORAMA_STOP_MS || queued;
    }

    static float sdOpacity(long elapsedMs) {
        if (elapsedMs < SD_DELAY_MS) return 0f;
        long phase = (elapsedMs - SD_DELAY_MS) % (2 * SD_HALF_PERIOD_MS);
        return Math.abs(phase - SD_HALF_PERIOD_MS) / (float) SD_HALF_PERIOD_MS;
    }

    static float guidanceProgress(long elapsedMs) {
        return Math.max(0f, Math.min(1f, elapsedMs / (float) GUIDANCE_FADE_MS));
    }

    static float trimTrackWidth(float width, float inset) {
        return Math.max(0f, width - 2 * inset);
    }

    static float trimLabelInset(float width, float nominal, float label, float minimumTrack, float edge) {
        float available = width - 2 * (nominal + label + edge) - minimumTrack;
        return Math.max(0f, Math.min(nominal, available / 2f));
    }

    static boolean useTrimHandle(float y, float seekTop, float distance, float radius) {
        return y < seekTop && distance <= radius;
    }
}
