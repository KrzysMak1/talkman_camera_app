// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.util.Locale;

/** Windows viewfinder presentation, derived from the active camera mode and recorder state. */
final class ViewfinderModeState {
    enum Mode { PHOTO, VIDEO, PANORAMA }

    final Mode title;
    final CaptureButtonState.Mode captureMode;
    final WinGlyphs leftGlyph;
    final WinGlyphs rightGlyph;
    final WinGlyphs pauseGlyph;
    final boolean showIdleControls;
    final boolean startingVideo;
    final boolean showCounter;
    final boolean showPausedLabel;

    private ViewfinderModeState(Mode mode, boolean recording, boolean paused, boolean videoOperation) {
        title = mode;
        startingVideo = mode == Mode.VIDEO && videoOperation && !recording;
        showIdleControls = !recording && !startingVideo;
        showCounter = mode == Mode.VIDEO || recording;
        showPausedLabel = recording && paused;
        pauseGlyph = recording ? (paused ? WinGlyphs.RESUME : WinGlyphs.PAUSE) : null;

        switch (mode) {
            case VIDEO:
                captureMode = recording ? CaptureButtonState.Mode.VIDEO_RECORDING : CaptureButtonState.Mode.VIDEO;
                leftGlyph = WinGlyphs.PHOTO;
                rightGlyph = WinGlyphs.PANORAMA;
                break;
            case PANORAMA:
                captureMode = CaptureButtonState.Mode.PANORAMA;
                leftGlyph = WinGlyphs.VIDEO;
                rightGlyph = WinGlyphs.PHOTO;
                break;
            default:
                captureMode = CaptureButtonState.Mode.PHOTO;
                leftGlyph = WinGlyphs.PANORAMA;
                rightGlyph = WinGlyphs.VIDEO;
                break;
        }
    }

    static ViewfinderModeState of(Mode mode, boolean recording, boolean paused) {
        return of(mode, recording, paused, false);
    }

    static ViewfinderModeState of(Mode mode, boolean recording, boolean paused, boolean videoOperation) {
        return new ViewfinderModeState(recording ? Mode.VIDEO : mode, recording, paused, videoOperation);
    }

    String counterText(long elapsedMs) {
        long seconds = pauseGlyph == null ? 0 : Math.max(0, elapsedMs) / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }
}
