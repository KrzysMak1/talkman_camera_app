// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Ordinary pre-shutter isolation decisions; actual controller/session/reader proofs are supplied by caller. */
public final class LumiaPrimaryRefreshPolicy {
    public static final int NONE = 0, REUSE = 1, CONFIGURE = 2, FRESH_READER = 3, CLEAN_REUSE = 4;

    private LumiaPrimaryRefreshPolicy() { }

    public static int reservationKind(boolean fresh, boolean needsRefresh, boolean inFlight,
                                      boolean sameReaders, boolean leasesClear) {
        if (inFlight || !sameReaders || !leasesClear) return NONE;
        if (fresh) return FRESH_READER;
        return needsRefresh ? CLEAN_REUSE : NONE;
    }

    /** Exact real repeating request and returned sequence, never another preview on the same session. */
    public static boolean matchesPreview(Object expectedSession, Object expectedRequest, int expectedSequence,
                                         Object session, Object request, int sequence) {
        return expectedSession != null && expectedRequest != null && expectedSequence >= 0
                && expectedSession == session && expectedRequest == request && expectedSequence == sequence;
    }

    /** At most one fallback; neither decision submits an exposure. */
    public static int fallbackMode(boolean ready, boolean alreadyFallback, boolean leasesClear,
                                   boolean ordinaryOwner, boolean knownPreview, boolean noSession) {
        if (ready || alreadyFallback || !leasesClear || !ordinaryOwner) return NONE;
        if (knownPreview) return REUSE;
        return noSession ? CONFIGURE : NONE;
    }
}
