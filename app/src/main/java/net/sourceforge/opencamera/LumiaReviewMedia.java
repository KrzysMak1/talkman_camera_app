// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.util.Locale;

/** Formats the camera roll can open in the built-in review activity. */
final class LumiaReviewMedia {
    private LumiaReviewMedia() {}

    static boolean isGenericMime(String mime) {
        return mime == null || mime.isEmpty() || "application/octet-stream".equalsIgnoreCase(mime);
    }

    static String resolveMime(String mime, String filename) {
        if (isGenericMime(mime)) {
            if (filename == null) {
                return null;
            }
            String name = filename.toLowerCase(Locale.ROOT);
            int dot = name.lastIndexOf('.');
            if (dot < 0) {
                return null;
            }
            String extension = name.substring(dot + 1);
            switch (extension) {
                case "jpg":
                case "jpeg": return "image/jpeg";
                case "png": return "image/png";
                case "webp": return "image/webp";
                case "mp4": return "video/mp4";
                case "3gp": return "video/3gpp";
                case "webm": return "video/webm";
                default: return null;
            }
        }
        String normalized = mime.toLowerCase(Locale.ROOT);
        switch (normalized) {
            case "image/jpeg":
            case "image/png":
            case "image/webp":
            case "video/mp4":
            case "video/3gpp":
            case "video/webm":
                return normalized;
            default:
                return null;
        }
    }
}
