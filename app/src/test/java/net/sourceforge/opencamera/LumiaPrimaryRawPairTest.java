// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import static org.junit.Assert.*;

public class LumiaPrimaryRawPairTest {
    private static final class Buffer {
        int closed;
        void close() { closed++; }
    }

    @Test public void actualSinglePairMatchesInEitherOrdinaryArrivalOrder() {
        for (boolean imageFirst : new boolean[]{true,false}) {
            Object owner = new Object(), result = new Object();
            Buffer image = new Buffer();
            LumiaPrimaryRawPair<Buffer,Object> slot = new LumiaPrimaryRawPair<>(owner,Buffer::close);
            if (imageFirst) {
                slot.offerImage(owner,image,100L);
                assertNull(slot.take(owner));
                slot.offerResult(owner,result,100L);
            } else {
                slot.offerResult(owner,result,100L);
                assertNull(slot.take(owner));
                slot.offerImage(owner,image,100L);
            }
            LumiaPrimaryRawPair.Match<Buffer,Object> pair = slot.take(owner);
            assertNotNull(pair);
            assertSame(image,pair.image);
            assertSame(result,pair.result);
            assertNull(slot.take(owner));
            slot.reject();
            assertEquals(0,image.closed);
            image.close();
            assertEquals(1,image.closed);
        }
    }

    @Test public void ordinaryLateRawDoesNotReplaceCurrentResult() {
        Object owner = new Object(), result = new Object();
        Buffer earlier = new Buffer(), current = new Buffer();
        LumiaPrimaryRawPair<Buffer,Object> slot = new LumiaPrimaryRawPair<>(owner,Buffer::close);
        slot.offerImage(owner,earlier,90L);
        slot.offerResult(owner,result,100L);
        assertEquals(1,earlier.closed);
        slot.offerImage(owner,current,100L);
        assertSame(current,slot.take(owner).image);
        assertEquals(0,current.closed);
    }

    @Test public void twoEarlyBuffersAreNotAnOrdinaryPair() {
        Object owner = new Object();
        Buffer one = new Buffer(), two = new Buffer();
        LumiaPrimaryRawPair<Buffer,Object> slot = new LumiaPrimaryRawPair<>(owner,Buffer::close);
        slot.offerImage(owner,one,90L);
        slot.offerImage(owner,two,100L);
        slot.offerResult(owner,new Object(),100L);
        assertNull(slot.take(owner));
        assertEquals(1,one.closed);
        assertEquals(1,two.closed);
    }

    @Test public void disarmedCurrentSlotRemainsRejectedUntilItsOwnerTerminal() {
        Object owner = new Object();
        Buffer held = new Buffer(), later = new Buffer();
        LumiaPrimaryRawPair<Buffer,Object> slot = new LumiaPrimaryRawPair<>(owner,Buffer::close);
        slot.offerImage(owner,held,100L);
        slot.reject();
        slot.offerResult(owner,new Object(),100L);
        slot.offerImage(owner,later,100L);
        assertNull(slot.take(owner));
        assertEquals(1,held.closed);
        assertEquals(1,later.closed);
    }
}
