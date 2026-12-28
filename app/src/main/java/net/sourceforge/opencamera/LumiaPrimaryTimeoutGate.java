// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** One actual submitted still's monotonic deadline. Caller holds the controller lock. */
public final class LumiaPrimaryTimeoutGate {
    private final Object owner;
    private final long deadlineMs;
    private boolean armed = true;

    public LumiaPrimaryTimeoutGate(Object owner, long deadlineMs) {
        this.owner = owner;
        this.deadlineMs = deadlineMs;
    }

    /** Caller supplies the same monotonic clock used to establish the deadline. */
    public long remainingMs(long elapsedMs) {
        return Math.max(0L, deadlineMs - elapsedMs);
    }

    /** The current exact owner can claim the reached deadline once. */
    public boolean claim(Object currentOwner, long elapsedMs) {
        if (!armed || owner == null || owner != currentOwner || remainingMs(elapsedMs) != 0L)
            return false;
        armed = false;
        return true;
    }

    public void cancel() { armed = false; }
}
