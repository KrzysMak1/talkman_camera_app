// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import net.sourceforge.opencamera.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Lumia 950 rear-camera Pro stops in left-to-right portrait order. */
public enum ProDialSpec {
    // CamMDL2 glyphs matched to blok5 @5.00 (thumb), @7.00, @24.00, @26.00 and @28.00.
    WHITE_BALANCE(R.string.win_NLNokiaCameraWhiteBalanceInfoText, "\uEA7B", 0,
            text("auto", true), glyph("\uE753", "Cloudy"), glyph("\uE706", "Daylight"),
            glyph("\uEA75", "Fluorescent"), glyph("\uEA80", "Tungsten")),

    // blok5 @35.00 (thumb/auto), @38.00 (M) and @43.00 (infinity).
    FOCUS(R.string.win_NLNokiaCameraFocusInfoText, "\uEA6F", 0, focusValues()),

    // blok5 @57/59/61/65/66/69/95/70s. The recording includes ISO 50.
    ISO(R.string.win_NLNokiaCameraISOInfoText, "\uEA7D", 0,
            autoThen("50", "100", "200", "400", "800", "1600", "3200")),

    // blok5 @105-136s, including 1/6400 (-42.6 deg), 1/400 (-17 deg), 1/4
    // (+23.4 deg) and 4s (+49 deg). Intermediate labels cross-checked against
    // ProControlItemFactory.CreateShutterSpeedItems strings in the owner's WP.dll.
    SHUTTER_SPEED(R.string.win_NLNokiaCameraShutterSpeedInfoText, "\uEA73", 0,
            autoThen("1/16000", "1/8000", "1/6400", "1/5000", "1/4000", "1/3200",
                    "1/2500", "1/2000", "1/1600", "1/1250", "1/1000", "1/800",
                    "1/640", "1/500", "1/400", "1/320", "1/250", "1/200", "1/125",
                    "1/100", "1/80", "1/60", "1/50", "1/40", "1/30", "1/25", "1/20",
                    "1/15", "1/13", "1/10", "1/8", "1/6", "1/5", "1/4", "0.3s",
                    "0.4s", "0.5s", "0.6s", "0.8s", "1s", "1.3s", "1.6s", "2s",
                    "2.5s", "3.2s", "4s")),

    // blok5 @139.00 (thumb/0.0), 143.00 (-3.0), 148.00 (1.0),
    // 151.32 (1.3) and 152.92 (3.0). Positions use thirds; ink uses one decimal.
    EV(R.string.win_NLNokiaCameraEVInfoText, "\uEA6D", 9,
            text("-3.0"), text("-2.7"), text("-2.3"), text("-2.0"), text("-1.7"),
            text("-1.3"), text("-1.0"), text("-0.7"), text("-0.3"), text("0.0", true),
            text("0.3"), text("0.7"), text("1.0"), text("1.3"), text("1.7"), text("2.0"),
            text("2.3"), text("2.7"), text("3.0"));

    public static final class Value {
        public final String label;
        public final boolean cameraGlyph;
        public final boolean dimmed;
        public final String description;

        private Value(String label, boolean cameraGlyph, boolean dimmed, String description) {
            this.label = label;
            this.cameraGlyph = cameraGlyph;
            this.dimmed = dimmed;
            this.description = description;
        }
    }

    public final int titleResId;
    public final String thumbGlyph;
    public final int defaultIndex;
    public final List<Value> values;

    ProDialSpec(int titleResId, String thumbGlyph, int defaultIndex, Value... values) {
        this.titleResId = titleResId;
        this.thumbGlyph = thumbGlyph;
        this.defaultIndex = defaultIndex;
        List<Value> stops = new ArrayList<>(values.length);
        Collections.addAll(stops, values);
        this.values = Collections.unmodifiableList(stops);
    }

    private static Value text(String label) {
        return text(label, false);
    }

    private static Value text(String label, boolean dimmed) {
        return new Value(label, false, dimmed, label);
    }

    private static Value glyph(String label, String description) {
        return new Value(label, true, false, description);
    }

    private static Value[] autoThen(String... labels) {
        Value[] values = new Value[labels.length + 1];
        values[0] = text("auto", true);
        for (int i = 0; i < labels.length; i++) {
            values[i + 1] = text(labels[i]);
        }
        return values;
    }

    private static Value[] focusValues() {
        // Manual positions share the same glyph. The video cannot resolve the
        // hardware focus step, so model the manual range in one-percent steps.
        Value[] values = new Value[102];
        values[0] = text("auto", true);
        for (int percent = 0; percent < 100; percent++) {
            values[percent + 1] = glyph("\uEA7C", percent + "%");
        }
        values[101] = glyph("\uEA76", "∞");
        return values;
    }
}
