// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LumiaArcWordTest {
    @Test
    public void plainIsoWithoutExtras() {
        assertEquals(400, LumiaArcWord.pack(400, 0, -1));
    }

    @Test
    public void evOnlyKeepsR09Layout() {
        assertEquals(0xE5000000 | (6 << 16) | 400, LumiaArcWord.pack(400, 6, -1));
        assertEquals(0xE5000000 | (0xfa << 16) | 3200, LumiaArcWord.pack(3200, -6, -1));
    }

    @Test
    public void awbModeInBits12to15() {
        // Windows AwbMode (makernote 003_Run3AAndLSCA): 0 auto, 1 daylight, 2 cloudy, 3 incandescent, 4 fluorescent
        assertEquals(0xE5000000 | (2 + 1) << 12 | 100, LumiaArcWord.pack(100, 0, 2));
        assertEquals(0xE5000000 | (6 << 16) | (4 + 1) << 12 | 800, LumiaArcWord.pack(800, 6, 4));
        assertEquals(400, LumiaArcWord.pack(400, 0, 0)); // auto: nothing to send
        assertEquals(5000, LumiaArcWord.pack(5000, 0, 1)); // ISO beyond 12 bits: AWB mode not sent
    }

    @Test
    public void evOnlyRetainsValidSixteenBitIsoBelowAwbNibble() {
        assertEquals(0xE5061388, LumiaArcWord.pack(5000, 6, 1));
        assertEquals(0xE5FA1FFF, LumiaArcWord.pack(8191, -6, -1));
    }

    @Test
    public void unrepresentableExposureOrAwbKeepsPlainIso() {
        assertEquals(8192, LumiaArcWord.pack(8192, 6, -1));
        assertEquals(9000, LumiaArcWord.pack(9000, -6, 4));
        assertEquals(51200, LumiaArcWord.pack(51200, 127, 2));
        assertEquals(65535, LumiaArcWord.pack(65535, -127, -1));
        assertEquals(9000, LumiaArcWord.pack(9000, 0, 4));
    }

    @Test
    public void camera2AwbToWindows() {
        // CaptureRequest.CONTROL_AWB_MODE_*: AUTO 1, INCANDESCENT 2, FLUORESCENT 3, WARM_FLUORESCENT 4, DAYLIGHT 5,
        // CLOUDY_DAYLIGHT 6, TWILIGHT 7, SHADE 8, OFF 0
        assertEquals(0, LumiaArcWord.windowsAwbMode(1));
        assertEquals(3, LumiaArcWord.windowsAwbMode(2));
        assertEquals(4, LumiaArcWord.windowsAwbMode(3));
        assertEquals(1, LumiaArcWord.windowsAwbMode(5));
        assertEquals(2, LumiaArcWord.windowsAwbMode(6));
        assertEquals(-1, LumiaArcWord.windowsAwbMode(0));
        assertEquals(-1, LumiaArcWord.windowsAwbMode(8));
    }
}
