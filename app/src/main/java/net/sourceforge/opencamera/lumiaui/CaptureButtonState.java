// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Reference geometry and dark-theme visual state from CaptureButton.xaml. */
public final class CaptureButtonState {
    public enum Mode { PHOTO, VIDEO, VIDEO_RECORDING, PANORAMA, PANORAMA_RECORDING } // wp_ss_20261124_0059–0062
    public enum Interaction { NORMAL, PRESSED, DISABLED, COUNTDOWN } // wp_ss_20261124_0042

    public enum Orientation {
        PORTRAIT(-90),             // PortraitState
        PORTRAIT_FLIPPED(90),      // PortraitFlippedState
        LANDSCAPE(0),             // LandscapeState
        LANDSCAPE_FLIPPED(180);   // LandscapeFlippedState

        public final int xamlAngle;

        Orientation(int xamlAngle) {
            this.xamlAngle = xamlAngle;
        }

        public int transitionTargetFrom(Orientation previous) {
            if (this == PORTRAIT && previous == LANDSCAPE_FLIPPED) {
                return 270; // LandscapeFlippedState -> PortraitState storyboard
            }
            if (this == LANDSCAPE_FLIPPED && previous == PORTRAIT) {
                return -180; // PortraitState -> LandscapeFlippedState storyboard
            }
            return xamlAngle;
        }
    }

    public static final float DIAMETER = 72;         // RootGrid, BorderRing, SemiBackgroundEllipse
    public static final float RING_STROKE = 2;       // BorderRing.StrokeThickness
    public static final float CONTENT_SIZE = 64;     // ContentGrid.Width/Height
    public static final float CONTENT_RADIUS = 32;  // ContentGrid.CornerRadius
    public static final float GLYPH_SIZE = 24;       // PhotosFontIcon, Video/PanoramaContainerDefaultState
    public static final float STOP_SIZE = 20;        // VideoContainerCaptureState.Rectangle
    public static final float STOP_RADIUS = 2;       // VideoContainerCaptureState.Rectangle.RadiusX/Y

    static final WinFonts GLYPH_FONT = WinFonts.CAM;       // CaptureButton.xaml FontIcon.FontFamily
    public static final String PHOTO_GLYPH = WinGlyphs.PHOTO.text;      // PhotosFontIcon
    public static final String VIDEO_GLYPH = WinGlyphs.VIDEO.text;      // VideoContainerDefaultState.FontIcon
    public static final String PANORAMA_GLYPH = WinGlyphs.PANORAMA.text;   // PanoramaContainerDefaultState.FontIcon
    public static final int FILL = 0xFFFFFFFF;             // BackgroundBrush / SystemBaseHighColor, dark
    public static final int STROKE = 0xFFFFFFFF;           // DefaultBorderBrush and CaptureBorderBrush, opacity 1
    public static final int ICON = 0xFF000000;             // ForegroundBrush / SystemAltHighColor, dark
    public static final int STOP = 0xFFEC1C24;             // CaptureForegroundBrush, opacity 1
    public static final int SEMI_BACKGROUND = 0x99000000;  // SemiBackgroundEllipse.Fill and bound opacity 0.6
    // Theme brush is referenced by both Pressed and the mode-specific Blocked states.
    // Resolve SystemControlHighlightBaseMediumBrush to 60% white for the dark theme.
    public static final int HIGHLIGHT_FILL = 0x99FFFFFF;
    public static final int ORIENTATION_MS = 500;   // VisualStateGroupOrientation.GeneratedDuration
    public static final int VISIBILITY_MS = 200;    // VisualStateGroupVisibility.GeneratedDuration
    public static final int THEME_TIMING = -1;      // PointerUpThemeAnimation / PointerDownThemeAnimation
    public static final int IMMEDIATE_MS = 0;       // Pressed.Background DiscreteObjectKeyFrame.KeyTime;
                                                   // CommonStates.Disabled has no storyboard

    public final String glyph;
    public final float glyphSize;
    public final int fill;
    public final int stroke;
    public final int icon;
    public final int semiBackground;
    public final boolean stopMark;
    public final int pointerTransitionMs;

    private CaptureButtonState(Mode mode, Interaction interaction) {
        // CommonStates.Disabled is empty. Map a disabled Android shutter to the
        // XAML mode's BlockedState, which displays the default mode glyph.
        stopMark = (mode == Mode.VIDEO_RECORDING || mode == Mode.PANORAMA_RECORDING)
                && interaction != Interaction.DISABLED;
        switch (mode) {
            case PHOTO:
                glyph = PHOTO_GLYPH;
                break;
            case PANORAMA:
            case PANORAMA_RECORDING:
                glyph = stopMark ? "" : PANORAMA_GLYPH;
                break;
            default:
                glyph = stopMark ? "" : VIDEO_GLYPH;
                break;
        }
        glyphSize = stopMark ? STOP_SIZE : GLYPH_SIZE;
        fill = interaction == Interaction.NORMAL ? FILL : HIGHLIGHT_FILL;
        stroke = STROKE;
        icon = stopMark ? STOP : ICON;
        semiBackground = SEMI_BACKGROUND;
        pointerTransitionMs = interaction == Interaction.DISABLED ? IMMEDIATE_MS : THEME_TIMING;
    }

    /** Windows dims the shutter while it cannot take another photo. A running capture or timer keeps the
     *  button, so that it can be cancelled. */
    public static boolean enabled(boolean ready, boolean capturing, boolean saveQueueFull) {
        return ready && (capturing || !saveQueueFull);
    }

    public static CaptureButtonState of(Mode mode, Interaction interaction) {
        return new CaptureButtonState(mode, interaction);
    }
}
