// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.preview;

/** One actual touch-only AF ownership token, never a camera or timing policy. */
final class LumiaTapRelease {
    static final class Token {
        private final Object owner;
        private Token(Object owner) { this.owner = owner; }
    }

    private Token current;
    private int heldKeyMask;

    synchronized Token arm(Object owner) {
        if (heldKeyMask != 0) return null;
        return current = new Token(owner);
    }

    synchronized void invalidate() {
        current = null;
    }

    synchronized void observeKey(int mask, boolean down) {
        current = null;
        if (down) heldKeyMask |= mask;
        else heldKeyMask &= ~mask;
    }

    synchronized boolean consume(Token token, Object owner) {
        if (heldKeyMask != 0 || token == null || token != current || token.owner != owner)
            return false;
        current = null;
        return true;
    }
}
