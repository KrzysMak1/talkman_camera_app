// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNull;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.Test;

public class LumiaBracketPlanTest {
    private static final long NOW_US = 5000000;
    private static final long MODE_REQUESTED_US = NOW_US - 100000;

    /** Snapshot with the selector result (mode/scene), CBracketing count/presence/ready words and procedure mode. */
    private static ByteBuffer snapshot(int mode, int scene, int count, int present, int ready10, int ready28, int procMode) {
        ByteBuffer b = ByteBuffer.allocate(0x2000).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0, LumiaBracketPlan.MAGIC);
        b.putInt(4, 2);
        b.putInt(8, 0);
        b.putInt(16, mode);
        b.putInt(20, scene);
        b.putLong(32, NOW_US - 1000);
        int c = LumiaBracketPlan.CBRACKETING;
        b.putInt(c + 0x10, ready10);
        b.putInt(c + 0x28, ready28);
        b.putInt(c + 0x2c, count);
        b.putInt(c + 0x30, present);
        b.putInt(LumiaBracketPlan.PROCEDURE + 8, procMode);
        return b;
    }

    private static String hdrReject(ByteBuffer b, int wantMode, boolean v2) {
        return LumiaBracketPlan.hdrReject(b, wantMode, v2, 0, NOW_US, MODE_REQUESTED_US);
    }

    @Test
    public void v2RequiresWorkerSnapshotVersionAndCameraProfile() {
        ByteBuffer b = snapshot(0, 3, 3, 1, 1, 2, 3);
        b.putInt(4, 3);
        assertEquals("version=3", hdrReject(b, 0, true));
        assertNull(hdrReject(b, 0, false));
        b.putInt(4, 2);
        b.putInt(8, 1);
        assertEquals("profile=1", hdrReject(b, 0, true));
        assertNull(hdrReject(b, 0, false));
        assertNull(LumiaBracketPlan.hdrReject(b, 0, true, 1, NOW_US, MODE_REQUESTED_US));
    }

    @Test
    public void v2RequiresFreshSnapshotSinceModeRequest() {
        ByteBuffer b = snapshot(0, 3, 3, 1, 1, 2, 3);
        b.putLong(32, NOW_US - 2000001);
        assertEquals("stale", LumiaBracketPlan.hdrReject(b, 0, true, 0, NOW_US, 0));
        b.putLong(32, NOW_US + 1);
        assertEquals("stale", hdrReject(b, 0, true));
        b.putLong(32, MODE_REQUESTED_US - 1);
        assertEquals("stale", hdrReject(b, 0, true));
        assertNull(hdrReject(b, 0, false));
    }

    @Test
    public void autoHdrPlanAcceptedByBothRules() {
        ByteBuffer b = snapshot(0, 3, 3, 1, 1, 2, 3);
        assertNull(hdrReject(b, 0, false));
        assertNull(hdrReject(b, 0, true));
    }

    @Test
    public void legacyReadsProcedureModeAsCount() {
        // LowLightFusion (scene 9): procedure mode 9, 2 frames. The legacy rule only sees "9 != 3".
        ByteBuffer b = snapshot(0, 9, 2, 1, 1, 2, 9);
        assertEquals("frames=9", hdrReject(b, 0, false));
        assertEquals("effective=9", hdrReject(b, 0, true));
    }

    @Test
    public void v2UsesCBracketingCountNotProcedureMode() {
        // HDR decision but the series holds 2 entries: the legacy rule (procedure mode 3) would accept it.
        ByteBuffer b = snapshot(0, 3, 2, 1, 1, 2, 3);
        assertNull(hdrReject(b, 0, false));
        assertEquals("count=2", hdrReject(b, 0, true));
    }

    @Test
    public void v2RequiresReadyTable() {
        assertEquals("table=0", hdrReject(snapshot(0, 3, 3, 0, 1, 2, 3), 0, true));
        assertEquals("ready=0/2", hdrReject(snapshot(0, 3, 3, 1, 0, 2, 3), 0, true));
        assertEquals("ready=1/0", hdrReject(snapshot(0, 3, 3, 1, 1, 0, 3), 0, true));
    }

    @Test
    public void v2ModeOnUsesSceneLikeAuto() {
        // TMultiframeMode 10 (On): the getter returns the scene, as for Auto (0x10040df8 / 0x0049a4ec).
        assertNull(hdrReject(snapshot(10, 3, 3, 1, 1, 2, 3), 10, true));
        assertEquals("effective=7", hdrReject(snapshot(10, 7, 1, 1, 1, 2, 7), 10, true));
    }

    @Test
    public void forcedHdrIgnoresScene() {
        // Requested HDR (3): effective mode is the requested one, scene stays whatever the selector saw.
        assertNull(hdrReject(snapshot(3, 1, 3, 1, 1, 2, 3), 3, true));
    }

    @Test
    public void wrongMagicOrModeRejected() {
        ByteBuffer b = snapshot(0, 3, 3, 1, 1, 2, 3);
        assertEquals("mode=0", hdrReject(b, 3, true));
        b.putInt(0, 0);
        assertEquals("magic", hdrReject(b, 0, true));
        assertEquals("magic", hdrReject(b, 0, false));
    }

    @Test
    public void richModeOnOnlyWithServiceBit() {
        assertEquals(10, LumiaBracketPlan.richMode("on", true));
        assertEquals(0, LumiaBracketPlan.richMode("on", false));
        assertEquals(0, LumiaBracketPlan.richMode("auto", true));
        assertEquals(0, LumiaBracketPlan.richMode("off", true));
    }

    @Test
    public void richSingleUnlessHdrScene() {
        for (int requested : new int[]{0, 10}) {
            assertFalse(LumiaBracketPlan.richSingle(requested, requested, 3));
            assertTrue(LumiaBracketPlan.richSingle(requested, requested, 1));
            assertTrue(LumiaBracketPlan.richSingle(requested, requested, 7)); // LowLight: no pipeline
        }
        // forced HDR, or a snapshot of another mode: left to hdrReject
        assertFalse(LumiaBracketPlan.richSingle(3, 3, 1));
        assertFalse(LumiaBracketPlan.richSingle(10, 0, 1));
    }

    @Test
    public void effectiveModeRule() {
        assertEquals(3, LumiaBracketPlan.effectiveMode(0, 3));
        assertEquals(9, LumiaBracketPlan.effectiveMode(10, 9));
        assertEquals(3, LumiaBracketPlan.effectiveMode(3, 1));
        assertEquals(1, LumiaBracketPlan.effectiveMode(1, 3));
    }
}
