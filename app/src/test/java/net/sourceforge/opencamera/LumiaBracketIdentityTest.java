// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class LumiaBracketIdentityTest {
    private final Object owner = new Object(), session = new Object(), jpeg = new Object(),
            raw = new Object(), cb = new Object(), r1 = new Object(), r2 = new Object(), r3 = new Object();
    private final byte[] a = {1}, b = {2}, c = {3};

    private LumiaBracketIdentity two() {
        return new LumiaBracketIdentity(owner, session, jpeg, raw, cb, Arrays.asList(r1, r2), 8);
    }

    @Test public void actualTwoFrameBothDeliveryOrders() {
        for (boolean rawFirst : new boolean[]{true, false}) {
            LumiaBracketIdentity t = two();
            assertTrue(t.owner(owner, session, jpeg, raw, cb));
            if (rawFirst) { t.raw(r1, 8, 41, 41); t.raw(r2, 8, 53, 53); }
            t.jpeg(a, 41); t.jpeg(b, 53);
            assertTrue(t.matchesJpegs(Arrays.asList(a,b)));
            if (!rawFirst) { t.raw(r1, 8, 41, 41); t.raw(r2, 8, 53, 53); }
            assertTrue(t.joined());
        }
    }

    @Test public void actualThreeFrameInterleaving() {
        LumiaBracketIdentity t = new LumiaBracketIdentity(owner, session, jpeg, raw, cb,
                Arrays.asList(r1,r2,r3), 9);
        t.raw(r1, 9, 41, 41); t.jpeg(a, 41); t.jpeg(b, 53);
        t.raw(r2, 9, 53, 53); t.raw(r3, 9, 69, 69); t.jpeg(c, 69);
        assertTrue(t.joined()); assertTrue(t.matchesJpegs(Arrays.asList(a,b,c)));
        assertFalse(t.matchesJpegs(Arrays.asList(a,c,b)));
    }

    @Test public void differentOrdinaryBatchIsNotJoined() {
        LumiaBracketIdentity t = two();
        t.jpeg(a, 41); t.jpeg(b, 53);
        t.raw(r1, 8, 42, 42); t.raw(r2, 8, 53, 53);
        assertFalse(t.joined()); assertTrue(t.rejected());
    }

    @Test public void requestAndCallbackIdentityRemainDistinct() {
        LumiaBracketIdentity t = two();
        assertFalse(t.owner(owner, session, jpeg, raw, new Object()));
        assertTrue(t.request(session, r1)); assertFalse(t.request(session, r3));
        assertTrue(t.sequence(session, 8)); assertFalse(t.sequence(session, 9));
        t.raw(r1, 9, 41, 41); assertTrue(t.rejected());
    }
}
