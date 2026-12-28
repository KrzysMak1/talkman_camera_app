// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.util.function.Consumer;

/** One actual submitted still's controller-owned RAW/result join. Caller holds its controller lock. */
public final class LumiaPrimaryRawPair<I, R> {
    public static final class Match<I, R> {
        public final I image;
        public final R result;
        private Match(I image, R result) { this.image = image; this.result = result; }
    }

    private final Object owner;
    private final Consumer<I> release;
    private I image;
    private R result;
    private long imageNs, resultNs;
    private boolean rejected, handedOff;

    public LumiaPrimaryRawPair(Object owner, Consumer<I> release) {
        this.owner = owner;
        this.release = release;
    }

    public void offerImage(Object current, I value, long timestamp) {
        if (value == null) return;
        if (owner == null || owner != current || rejected || handedOff || timestamp <= 0
                || result != null && timestamp != resultNs) {
            release.accept(value);
            return;
        }
        // Only one buffer belongs to this ordinary one-target request. Before a result can
        // distinguish them, two positive buffers are ambiguous; never select one by FIFO.
        if (image != null) {
            release.accept(value);
            reject();
            return;
        }
        image = value;
        imageNs = timestamp;
    }

    public void offerResult(Object current, R value, long timestamp) {
        if (owner == null || owner != current || rejected || handedOff) return;
        if (value == null || timestamp <= 0 || result != null) {
            reject();
            return;
        }
        result = value;
        resultNs = timestamp;
        if (image != null && imageNs != resultNs) {
            release.accept(image);
            image = null;
        }
    }

    public Match<I, R> take(Object current) {
        if (owner == null || owner != current || rejected || handedOff || image == null
                || result == null || imageNs != resultNs) return null;
        Match<I, R> match = new Match<>(image, result);
        image = null;
        result = null;
        handedOff = true;
        return match;
    }

    /** Releases only a still controller-owned buffer, never a transferred Match. */
    public void reject() {
        if (image != null) release.accept(image);
        image = null;
        result = null;
        rejected = true;
    }
}
