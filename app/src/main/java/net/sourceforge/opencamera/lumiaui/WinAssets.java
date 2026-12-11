// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.io.File;

/** Location of the optional Windows-derived assets. They are not part of the APK: the ROM
 *  (device tree extract-all.sh) installs them under /vendor/etc/lumiacamera and every user
 *  falls back gracefully when a file is missing. */
public final class WinAssets {
    public static final String DIR = "/vendor/etc/lumiacamera";

    private WinAssets() {
    }

    public static File font(String name) {
        return new File(DIR + "/fonts", name);
    }

    public static File sound(String name) {
        return new File(DIR + "/sounds", name);
    }

    public static File icon(String name) {
        return new File(DIR + "/icons", name);
    }

    public static boolean usable(File file) {
        try {
            return file.isFile() && file.canRead() && file.length() > 0;
        } catch (SecurityException e) {
            return false;
        }
    }
}
