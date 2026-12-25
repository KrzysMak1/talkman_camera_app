// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.DocumentsContract;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.PreferenceKeys;

import java.io.File;

/** SDCardIcon.xaml. The host starts the storyboard only while writing to removable storage. */
final class SdCardIconView extends TextView {
    private long started;

    SdCardIconView(Context context) {
        super(context);
        setTypeface(WinFonts.MDL2.get(context));
        setText(WinFonts.glyph(WinFonts.MDL2, "\uE7F1"));
        setTextColor(WinPalette.GLYPH);
        setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(context, 25));
        setGravity(Gravity.CENTER);
        setIncludeFontPadding(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
    }

    private final Runnable animate = new Runnable() {
        @Override
        public void run() {
            if (getVisibility() != VISIBLE) return;
            setAlpha(WindowsScreensState.sdOpacity(SystemClock.uptimeMillis() - started));
            postOnAnimation(this);
        }
    };

    void setWriting(boolean writing) {
        if (writing == (getVisibility() == VISIBLE)) return;
        removeCallbacks(animate);
        setVisibility(writing ? VISIBLE : GONE);
        if (writing) {
            started = SystemClock.uptimeMillis();
            setAlpha(0);
            postOnAnimation(animate);
        }
        WindowsScreens.log(writing ? "sd writing" : "sd idle");
    }

    static boolean removableDestination(Context context, SharedPreferences preferences) {
        StorageManager manager = context.getSystemService(StorageManager.class);
        if (manager == null) return false;
        try {
            if (preferences.getBoolean(PreferenceKeys.UsingSAFPreferenceKey, false)) {
                Uri tree = Uri.parse(preferences.getString(PreferenceKeys.SaveLocationSAFPreferenceKey, ""));
                if (tree == null || !"com.android.externalstorage.documents".equals(tree.getAuthority())) {
                    return false;
                }
                String document = DocumentsContract.getTreeDocumentId(tree);
                int separator = document.indexOf(':');
                if (separator <= 0) return false;
                String uuid = document.substring(0, separator);
                for (StorageVolume volume : manager.getStorageVolumes()) {
                    if (volume.isRemovable() && uuid.equalsIgnoreCase(volume.getUuid())) return true;
                }
                return false;
            }
            String path = preferences.getString(PreferenceKeys.SaveLocationPreferenceKey, "");
            if (MainActivity.useScopedStorage() || !path.startsWith("/")) return false;
            StorageVolume volume = manager.getStorageVolume(new File(path));
            return volume != null && volume.isRemovable();
        } catch (RuntimeException ignored) {
            return false;
        }
    }
}
