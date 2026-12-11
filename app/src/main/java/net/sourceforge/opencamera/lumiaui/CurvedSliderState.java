// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Portrait arc geometry in epx. Angles are clockwise from twelve o'clock. */
public final class CurvedSliderState {
    // blok5 @7.00: centre (225,740), accent (225,577), outer edge (225,496).
    // The open dial uses runtime geometry. ArcControl.xaml's Size="240,240"
    // starts with coincident endpoints. CurvedSlider.xaml declares RingBG.StrokeThickness=100.
    public static final float ACCENT_RADIUS = 130.5f; // full-res wp_ss_20261124_0021-0034: accent axis 522 px (ui-pro-fullres-20261124)
    public static final float BACKGROUND_OUTER_RADIUS = 195f;
    public static final float BACKGROUND_THICKNESS = BACKGROUND_OUTER_RADIUS - ACCENT_RADIUS;
    public static final float BACKGROUND_RADIUS = (BACKGROUND_OUTER_RADIUS + ACCENT_RADIUS) / 2f;
    public static final float RING_START_ANGLE = -90f; // blok5 @56.60, rotating flat cap
    public static final float RING_END_ANGLE = 90f;    // blok5 @55.60, rotating flat cap
    public static final float FIRST_STOP_ANGLE = -49f; // blok5 @17.00, thumb (103,633)
    public static final float LAST_STOP_ANGLE = 49f;   // blok5 @28.00, thumb (347,633)

    public static final float ACCENT_THICKNESS = 1f; // CurvedSlider.xaml RingAccent
    public static final float GRABBER_THICKNESS = 50f; // RingGrabber, transparent hit stroke
    public static final float THUMB_DIAMETER = 32f; // SliderThumbButtonStyle ContentGrid
    public static final float THUMB_HIT_SIZE = 42f; // SliderThumbButtonStyle RootGrid
    public static final float THUMB_LAYOUT_SIZE = 80f; // SliderThumb
    public static final float THUMB_ICON_SIZE = 20f; // full-res wp_ss_20261124_0022: CamMDL2 em 20 (blok5 had given 19.2)

    // LabelCanvas has no visible tick strokes in blok5. Each stop moves the thumb,
    // while SliderLabel0/1 exchange their text at the centre of the band.
    public static final float LABEL_LAYOUT_SIZE = 120f; // SliderLabelGrid and SliderLabel0/1
    public static final float THUMB_ORBIT_RADIUS = 130f; // wp_ss_20261124_0036 through wp_ss_20261124_0039
    public static final float LABEL_RADIUS = BACKGROUND_RADIUS; // blok5 @11.00, glyph centre (225,537)
    public static final float LABEL_BASELINE_OFFSET = 6.5f; // blok5 @61.00, digits end at y=545
    public static final float LABEL_SIZE = 24f; // CurvedSlider.xaml SliderTextLabel0/1
    public static final float LABEL_RENDER_SCALE = 2f / 3f; // blok5 @107.00, 1/400 ink 48 x 16 px
    public static final float TITLE_SIZE = 42f; // LensTitle.xaml InfoTextBlock
    public static final float TITLE_RENDER_SCALE = 0.8f; // blok5 @105.00, title ink 312 x 40 px
    public static final float TITLE_BASELINE_RADIUS = 216f; // blok5 @35.00, title baseline (225,470)
    static final int TITLE_FADE_MS = 200; // LensTitle.xaml AnimationFadeIn/AnimationFadeOut
    static final int TITLE_FADE_OUT_START_MS = 850; // LensTitle.xaml AnimationFadeOut.BeginTime
    static final int VALUE_TRANSITION_MS = 120; // Estimate from blok5 @12.20, both labels visible.
    static final float VALUE_TRANSITION_DISTANCE = 20f; // blok5 @12.20, label centres ~25 px apart

    public static final int RING_BG = 0x66000000; // RingBG black, opacity 0.4
    public static final int RING_ACCENT = 0xB3FFFFFF; // RingAccent white, opacity 0.7
    public static final int LABEL = 0xFFFFFFFF; // SliderTextLabel0/1.Foreground
    public static final int DEFAULT_LABEL = 0x66FFFFFF; // blok5 @57.00, auto at (207,541)
    private static final int BASE_LOW = 0x33FFFFFF; // dark theme; blok5 @37.00 thumb at (103,619)
    private static final int BASE_MEDIUM_LOW = 0x66FFFFFF; // dark SystemControlHighlightBaseMediumLowBrush

    public enum Interaction {
        NORMAL(0xFF000000, LABEL, 0), // SliderThumbButtonStyle.Background, Normal.Foreground
        POINTER_OVER(BASE_LOW, LABEL, BASE_MEDIUM_LOW), // PointerOver named highlight brushes
        PRESSED(BASE_LOW, LABEL, 0), // Pressed named highlight brushes
        DISABLED(BASE_LOW, BASE_LOW, 0); // Disabled named background and foreground brushes

        public final int thumbFill;
        public final int thumbInk;
        // CurvedSlider.xaml SliderThumbButton.BorderThickness=0, including PointerOver.
        public final int borderBrush;

        Interaction(int thumbFill, int thumbInk, int borderBrush) {
            this.thumbFill = thumbFill;
            this.thumbInk = thumbInk;
            this.borderBrush = borderBrush;
        }
    }

    public enum Easing {
        LINEAR,
        EXPONENTIAL_OUT,
        EXPONENTIAL_IN_OUT;

        public float apply(float fraction) {
            float t = Math.max(0f, Math.min(1f, fraction));
            switch (this) {
                case EXPONENTIAL_OUT:
                    return 1f - exponentialIn(1f - t);
                case EXPONENTIAL_IN_OUT:
                    return t < 0.5f ? exponentialIn(2f * t) / 2f
                            : 1f - exponentialIn(2f - 2f * t) / 2f;
                default:
                    return t;
            }
        }

        private static float exponentialIn(float t) {
            // CurvedSlider.xaml leaves Exponent unset. Use the documented WPF default.
            return (float) (Math.expm1(2.0 * t) / Math.expm1(2.0));
        }
    }

    public static final class Track {
        public final int durationMs;
        public final float from;
        public final float to;
        public final Easing easing;

        private Track(int durationMs, float from, float to, Easing easing) {
            this.durationMs = durationMs;
            this.from = from;
            this.to = to;
            this.easing = easing;
        }

        public float at(float fraction) {
            return from + (to - from) * easing.apply(fraction);
        }
    }

    public enum Storyboard {
        BRING_IN(500, 0f, 1f, true, false), // DABringInAlpha, LayoutRoot Visible at 0
        BRING_OUT(500, 1f, 0f, false, true), // DABringOutAlpha, LayoutRoot Collapsed at 0.5
        ALPHA_IN(300, 0f, 1f, false, false), // DAAlphaInAlpha
        ALPHA_OUT(300, 1f, 0f, false, false), // DAAlphaOutAlpha
        ORIENTATION(500, 0f, 0f, false, false); // DAOrientation0/1; angles supplied by caller

        public final int durationMs;
        public final Track opacity;
        public final boolean showAtStart;
        public final boolean collapseAtEnd;

        Storyboard(int durationMs, float from, float to, boolean showAtStart, boolean collapseAtEnd) {
            this.durationMs = durationMs;
            opacity = from == to ? null : new Track(durationMs, from, to, Easing.LINEAR);
            this.showAtStart = showAtStart;
            this.collapseAtEnd = collapseAtEnd;
        }

        public Track rotation(float from, float to) {
            switch (this) {
                case BRING_IN:
                    // DABringInRotate.To=0; the hidden angle is set at runtime.
                    return new Track(durationMs, from, 0f, Easing.EXPONENTIAL_OUT);
                case BRING_OUT:
                    // DABringOutRotate.From=0; the hidden angle is set at runtime.
                    return new Track(durationMs, 0f, to, Easing.EXPONENTIAL_OUT);
                case ORIENTATION:
                    // Same track for SliderLabelOrientationTransform and SliderThumbOrientationTransform.
                    return new Track(durationMs, from, from + wrapAngle(to - from),
                            Easing.EXPONENTIAL_IN_OUT);
                default:
                    return null;
            }
        }
    }

    // The rotating flat caps at blok5 @55.60 and @56.60 leave opposite sides of
    // the viewport. A half-turn places the semicircle below the portrait content.
    public static final float BRING_IN_ANGLE = 180f;
    public static final float BRING_OUT_ANGLE = -180f;

    private final int valueCount;

    public CurvedSliderState(int valueCount) {
        if (valueCount < 1) {
            throw new IllegalArgumentException("A dial needs at least one value");
        }
        this.valueCount = valueCount;
    }

    public int clampIndex(int index) {
        return Math.max(0, Math.min(valueCount - 1, index));
    }

    public float indexToAngle(int index) {
        if (valueCount == 1) {
            return 0f;
        }
        return FIRST_STOP_ANGLE + (LAST_STOP_ANGLE - FIRST_STOP_ANGLE)
                * clampIndex(index) / (valueCount - 1);
    }

    public int angleToIndex(float angle) {
        float position = (angle - FIRST_STOP_ANGLE) / (LAST_STOP_ANGLE - FIRST_STOP_ANGLE);
        return Math.round(Math.max(0f, Math.min(1f, position)) * (valueCount - 1));
    }

    public float snapAngle(float angle) {
        return indexToAngle(angleToIndex(angle));
    }

    public static float angleFromPoint(float x, float y, float centreX, float centreY) {
        return (float) Math.toDegrees(Math.atan2(x - centreX, centreY - y));
    }

    public static float xOffset(float radius, float angle) {
        return radius * (float) Math.sin(Math.toRadians(angle));
    }

    public static float yOffset(float radius, float angle) {
        return -radius * (float) Math.cos(Math.toRadians(angle));
    }

    public static float wrapAngle(float angle) {
        float wrapped = angle % 360f;
        if (wrapped > 180f) {
            return wrapped - 360f;
        }
        if (wrapped < -180f) {
            return wrapped + 360f;
        }
        return wrapped;
    }
}
