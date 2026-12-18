/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** E8: request of the hardware JPEG path (talkman_hwjpeg_protocol.h, struct talkman_hwjpeg_params v2). */
public class LumiaHwJpegTest {
    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    /** The same fields built by the C host test (E8-hw-jpeg/tests/test-core.c prints these golden values). */
    @Test
    public void paramsMatchTheCStruct() {
        byte[] p = LumiaWindowsArc.hwJpegParams(5344, 3744, 0, 176, 0, 4992, 3744, 4992, 3744, 95);
        assertEquals(56, p.length);
        assertEquals("48574a50" + "02000000" + "e0140000" + "a00e0000" + "00000000" + "b0000000" + "00000000"
                + "80130000" + "a00e0000" + "5f000000" + "00000000" + "80130000" + "a00e0000" + "00000000", hex(p));
        // zoom 2x: centre window 2496x1872 of the 4992x3744 still window, scaled to the JPEG size
        byte[] z = LumiaWindowsArc.hwJpegParams(5344, 3744, 30011904, 1424, 936, 2496, 1872, 4992, 3744, 95);
        assertEquals("48574a50" + "02000000" + "e0140000" + "a00e0000" + "00f2c901" + "90050000" + "a8030000"
                + "c0090000" + "50070000" + "5f000000" + "00000000" + "80130000" + "a00e0000" + "00000000", hex(z));
    }

    @Test
    public void unscaledWindowsGoToTheEngine() {
        // 4:3 still, 16:9 still, the 16:9 window ARC input, front camera, the HDR Artistic half (offset)
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 176, 0, 4992, 3744, 4992, 3744, 0));
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 0, 368, 5344, 3008, 5344, 3008, 0));
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3008, 0, 0, 5344, 3008, 5344, 3008, 0));
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(2592, 1944, 0, 0, 2592, 1944, 2592, 1944, 0));
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 176, 0, 4992, 3744, 4992, 3744, 30011904));
    }

    @Test
    public void zoomAndSmallerTargetsAreScaledByTheEngineInsideTheRange() {
        // zoom 2x / 4x: centre crop, scaled UP to the JPEG size
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 1424, 936, 2496, 1872, 4992, 3744, 0));
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 2048, 1404, 1248, 936, 4992, 3744, 0));
        // 8 MP and smaller JPEG sizes: scaled DOWN (1.5x .. 4x)
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 176, 0, 4992, 3744, 3264, 2448, 0));
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3008, 0, 0, 5344, 3008, 3840, 2160, 0));
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 176, 0, 4992, 3744, 1280, 960, 0));
        // zoom + smaller size together (crop 2496x1872 -> 3264x2448 is still an upscale of 1.3x)
        assertTrue(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 1424, 936, 2496, 1872, 3264, 2448, 0));
    }

    @Test
    public void outsideTheRangeStaysSoftware() {
        // ratio beyond 4x (zoom 8x, tiny JPEG)
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 2048, 1404, 624, 468, 4992, 3744, 0));
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 176, 0, 4992, 3744, 640, 480, 0));
        // one axis up, the other down
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 176, 0, 4992, 3744, 5200, 2000, 0));
        // odd coordinates / sizes, window outside the frame, absurd offsets/sizes
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 175, 0, 4992, 3744, 4992, 3744, 0));
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 176, 0, 4992, 3744, 3263, 2448, 0));
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 400, 0, 4992, 3744, 4992, 3744, 0));
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 0, 0, 4992, 3744, 4992, 3744, -1));
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 0, 0, 4992, 3744, 4992, 3744, 1L << 32));
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(16384, 3744, 0, 0, 16384, 3744, 16384, 3744, 0));
        assertFalse(LumiaWindowsArc.hwJpegGeometryOk(5344, 3744, 0, 0, 4992, 3744, 8192, 6144, 0));
    }
}
