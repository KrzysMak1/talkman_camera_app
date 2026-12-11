// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;

import java.util.Locale;

/** Localized catalogue labels keyed by stable feature IDs and stored option values. */
final class WinSettingsTexts {
    private WinSettingsTexts() {}

    static String option(Context context, String id, String value, String fallback) {
        return localized(context, "lumia_settings_choice_" + id + "_"
                + value.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_"), fallback);
    }

    static String title(Context context, String id, String fallback) {
        return localized(context, "lumia_settings_extra_" + id, fallback);
    }

    private static String localized(Context context, String name, String fallback) {
        int id = context.getResources().getIdentifier(name, "string", context.getPackageName());
        return id == 0 ? fallback : context.getString(id);
    }
}
