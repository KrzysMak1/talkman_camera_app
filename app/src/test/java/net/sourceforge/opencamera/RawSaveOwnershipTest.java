// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;

public class RawSaveOwnershipTest {
    private static final class Lease {
        int closes;
        void close() { closes++; }
    }

    @Test public void actualAdmittedNewSaveTransfersOwnership() {
        Lease raw = new Lease();
        assertTrue(RawSaveOwnership.admit(true, raw::close));
        assertEquals(0, raw.closes);
        raw.close(); // the admitted saver owns the eventual release
        assertEquals(1, raw.closes);
    }

    @Test public void rejectedNewSaveReleasesItsUntransferredWrapper() {
        Lease raw = new Lease();
        assertFalse(RawSaveOwnership.admit(false, raw::close));
        assertEquals(1, raw.closes);
    }

    @Test public void ordinaryBatchReleasesOnlyTheNeverSubmittedSuffix() {
        Lease accepted = new Lease(), attempted = new Lease(), unsubmittedA = new Lease(), unsubmittedB = new Lease();
        List<Lease> batch = Arrays.asList(accepted, attempted, unsubmittedA, unsubmittedB);
        assertTrue(RawSaveOwnership.admit(true, accepted::close));
        assertFalse(RawSaveOwnership.admit(false, attempted::close));
        RawSaveOwnership.releaseUnsubmitted(batch, 2, Lease::close);
        assertEquals(0, accepted.closes);
        assertEquals(1, attempted.closes);
        assertEquals(1, unsubmittedA.closes);
        assertEquals(1, unsubmittedB.closes);
        accepted.close();
        assertEquals(1, accepted.closes);
    }
}
