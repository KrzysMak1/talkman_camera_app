// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import static org.junit.Assert.*;

public class LumiaPrimaryTimeoutGateTest {
    @Test public void actualOrdinaryDeadlineClaimsCurrentStillOnce() {
        Object still = new Object();
        LumiaPrimaryTimeoutGate gate = new LumiaPrimaryTimeoutGate(still, 20000L);
        assertEquals(15000L, gate.remainingMs(5000L));
        assertEquals(1L, gate.remainingMs(19999L));
        assertFalse(gate.claim(still, 19999L));
        assertEquals(0L, gate.remainingMs(20000L));
        assertTrue(gate.claim(still, 20000L));
        assertFalse(gate.claim(still, 20001L));
    }

    @Test public void completedOrdinaryStillCancelsBeforeNextStillDeadline() {
        Object first = new Object(), second = new Object();
        LumiaPrimaryTimeoutGate firstGate = new LumiaPrimaryTimeoutGate(first, 20000L);
        LumiaPrimaryTimeoutGate secondGate = new LumiaPrimaryTimeoutGate(second, 22000L);
        firstGate.cancel();
        assertFalse(firstGate.claim(first, 20000L));
        assertFalse(firstGate.claim(second, 22000L));
        assertFalse(secondGate.claim(first, 22000L));
        assertTrue(secondGate.claim(second, 22000L));
    }
}
