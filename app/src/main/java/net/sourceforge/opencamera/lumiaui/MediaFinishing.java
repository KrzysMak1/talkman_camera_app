// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Photos which are already published but still being rewritten in the background (ARC). The saver calls
 *  {@link #begin} and {@link #end} with the MediaStore URI; the viewer shows "finishing" meanwhile. */
public final class MediaFinishing {
    private static final Map<Long, Integer> PENDING = new HashMap<>();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private MediaFinishing() {}

    /** The row id of a MediaStore item URI, or -1. Volume names differ between callers, ids do not. */
    static long id(String uri) {
        if (uri == null || !uri.startsWith("content://media/")) return -1;
        try {
            return Long.parseLong(uri.substring(uri.lastIndexOf('/') + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void begin(String uri) {
        long id = id(uri);
        if (id < 0) return;
        synchronized (PENDING) {
            Integer count = PENDING.get(id);
            PENDING.put(id, count == null ? 1 : count + 1);
        }
        changed();
    }

    public static void end(String uri) {
        long id = id(uri);
        synchronized (PENDING) {
            Integer count = PENDING.get(id);
            if (count == null) return;
            if (count > 1) PENDING.put(id, count - 1);
            else PENDING.remove(id);
        }
        changed();
    }

    public static boolean isPending(String uri) {
        long id = id(uri);
        synchronized (PENDING) {
            return PENDING.containsKey(id);
        }
    }

    /** Listeners run on the calling thread. */
    public static void addListener(Runnable listener) { LISTENERS.add(listener); }

    public static void removeListener(Runnable listener) { LISTENERS.remove(listener); }

    private static void changed() {
        for (Runnable listener : LISTENERS) listener.run();
    }
}
