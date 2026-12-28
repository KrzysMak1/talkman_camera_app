// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import static org.junit.Assert.*;

public class LumiaRawLeaseRegistryTest {
    @Test public void twoOrdinaryDngSavesKeepOneReaderUntilBothClose() {
        Object reader = new Object(), otherReader = new Object();
        Object first = new Object(), second = new Object(), other = new Object();
        LumiaRawLeaseRegistry registry = new LumiaRawLeaseRegistry();
        registry.add(first, reader);
        registry.add(second, reader);
        registry.add(other, otherReader);
        assertTrue(registry.hasReader(reader));
        registry.remove(second);
        assertTrue(registry.hasReader(reader));
        registry.remove(first);
        assertFalse(registry.hasReader(reader));
        assertTrue(registry.hasReader(otherReader));
        registry.remove(other);
        assertFalse(registry.hasReader(otherReader));
    }

    @Test public void existingExplicitReaderBoundaryForgetsOnlyItsOwnLeases() {
        Object reader = new Object(), otherReader = new Object();
        LumiaRawLeaseRegistry registry = new LumiaRawLeaseRegistry();
        registry.add(new Object(), reader);
        registry.add(new Object(), reader);
        registry.add(new Object(), otherReader);
        registry.forgetReader(reader);
        assertFalse(registry.hasReader(reader));
        assertTrue(registry.hasReader(otherReader));
    }
}
