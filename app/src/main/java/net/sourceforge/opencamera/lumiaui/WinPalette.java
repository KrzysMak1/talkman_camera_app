// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Viewfinder colours measured in the local Windows references. */
final class WinPalette {
    // CaptureButton.MinimizedBackgroundBrush and ViewfinderButton.BackgroundBrush: 30% black.
    static final int DOCK = 0x4D000000;
    // Dashboard.xaml declares 50%; steady-state composition in 0015 at x=1255/1256 measures 29.8%.
    static final int RAIL = 0x4D000000;
    // PreviewButton.xaml uses a theme border. The composed pixels in 0015 are opaque grey.
    static final int THUMBNAIL_BORDER = 0xFF808080;
    // 0015: solid white HDR outline (1306,1170)-(1309,1210).
    static final int GLYPH = 0xFFFFFFFF;
    // 0015: dimmed flash stroke (1350,978)-(1358,982) vs. face (1350,970)-(1358,974).
    // Medians (139,141,142) and (31,27,33) imply about 50% white.
    static final int DISABLED_GLYPH = 0x80FFFFFF;
    // blok3 @13s: selected pause face (295,657)-(310,662), median white.
    static final int SELECTED_FACE = 0xFFFFFFFF;
    // blok3 @13s: pause stroke at x=299, y=665..674, median RGB (4,0,3).
    // VideoPauseButton.xaml gives the uncompressed ink as solid black.
    static final int SELECTED_GLYPH = 0xFF000000;
    // ViewfinderButton.xaml / ZoomButton.xaml: dark theme BaseLow (pressed face, disabled face and glyph).
    static final int PRESSED_FACE = 0x33FFFFFF;
    static final int DISABLED_FACE = 0x33FFFFFF;
    static final int DISABLED_ZOOM_GLYPH = 0x33FFFFFF;
    // Windows default Button, dark theme: BaseLow face, BaseMediumLow while pressed.
    static final int BUTTON_FACE = 0x33FFFFFF;
    static final int BUTTON_PRESSED_FACE = 0x66FFFFFF;

    private WinPalette() {}
}
