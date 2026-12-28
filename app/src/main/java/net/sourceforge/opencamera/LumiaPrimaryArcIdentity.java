// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Exact ownership of one ordinary JPEG/RAW capture. No Android or renderer dependency. */
public final class LumiaPrimaryArcIdentity {
    private final Object controller, session, jpegReader, rawReader, request, callback;
    private int sequence = -1;
    private Object result, raw;
    private byte[] jpeg;
    private long resultNs, jpegNs;
    private boolean cancelled;
    private boolean resultDispatched, completionDispatched;
    private Object deliveredRaw;
    private boolean deliveredRawClosed;
    private Runnable rawClosedListener;

    public LumiaPrimaryArcIdentity(Object controller, Object session, Object jpegReader,
                                  Object rawReader, Object request, Object callback) {
        this.controller = controller; this.session = session; this.jpegReader = jpegReader;
        this.rawReader = rawReader; this.request = request; this.callback = callback;
        if (controller == null || session == null || jpegReader == null || rawReader == null
                || request == null || callback == null) cancelled = true;
    }

    public synchronized boolean owner(Object c, Object s, Object j, Object r, Object cb) {
        return controller == c && session == s && jpegReader == j && rawReader == r && callback == cb;
    }

    public synchronized boolean request(Object s, Object q) {
        return session == s && request == q;
    }

    public synchronized boolean sequence(Object s, int id) {
        return session == s && sequence >= 0 && sequence == id;
    }

    public synchronized void submitted(int id) {
        if (cancelled || sequence >= 0 || id < 0) { cancelled = true; return; }
        sequence = id;
    }

    public synchronized void result(Object s, Object q, int id, Object value, long timestamp) {
        if (cancelled || !request(s,q) || !sequence(s,id)) return;
        if (result != null || value == null || timestamp <= 0) { cancelled = true; return; }
        result = value; resultNs = timestamp;
        if (jpegNs != 0 && jpegNs != resultNs) cancelled = true;
    }

    public synchronized void jpeg(Object c, Object s, Object j, Object r, Object cb,
                                  byte[] value, long timestamp) {
        if (cancelled) return;
        if (!owner(c,s,j,r,cb) || sequence < 0 || jpeg != null || value == null || timestamp <= 0) {
            cancelled = true; return;
        }
        jpeg = value; jpegNs = timestamp;
        if (resultNs != 0 && resultNs != jpegNs) cancelled = true;
    }

    public synchronized void raw(Object c, Object s, Object j, Object r, Object cb,
                                 Object value, Object metadata, long timestamp) {
        if (cancelled) return;
        if (!owner(c,s,j,r,cb) || raw != null || value == null || result == null
                || result != metadata || jpeg == null || timestamp <= 0
                || timestamp != resultNs || timestamp != jpegNs) {
            cancelled = true; return;
        }
        raw = value;
    }

    /** Result routing is independent from ARC packet eligibility: cancelled ARC may still finish native JPEG. */
    public synchronized boolean claimResultDispatch(Object current, Object c, Object s, Object j,
                                                     Object r, Object q, Object cb, int id) {
        if (this != current || !owner(c,s,j,r,cb) || !request(s,q) || !sequence(s,id)
                || resultDispatched) return false;
        resultDispatched = true;
        return true;
    }

    /** The exact posted UI completion belongs to this same owner once, never a later still. */
    public synchronized boolean claimCompletionDispatch(Object current, Object c, Object s,
                                                         Object j, Object r, Object cb) {
        if (this != current || !owner(c,s,j,r,cb) || !resultDispatched || completionDispatched)
            return false;
        completionDispatched = true;
        return true;
    }

    /** Separate from renderer acceptance; records the actual ordinary callback's source lease. */
    public synchronized void deliveredRaw(Object c, Object s, Object j, Object r, Object cb, Object value) {
        if (owner(c,s,j,r,cb) && value != null && deliveredRaw == null) deliveredRaw = value;
    }

    /** Called only after the actual JPEG-only RawImage has been closed by the application. */
    public void acknowledgeRawClosed(Object value) {
        final Runnable released;
        synchronized (this) {
            if (value == null || deliveredRaw != value || deliveredRawClosed) return;
            deliveredRawClosed = true;
            released = rawClosedListener;
            rawClosedListener = null;
        }
        if (released != null) released.run();
    }

    public synchronized boolean rawLeaseOutstanding() {
        return deliveredRaw != null && !deliveredRawClosed;
    }

    /** One actual lease-close witness. Never invoke under the token monitor. */
    public void whenRawClosed(Runnable released) {
        boolean now;
        synchronized (this) {
            now = deliveredRaw == null || deliveredRawClosed;
            if (!now && rawClosedListener == null) rawClosedListener = released;
        }
        if (now) released.run();
    }

    public synchronized boolean exactRawClosed() {
        return raw != null && raw == deliveredRaw && deliveredRawClosed;
    }

    public synchronized boolean jpegMatches(byte[] value) {
        return !cancelled && jpeg != null && jpeg == value;
    }

    public synchronized boolean rawMatches(Object value) {
        return !cancelled && raw != null && raw == value;
    }

    public synchronized byte[] jpegBytes() { return jpeg; }
    public synchronized boolean cancelled() { return cancelled; }
    public synchronized void cancel() { cancelled = true; }
    public boolean controllerMatches(Object c) { return controller == c; }
}
