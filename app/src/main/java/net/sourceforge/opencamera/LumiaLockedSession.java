// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

/** What the camera saved while the phone was locked, in the current locked session: the only media which
 *  may be shown over the lock screen. Kept in memory only, so a new process knows nothing and shows
 *  nothing. A session starts when the camera is in front over the keyguard and ends when the phone is
 *  unlocked or the screen goes off. */
final class LumiaLockedSession {
    private static long startedAt; // 0: no locked session
    private static final LinkedHashMap<String, String> SAVED = new LinkedHashMap<>(); // key -> reference

    private LumiaLockedSession() {}

    /** The camera is in front over the keyguard. */
    static synchronized void begin(long now) {
        if (startedAt == 0) startedAt = now;
    }

    static synchronized void end() {
        startedAt = 0;
        SAVED.clear();
    }

    /** @param reference content URI or file path
     *  @param takenAt when the capture or recording started
     *  @param locked whether the keyguard is locked while it is saved */
    static synchronized void saved(String reference, long takenAt, boolean locked) {
        if (!locked) {
            end();
        } else if (reference != null && startedAt != 0 && takenAt >= startedAt) {
            SAVED.put(key(reference), reference);
        }
    }

    /** The media scanner's name for something already listed. */
    static synchronized void alias(String listed, String uri) {
        if (listed != null && uri != null && SAVED.containsKey(key(listed))) SAVED.put(key(uri), uri);
    }

    static synchronized boolean contains(String reference) {
        return reference != null && SAVED.containsKey(key(reference));
    }

    static synchronized List<String> newestFirst() {
        List<String> list = new ArrayList<>(SAVED.values());
        Collections.reverse(list);
        return list;
    }

    /** MediaStore rows are one id space; volume and collection names differ between callers. */
    private static String key(String reference) {
        if (reference.startsWith("content://media/")) {
            return "media:" + reference.substring(reference.lastIndexOf('/') + 1);
        }
        return reference;
    }

    // ---- Android side ----

    static boolean locked(Context context) {
        KeyguardManager keyguard = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return keyguard != null && keyguard.isKeyguardLocked();
    }

    /** Starts or ends the session according to the keyguard. */
    static void follow(Context context) {
        if (locked(context)) begin(System.currentTimeMillis());
        else end();
    }

    static void record(Context context, String reference, long takenAt) {
        saved(reference, takenAt, locked(context));
    }

    /** Once per process. The broadcasts come from the system only. */
    static void install(Context application) {
        IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        application.registerReceiver(new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) follow(context);
                else end();
            }
        }, filter);
    }
}
