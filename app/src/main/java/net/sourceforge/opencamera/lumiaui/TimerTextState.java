// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Whole seconds remaining and the per-second HundredsBrush opacity from TimerControl.xaml. */
public final class TimerTextState {
    public static final long SECOND_MS = 1000; // TimeAnimation.Duration
    public static final long FADE_START_MS = 800; // HundredsBrush second DiscreteDoubleKeyFrame

    public final String text;
    public final float opacity;

    private TimerTextState(String text, float opacity) {
        this.text = text;
        this.opacity = opacity;
    }

    public static TimerTextState at(long elapsedMs, long durationMs) {
        long remaining = Math.max(0, durationMs) - Math.max(0, elapsedMs);
        if (remaining <= 0) {
            return new TimerTextState("0", 0f);
        }
        long seconds = 1 + (remaining - 1) / SECOND_MS;
        long phaseMs = (SECOND_MS - remaining % SECOND_MS) % SECOND_MS;
        float opacity = phaseMs <= FADE_START_MS ? 1f
                : (float) (SECOND_MS - phaseMs) / (SECOND_MS - FADE_START_MS);
        return new TimerTextState(Long.toString(seconds), opacity);
    }
}
