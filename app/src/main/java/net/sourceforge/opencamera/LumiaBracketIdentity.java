// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.util.List;

/** Identity witness for one already requested fast bracket. No image or file ownership. */
final class LumiaBracketIdentity {
    final Object controller, session, jpegReader, rawReader, callback;
    private final Object[] requests;
    private final int sequence;
    private final long[] jpegNs, rawNs;
    private final byte[][] jpegBytes;
    private int jpegCount, rawCount;
    private boolean rejected;

    LumiaBracketIdentity(Object controller, Object session, Object jpegReader, Object rawReader,
                         Object callback, List<?> requests, int sequence) {
        this.controller = controller; this.session = session; this.jpegReader = jpegReader;
        this.rawReader = rawReader; this.callback = callback; this.requests = requests.toArray();
        this.sequence = sequence;
        jpegNs = new long[this.requests.length]; rawNs = new long[this.requests.length];
        jpegBytes = new byte[this.requests.length][];
        rejected = sequence < 0 || (this.requests.length != 2 && this.requests.length != 3);
    }

    synchronized boolean owner(Object camera, Object session, Object jpeg, Object raw, Object callback) {
        return controller == camera && this.session == session && jpegReader == jpeg
                && rawReader == raw && this.callback == callback;
    }

    synchronized boolean request(Object session, Object request) {
        if (this.session != session) return false;
        for (Object value : requests) if (value == request) return true;
        return false;
    }

    synchronized boolean sequence(Object session, int sequence) {
        return this.session == session && this.sequence == sequence;
    }

    synchronized void reject() { rejected = true; }
    synchronized boolean rejected() { return rejected; }
    int size() { return requests.length; }

    synchronized void jpeg(byte[] bytes, long ns) {
        if (rejected) return;
        int i = jpegCount;
        if (bytes == null || i >= requests.length || ns <= 0 || (i > 0 && ns <= jpegNs[i - 1])
                || (i < rawCount && rawNs[i] != ns)) { reject(); return; }
        jpegBytes[i] = bytes; jpegNs[i] = ns; jpegCount++;
    }

    synchronized void raw(Object request, int sequence, long imageNs, long resultNs) {
        if (rejected) return;
        int i = rawCount;
        if (i >= requests.length || this.sequence != sequence || requests[i] != request
                || imageNs <= 0 || imageNs != resultNs || (i > 0 && imageNs <= rawNs[i - 1])
                || (i < jpegCount && jpegNs[i] != imageNs)) { reject(); return; }
        rawNs[i] = imageNs; rawCount++;
    }

    synchronized boolean matchesJpegs(List<byte[]> images) {
        if (rejected || jpegCount != size() || images.size() != size()) return false;
        for (int i = 0; i < size(); i++) if (jpegBytes[i] != images.get(i)) return false;
        return true;
    }

    synchronized boolean joined() {
        return !rejected && jpegCount == size() && rawCount == size();
    }
}
