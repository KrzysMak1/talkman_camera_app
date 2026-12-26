/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera.cameracontroller;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class ManualFocusRequestPolicyTest {
    @Test
    public void defaultCompatibilityAndStrictAdvertisedMetadata() {
        for (boolean strict : new boolean[] {false, true}) {
            for (boolean advertised : new boolean[] {false, true}) {
                boolean expected = !strict || advertised;
                boolean permits = ManualFocusRequestPolicy.permitsDistanceRequest(strict, advertised);
                assertEquals(expected, permits);
                for (float distance : new float[] {0.0f, 0.1f, 1.0f, 3.5f, 10.0f}) {
                    assertEquals(distance > 0.0f && expected,
                            ManualFocusRequestPolicy.offersManualFocus(distance, permits));
                    assertEquals(distance <= 0.0f || expected,
                            ManualFocusRequestPolicy.offersInfinity(distance, permits));
                }
            }
        }
    }
}
