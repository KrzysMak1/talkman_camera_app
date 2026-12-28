// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import static org.junit.Assert.*;

public class LumiaPrimaryRefreshPolicyTest {
    @Test public void ordinaryFreshAndPreviouslyCleanReaderCanReserveNextStill() {
        assertEquals(LumiaPrimaryRefreshPolicy.FRESH_READER,
                LumiaPrimaryRefreshPolicy.reservationKind(true,false,false,true,true));
        assertEquals(LumiaPrimaryRefreshPolicy.CLEAN_REUSE,
                LumiaPrimaryRefreshPolicy.reservationKind(false,true,false,true,true));
        assertEquals(LumiaPrimaryRefreshPolicy.NONE,
                LumiaPrimaryRefreshPolicy.reservationKind(false,true,true,true,true));
        assertEquals(LumiaPrimaryRefreshPolicy.NONE,
                LumiaPrimaryRefreshPolicy.reservationKind(false,true,false,true,false));
    }

    @Test public void ordinaryPreShutterFallbackReusesOrConfiguresOnce() {
        assertEquals(LumiaPrimaryRefreshPolicy.REUSE,
                LumiaPrimaryRefreshPolicy.fallbackMode(false,false,true,true,true,false));
        assertEquals(LumiaPrimaryRefreshPolicy.CONFIGURE,
                LumiaPrimaryRefreshPolicy.fallbackMode(false,false,true,true,false,true));
        assertEquals(LumiaPrimaryRefreshPolicy.NONE,
                LumiaPrimaryRefreshPolicy.fallbackMode(false,true,true,true,true,false));
        assertEquals(LumiaPrimaryRefreshPolicy.NONE,
                LumiaPrimaryRefreshPolicy.fallbackMode(false,false,false,true,true,false));
        assertEquals(LumiaPrimaryRefreshPolicy.NONE,
                LumiaPrimaryRefreshPolicy.fallbackMode(true,false,true,true,true,false));
    }

    @Test public void successiveOrdinaryRepeatingRequestsOnSameSessionRemainDistinct() {
        Object session = new Object(), first = new Object(), second = new Object();
        assertTrue(LumiaPrimaryRefreshPolicy.matchesPreview(session,first,4,session,first,4));
        assertFalse(LumiaPrimaryRefreshPolicy.matchesPreview(session,second,5,session,first,4));
        assertFalse(LumiaPrimaryRefreshPolicy.matchesPreview(session,second,5,session,second,4));
        assertTrue(LumiaPrimaryRefreshPolicy.matchesPreview(session,second,5,session,second,5));
    }
}
