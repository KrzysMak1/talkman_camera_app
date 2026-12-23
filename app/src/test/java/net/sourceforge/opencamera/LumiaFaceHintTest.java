// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.*;

import org.junit.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class LumiaFaceHintTest {
    private static final int W = 5344, H = 3744;

    private static int[][] one(int l, int t, int r, int b) { return new int[][]{{l, t, r, b}}; }

    @Test public void zoomRatioIsUndoneAboutTheCentre() {
        assertArrayEquals(new int[]{1336, 936, 4008, 2808}, LumiaFaceHint.unzoom(one(0, 0, W, H), W, H, 2f)[0]);
        assertArrayEquals(new int[]{100, 200, 300, 400}, LumiaFaceHint.unzoom(one(100, 200, 300, 400), W, H, 1f)[0]);
        assertArrayEquals(new int[]{0, 0, W, H}, LumiaFaceHint.unzoom(one(-5, -5, W + 5, H + 5), W, H, 0f)[0]);
    }

    @Test public void boxIsAFractionOfTheFrame() {
        float[] b = new LumiaFaceHint().mainFace(one(1336, 936, 2672, 1872), W, H);
        assertArrayEquals(new float[]{0.25f, 0.25f, 0.25f, 0.25f}, b, 1e-6f);
        assertNull(new LumiaFaceHint().mainFace(new int[0][], W, H));
        assertNull(new LumiaFaceHint().mainFace(one(10, 10, 10, 50), W, H)); // empty
    }

    @Test public void centralFaceBeatsASlightlyBiggerOne() {
        // Windows weights: 2.5 x for the face nearest to the centre
        int[][] faces = {{0, 0, 700, 700}, {2422, 1622, 2922, 2122}};
        float[] b = new LumiaFaceHint().mainFace(faces, W, H);
        assertEquals(500f / W, b[2], 1e-6f);
    }

    @Test public void historyByAgeAndFrame() {
        LumiaFaceHint h = new LumiaFaceHint();
        long t = 1_000_000_000L;
        assertNull(h.near(t));
        h.record(t, one(0, 0, 1336, 936), W, H);
        h.record(t + 100_000_000L, one(0, 0, 2672, 1872), W, H);
        assertEquals(0.25f, h.near(t - 10)[2], 1e-6f);
        assertEquals(0.5f, h.near(t + 90_000_000L)[2], 1e-6f);
        assertNotNull(h.near(t + 100_000_000L + LumiaFaceHint.MAX_AGE_NS));
        assertNull(h.near(t + 100_000_001L + LumiaFaceHint.MAX_AGE_NS));
        h.record(t + 200_000_000L, new int[0][], W, H); // the face left
        assertNull(h.near(t + 200_000_000L));
    }

    @Test public void croppedPacket() {
        float[] full = {0.1f, 368f / H, 0.2f, 1504f / H};
        float[] c = LumiaFaceHint.crop(full, H, 368, 3008);
        assertArrayEquals(new float[]{0.1f, 0f, 0.2f, 0.5f}, c, 1e-6f);
        assertSame(full, LumiaFaceHint.crop(full, H, 0, H));
        assertNull(LumiaFaceHint.crop(new float[]{0f, 0f, 0.1f, 300f / H}, H, 368, 3008)); // above the window
        float[] bottom = LumiaFaceHint.crop(new float[]{0f, 0.9f, 0.1f, 0.1f}, H, 368, 3008);
        assertEquals(1f, bottom[1] + bottom[3], 1e-6f);
        assertNull(LumiaFaceHint.crop(null, H, 368, 3008));
    }

    @Test public void wireFormat() {
        ByteBuffer p = ByteBuffer.wrap(LumiaFaceHint.payload(1, 0x1122334455L, new float[]{.1f, .2f, .3f, .4f}))
                .order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(40, p.capacity());
        assertEquals(0x494f5246, p.getInt(0));
        assertEquals(1, p.getInt(4));
        assertEquals(1, p.getInt(8));
        assertEquals(1, p.getInt(12));
        assertEquals(0x1122334455L, p.getLong(16));
        assertEquals(.4f, p.getFloat(36), 0f);
        ByteBuffer q = ByteBuffer.wrap(LumiaFaceHint.request(1, 77)).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(20, q.capacity());
        assertEquals(0x43524154, q.getInt(0));
        assertEquals(11, q.getInt(4));
        assertEquals(1, q.getInt(8));
        assertEquals(0, q.getInt(12));
        assertEquals(77, q.getInt(16));
        byte[] reply = new byte[32];
        ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN).putInt(0x43524154).putInt(11).putInt(77).putInt(0);
        assertTrue(LumiaFaceHint.accepted(reply, 32, 77));
        assertFalse(LumiaFaceHint.accepted(reply, 32, 78));
        assertFalse(LumiaFaceHint.accepted(reply, -1, 77));
        reply[12] = 1; // an old service
        assertFalse(LumiaFaceHint.accepted(reply, 32, 77));
    }
}
