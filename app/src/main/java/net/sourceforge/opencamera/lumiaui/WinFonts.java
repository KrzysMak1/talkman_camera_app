// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Typeface;
import android.util.Log;

import java.io.File;

/** Segoe UI / Segoe MDL2 / CamMDL2, read at runtime from /vendor/etc/lumiacamera/fonts
 *  (see {@link WinAssets}). A missing or unreadable file falls back to system fonts. */
public enum WinFonts {
    REGULAR("segoeui.ttf", "sans-serif", Typeface.NORMAL),
    LIGHT("segoeuil.ttf", "sans-serif-light", Typeface.NORMAL),
    SEMILIGHT("segoeuisl.ttf", "sans-serif-light", Typeface.NORMAL),
    SEMIBOLD("seguisb.ttf", "sans-serif-medium", Typeface.NORMAL),
    BOLD("segoeuib.ttf", "sans-serif", Typeface.BOLD),
    BLACK("seguibl.ttf", "sans-serif-black", Typeface.NORMAL),
    MDL2("segmdl2.ttf", "sans-serif", Typeface.NORMAL),
    CAM("CamMDL2.ttf", "sans-serif", Typeface.NORMAL);

    private static final String TAG = "WinFonts";

    private final String filename;
    private final String fallbackFamily;
    private final int fallbackStyle;
    private Typeface typeface;
    private boolean fromFile;

    WinFonts(String filename, String fallbackFamily, int fallbackStyle) {
        this.filename = filename;
        this.fallbackFamily = fallbackFamily;
        this.fallbackStyle = fallbackStyle;
    }

    public synchronized Typeface get(Context context) {
        load();
        return typeface;
    }

    private void load() {
        if (typeface != null) {
            return;
        }
        File file = WinAssets.font(filename);
        if (WinAssets.usable(file)) {
            try {
                typeface = Typeface.createFromFile(file);
                fromFile = true;
                return;
            } catch (RuntimeException e) {
                Log.w(TAG, "cannot load " + file + ", using system font", e);
            }
        }
        Typeface fallback = null;
        try {
            fallback = Typeface.create(fallbackFamily, fallbackStyle);
        } catch (RuntimeException e) {
            // fall through to the default face
        }
        typeface = fallback != null ? fallback : Typeface.DEFAULT;
    }

    private synchronized boolean isFromFile() {
        load();
        return fromFile;
    }

    /** True when both Windows icon fonts were loaded from the vendor partition. */
    public static boolean iconFontsAvailable() {
        return MDL2.isFromFile() && CAM.isFromFile();
    }

    /** Text for an icon glyph: unchanged when the icon fonts are installed, otherwise every
     *  private-use code point is replaced by a plain Unicode symbol (or a bullet). */
    public static String glyph(String text) {
        if (text == null || iconFontsAvailable()) {
            return text;
        }
        return fallbackGlyphs(text);
    }

    /** Keep private-use glyphs when the exact face used for drawing is installed. */
    public static String glyph(WinFonts font, String text) {
        if (text == null || font.isFromFile()) {
            return text;
        }
        return fallbackGlyphs(text);
    }

    private static String fallbackGlyphs(String text) {
        StringBuilder out = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c >= 0xE000 && c <= 0xF8FF) {
                if (out == null) {
                    out = new StringBuilder(text.substring(0, i));
                }
                out.append(fallbackSymbol(c));
            } else if (out != null) {
                out.append(c);
            }
        }
        return out == null ? text : out.toString();
    }

    private static String fallbackSymbol(char c) {
        switch (c) {
            case 0xE722: return "●"; // photo
            case 0xE714: return "▶"; // video
            case 0xE7B0: return "↔"; // panorama
            case 0xE713: return "⚙"; // settings
            case 0xE769: return "‖"; // pause
            case 0xEA6E: return "⚡✕"; // flash off
            case 0xE95C: return "⚡A"; // flash auto
            case 0xE945: return "⚡"; // flash on
            case 0xEA7E: case 0xED45: case 0xEA7F: return "HDR";
            case 0xF086: case 0xF0F5: case 0xF087: case 0xF088: case 0xE916: return "⏱";
            case 0xE89E: return "⇄"; // front camera
            case 0xE96E: return "▾"; // chevron down
            case 0xE96D: return "▴"; // chevron up
            case 0xE91B: return "▣"; // gallery
            case 0xE710: return "+";
            case 0xE738: return "−";
            case 0xE8FB: return "✓"; // accept
            case 0xE7A6: return "↺"; // redo
            case 0xE7F1: return "SD";
            case 0xE0AE: return "▶"; // panorama arrow
            default: return "•";
        }
    }
}
