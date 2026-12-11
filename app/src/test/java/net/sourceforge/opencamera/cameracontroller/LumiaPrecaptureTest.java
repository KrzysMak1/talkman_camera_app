// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LumiaPrecaptureTest {
    @Test
    public void nativeStillRequiresThreeFreshResultsAfterStart() {
        LumiaPrecapture ae = new LumiaPrecapture();
        ae.update(19, false, false, true, true, 900);
        ae.update(20, true, false, true, true, 1000);
        ae.update(21, false, false, true, true, 1070);
        ae.update(21, false, false, true, true, 1100);
        assertFalse(ae.canRequestNativeStill(1100));
        ae.update(22, false, false, true, true, 1140);
        assertTrue(ae.canRequestNativeStill(1200));
        assertFalse(ae.canRequestNativeStill(1700));
        ae.update(23, false, false, true, false, 1210);
        assertFalse(ae.canRequestNativeStill(1210));
    }

    @Test
    public void observedPrecaptureRequiresItsNormalCompletion() {
        LumiaPrecapture ae = new LumiaPrecapture();
        ae.update(20, true, true, false, false, 1000);
        assertFalse(ae.update(21, false, false, true, true, 1070));
        assertFalse(ae.update(22, false, false, true, true, 1140));
        assertFalse(ae.canRequestNativeStill(1140));
        assertTrue(ae.update(23, false, false, true, true, 1210));
    }
}
