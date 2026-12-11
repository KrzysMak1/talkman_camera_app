// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.media.MediaActionSound;

import java.io.File;

import net.sourceforge.opencamera.lumiaui.WinAssets;

/** Windows Camera sounds, read from /vendor/etc/lumiacamera/sounds. When the file is missing
 *  the matching system camera sound (MediaActionSound, as upstream Open Camera uses) is played. */
public enum WinSound {
    SHUTTER("win_shutter.wav", MediaActionSound.SHUTTER_CLICK),
    SHUTTER_START("win_shutterstart.wav", MediaActionSound.SHUTTER_CLICK),
    SHUTTER_STOP("win_shutterstop.wav", -1),
    VIDEO_START("win_videostart.wav", MediaActionSound.START_VIDEO_RECORDING),
    VIDEO_STOP("win_videostop.wav", MediaActionSound.STOP_VIDEO_RECORDING),
    AF_LOCK("win_aflock.wav", MediaActionSound.FOCUS_COMPLETE);

    final String filename;
    /** MediaActionSound constant used when the file is missing, or -1 for silence. */
    final int fallback;

    WinSound(String filename, int fallback) {
        this.filename = filename;
        this.fallback = fallback;
    }

    /** Key in SoundPoolManager's sound map (negative: never collides with resource ids). */
    int key() {
        return -1 - ordinal();
    }

    File file() {
        return WinAssets.sound(filename);
    }
}
