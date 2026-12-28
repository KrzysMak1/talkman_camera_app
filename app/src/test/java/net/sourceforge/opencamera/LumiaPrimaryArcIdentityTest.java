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

    @Test public void delayedOrdinaryCompletionRemainsOwnedByItsSubmittedStill() {
        Fixture first = new Fixture(), second = new Fixture();
        assertTrue(first.id.claimResultDispatch(first.id, first.controller, first.session, first.jpegReader,
                first.rawReader, first.request, first.callback, 7));
        assertTrue(first.id.claimCompletionDispatch(first.id, first.controller, first.session, first.jpegReader,
                first.rawReader, first.callback));
        assertTrue(second.id.claimResultDispatch(second.id, second.controller, second.session, second.jpegReader,
                second.rawReader, second.request, second.callback, 7));
        assertFalse(first.id.claimCompletionDispatch(second.id, second.controller, second.session, second.jpegReader,
                second.rawReader, second.callback));
        Fixture delayed = new Fixture();
        assertTrue(delayed.id.claimResultDispatch(delayed.id, delayed.controller, delayed.session,
                delayed.jpegReader, delayed.rawReader, delayed.request, delayed.callback, 7));
        assertFalse(delayed.id.claimCompletionDispatch(second.id, second.controller, second.session,
                second.jpegReader, second.rawReader, second.callback));
        assertTrue(second.id.claimCompletionDispatch(second.id, second.controller, second.session, second.jpegReader,
                second.rawReader, second.callback));
    }

    @Test public void completedOrdinaryRawMustBeActuallyClosedBeforeReaderRefresh() {
        Fixture f = new Fixture();
        f.jpeg(); f.result(); f.raw();
        f.id.deliveredRaw(f.controller,f.session,f.jpegReader,f.rawReader,f.callback,f.raw);
        assertFalse(f.id.exactRawClosed()); // a saver may still own the RAW
        f.id.acknowledgeRawClosed(f.raw);
        assertTrue(f.id.exactRawClosed());
    }

    @Test public void ordinaryDngLeaseRecoveryWaitsForActualClose() {
        Fixture f = new Fixture();
        f.jpeg(); f.result(); f.raw();
        f.id.deliveredRaw(f.controller,f.session,f.jpegReader,f.rawReader,f.callback,f.raw);
        java.util.concurrent.atomic.AtomicInteger resumed = new java.util.concurrent.atomic.AtomicInteger();
        f.id.whenRawClosed(resumed::incrementAndGet);
        assertTrue(f.id.rawLeaseOutstanding());
        assertEquals(0, resumed.get());
        f.id.acknowledgeRawClosed(f.raw);
        assertFalse(f.id.rawLeaseOutstanding());
        assertEquals(1, resumed.get());
        f.id.acknowledgeRawClosed(f.raw);
        assertEquals(1, resumed.get());
    }

    @Test public void ordinaryDngOwnershipDoesNotAuthorizeReaderRefresh() {
        Fixture f = new Fixture();
        f.jpeg(); f.result(); f.raw();
        f.id.deliveredRaw(f.controller,f.session,f.jpegReader,f.rawReader,f.callback,f.raw);
        assertFalse(f.id.exactRawClosed()); // no app close acknowledgement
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
