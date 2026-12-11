// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/**
 * Truthful status text for the "Opcje Lumii" catalogue (assets/lumia_features.json, field "implementation").
 * null means a usable path exists; it is not a claim of Windows image quality.
 */
public final class LumiaFeatureStatus {
    private LumiaFeatureStatus() {}

    public static final String PENDING = "Opcja przygotowana — funkcja jeszcze nieaktywna";
    public static final String WINDOWS_UI = "Działa w interfejsie Windows aparatu — ustawiasz to na ekranie aparatu";
    public static final String NOT_ON_950 = "Aplikacja Aparat w Windows na Lumii 950 nie ma tej funkcji";
    public static final String HARDWARE_LIMIT = "Ograniczenie sprzętu tego telefonu";

    /** Message for an implementation kind that is not configured in this panel, else null. */
    public static String forImplementation(String impl) {
        if (impl == null) return null;
        switch (impl) {
            case "pending": return PENDING;
            case "windows_ui": return WINDOWS_UI;
            case "not_on_950": return NOT_ON_950;
            case "hardware_limit": return HARDWARE_LIMIT;
            default: return null;
        }
    }
}
