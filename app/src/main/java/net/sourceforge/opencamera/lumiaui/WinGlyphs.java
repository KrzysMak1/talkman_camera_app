// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

/** Font glyphs used by the Windows-style camera controls. */
enum WinGlyphs {
    PHOTO(WinFonts.CAM, "\uE722"), // wp_ss_20261120_0015.png, NCC 1.0000
    VIDEO(WinFonts.CAM, "\uE714"), // blok3.mp4@5s, NCC 0.8850
    PANORAMA(WinFonts.CAM, "\uE7B0"), // blok12.mp4@5s, NCC 0.9879
    SETTINGS(WinFonts.CAM, "\uE713"), // wp_ss_20261120_0015.png, NCC 0.9997
    PAUSE(WinFonts.MDL2, "\uE769"), // blok3.mp4@10s, NCC 0.9929
    RESUME(WinFonts.MDL2, "\uE769"), // blok3.mp4@13s, NCC 0.9918
    FLASH_OFF(WinFonts.CAM, "\uEA6E"), // blok4.mp4@15s, NCC 0.9508
    FLASH_AUTO(WinFonts.CAM, "\uE95C"), // wp_ss_20261120_0016.png, NCC 0.9591
    FLASH_ON(WinFonts.CAM, "\uE945"), // blok4.mp4@17s, NCC 0.9141
    HDR_OFF(WinFonts.CAM, "\uEA7E"), // blok4.mp4@46s, NCC 0.8328
    HDR_AUTO(WinFonts.CAM, "\uED45"), // blok4.mp4@33s, NCC 0.8673
    HDR_ON(WinFonts.CAM, "\uEA7F"), // wp_ss_20261120_0015.png, NCC 0.9988
    TIMER_OFF(WinFonts.CAM, "\uF086"), // wp_ss_20261120_0015.png, NCC 0.9996
    TIMER_2(WinFonts.CAM, "\uF0F5"), // blok4.mp4@50s, NCC 0.9103
    TIMER_5(WinFonts.CAM, "\uF087"), // blok4.mp4@52s, NCC 0.9106
    TIMER_10(WinFonts.CAM, "\uF088"), // blok4.mp4@55s, NCC 0.9502
    FRONT_CAMERA(WinFonts.CAM, "\uE89E"), // wp_ss_20261120_0015.png, NCC 0.9943
    CHEVRON_DOWN(WinFonts.MDL2, "\uE96E"), // wp_ss_20261120_0015.png, NCC 0.9241
    CHEVRON_UP(WinFonts.MDL2, "\uE96D"), // wp_ss_20261120_0016.png, NCC 0.9244
    VIDEO_LIGHT_OFF(WinFonts.CAM, "\uEA74"), // blok3.mp4@5s, NCC 0.9107
    SLOW_MOTION_ON(WinFonts.CAM, "\uEA79"), // Windows Camera WP.dll constant table at file offset 0x211a1c, next to EA7A (off)
    SLOW_MOTION_OFF(WinFonts.CAM, "\uEA7A"), // wp_ss_20261124_0014 and wp_ss_20261124_0058; Windows Camera WP.dll string at VA 0x612C24
    GALLERY(WinFonts.MDL2, "\uE91B"), // Empty roll fallback. In the reference the roll displays a thumbnail.
    TIMER_OTHER(WinFonts.MDL2, "\uE916"); // Generic stopwatch for Android-only delays.

    final WinFonts font;
    final String text;

    WinGlyphs(WinFonts font, String text) {
        this.font = font;
        this.text = text;
    }
}
