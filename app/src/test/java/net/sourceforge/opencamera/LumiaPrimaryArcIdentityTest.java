// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import static org.junit.Assert.*;

public class LumiaPrimaryArcIdentityTest {
    private static final class Fixture {
        final Object controller = new Object(), session = new Object(), jpegReader = new Object();
        final Object rawReader = new Object(), request = new Object(), callback = new Object();
        final Object result = new Object(), raw = new Object();
        final byte[] jpeg = {1, 2, 3};
        final LumiaPrimaryArcIdentity id = new LumiaPrimaryArcIdentity(controller, session,
                jpegReader, rawReader, request, callback);
        Fixture() { id.submitted(7); }
        void jpeg() { id.jpeg(controller,session,jpegReader,rawReader,callback,jpeg,100L); }
        void result() { id.result(session,request,7,result,100L); }
        void raw() { id.raw(controller,session,jpegReader,rawReader,callback,raw,result,100L); }
    }

    @Test public void bothOrdinaryArrivalOrdersMatchExactOwner() {
        for (boolean jpegFirst : new boolean[] {true,false}) {
            Fixture f = new Fixture();
            if (jpegFirst) { f.jpeg(); f.result(); }
            else { f.result(); f.jpeg(); }
            f.raw();
            assertTrue(f.id.jpegMatches(f.jpeg));
            assertTrue(f.id.rawMatches(f.raw));
            assertTrue(f.id.controllerMatches(f.controller));
            assertFalse(f.id.jpegMatches(f.jpeg.clone()));
        }
    }

    @Test public void consecutiveOrdinaryCapturesRemainSeparate() {
        Fixture first = new Fixture(), second = new Fixture();
        first.jpeg(); first.result(); first.raw();
        second.result(); second.jpeg(); second.raw();
        assertFalse(first.id.jpegMatches(second.jpeg));
        assertFalse(second.id.rawMatches(first.raw));
        assertTrue(second.id.rawMatches(second.raw));
        first.id.cancel();
        assertFalse(first.id.jpegMatches(first.jpeg));
        assertTrue(second.id.jpegMatches(second.jpeg));
    }
}
