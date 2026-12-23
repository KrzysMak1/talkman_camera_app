// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

import static net.sourceforge.opencamera.cameracontroller.LumiaAssureFocus.Step.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class LumiaAssureFocusTest {
    @Test public void windowsLimits() {
        assertEquals(1000, LumiaAssureFocus.CAF_WAIT_MS);
        assertEquals(5000, LumiaAssureFocus.TOTAL_MS);
    }

    @Test public void order() {
        assertEquals(SHOOT, LumiaAssureFocus.start(0)); // focused
        assertEquals(WAIT_CAF, LumiaAssureFocus.start(1)); // searching
        assertEquals(SWEEP, LumiaAssureFocus.start(2)); // failed
        assertEquals(SHOOT, LumiaAssureFocus.afterCafWait(true));
        assertEquals(SWEEP, LumiaAssureFocus.afterCafWait(false));
    }

    @Test public void hyperfocalOnlyAfterAFailedSweepInTime() {
        assertEquals(HYPERFOCAL, LumiaAssureFocus.afterSweep(false, 1800, 1.5f));
        assertEquals(HYPERFOCAL, LumiaAssureFocus.afterSweep(false, 4999, 1.5f));
        assertEquals(SHOOT, LumiaAssureFocus.afterSweep(true, 1800, 1.5f));
        assertEquals(SHOOT, LumiaAssureFocus.afterSweep(false, 5000, 1.5f)); // the sweep timed out
        assertEquals(SHOOT, LumiaAssureFocus.afterSweep(false, 1800, null));
    }

    @Test public void hyperfocalMetadata() {
        assertEquals(1.5f, LumiaAssureFocus.usableHyperfocal(1.5f, 10f, true), 0f);
        assertNull(LumiaAssureFocus.usableHyperfocal(null, 10f, true));
        assertNull(LumiaAssureFocus.usableHyperfocal(1.5f, null, true));
        assertNull(LumiaAssureFocus.usableHyperfocal(0f, 10f, true));
        assertNull(LumiaAssureFocus.usableHyperfocal(Float.NaN, 10f, true));
        assertNull(LumiaAssureFocus.usableHyperfocal(1.5f, 0f, true)); // fixed focus
        assertNull(LumiaAssureFocus.usableHyperfocal(12f, 10f, true));
        assertNull(LumiaAssureFocus.usableHyperfocal(1.5f, 10f, false));
    }

    @Test public void settleStaysInsideTheTotalLimit() {
        assertEquals(2500, LumiaAssureFocus.settleDeadline(1000, 2000));
        assertEquals(6000, LumiaAssureFocus.settleDeadline(1000, 5800));
    }

    @Test public void lensAtRest() {
        assertTrue(LumiaAssureFocus.atRest(true, false, 1.52f, 1.5f));
        assertTrue(LumiaAssureFocus.atRest(true, null, null, 1.5f));
        assertFalse(LumiaAssureFocus.atRest(false, false, 1.5f, 1.5f)); // result of an older request
        assertFalse(LumiaAssureFocus.atRest(true, true, 1.5f, 1.5f));
        assertFalse(LumiaAssureFocus.atRest(true, false, 4.0f, 1.5f));
    }
}
