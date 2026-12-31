package net.sourceforge.opencamera;

import static org.junit.Assert.*;
import org.junit.Test;
import java.util.Random;

public class LumiaArcPlaneScaleTest {
    private static double ref(byte[] s, int base, int stride, int w, int h, int step, int k, int x, int y, int tw, int th) {
        double fx = Math.max(0, Math.min(w - 1, (x + .5) * w / tw - .5)), fy = Math.max(0, Math.min(h - 1, (y + .5) * h / th - .5));
        int x0 = (int) fx, y0 = (int) fy, x1 = Math.min(x0 + 1, w - 1), y1 = Math.min(y0 + 1, h - 1);
        double a = fx - x0, b = fy - y0;
        return (1 - b) * ((1 - a) * (s[base + y0 * stride + x0 * step + k] & 255) + a * (s[base + y0 * stride + x1 * step + k] & 255))
                + b * ((1 - a) * (s[base + y1 * stride + x0 * step + k] & 255) + a * (s[base + y1 * stride + x1 * step + k] & 255));
    }

    @Test public void matchesBilinearReference() {
        int[][] cases = {{96, 64, 10, 6, 40, 30, 80, 60}, {96, 64, 0, 0, 96, 64, 64, 44},
                {96, 64, 2, 2, 94, 62, 120, 90}, {96, 64, 0, 0, 96, 64, 48, 32}, {96, 64, 90, 58, 6, 6, 24, 24}};
        for (int[] c : cases) {
            byte[] s = new byte[c[0] * c[1] * 3 / 2];
            new Random(7).nextBytes(s);
            byte[] d = LumiaArcPlaneScale.nv21(s, c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7]);
            assertEquals(c[6] * c[7] * 3 / 2, d.length);
            for (int y = 0; y < c[7]; y++) for (int x = 0; x < c[6]; x++)
                assertEquals(ref(s, c[3] * c[0] + c[2], c[0], c[4], c[5], 1, 0, x, y, c[6], c[7]), d[y * c[6] + x] & 255, 2.6);
            for (int y = 0; y < c[7] / 2; y++) for (int x = 0; x < c[6] / 2; x++) for (int k = 0; k < 2; k++)
                assertEquals(ref(s, c[0] * c[1] + c[3] / 2 * c[0] + c[2], c[0], c[4] / 2, c[5] / 2, 2, k, x, y, c[6] / 2, c[7] / 2),
                        d[c[6] * c[7] + y * c[6] + 2 * x + k] & 255, 2.6);
        }
    }

    @Test public void refusesOddOutsideAndLargeSteps() {
        assertFalse(LumiaArcPlaneScale.eligible(96, 64, 1, 0, 40, 30, 80, 60));
        assertFalse(LumiaArcPlaneScale.eligible(96, 64, 60, 0, 40, 30, 80, 60));
        assertFalse(LumiaArcPlaneScale.eligible(96, 64, 0, 0, 96, 64, 96, 64));
        assertFalse(LumiaArcPlaneScale.eligible(96, 64, 0, 0, 96, 64, 46, 32));
        assertFalse(LumiaArcPlaneScale.eligible(96, 64, 0, 0, 10, 10, 42, 40));
        assertTrue(LumiaArcPlaneScale.eligible(5344, 3744, 1424, 936, 2496, 1872, 4992, 3744));
    }
}
