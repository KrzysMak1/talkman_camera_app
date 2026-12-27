package net.sourceforge.opencamera;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** Merge of synthetic RAW bursts with a known noise-free original. */
public class LumiaRawMergerTest {
    private static final int W = 1536, H = 1152, BLACK = 64, WHITE = 1023;
    private static final double A = 0.6, B = 9; // variance = A * signal + B, about ISO 800

    /** Band-limited detail plus a few hard edges; a different pattern per colour plane. */
    static double scene(double x, double y, int c, double light) {
        double v = 0.35 + 0.2 * Math.sin(x / 210) * Math.cos(y / 170)
                + 0.08 * Math.sin(x / 5.3 + y / 9.1) + 0.08 * Math.sin(y / 4.7 - x / 13.7)
                + 0.05 * Math.sin((x * x + y * y) / 90000);
        double edge = Math.sin(x / 61 + 2 * Math.sin(y / 83));
        v += 0.12 * Math.max(-1, Math.min(1, edge * 20));
        return Math.max(0.01, v) * light * new double[]{0.6, 1, 1, 0.75}[c];
    }

    static short[] frame(double sx, double sy, double angle, double light, int objectX, long seed, boolean noise) {
        Random r = new Random(seed);
        double ca = Math.cos(angle), sa = Math.sin(angle);
        short[] f = new short[W * H];
        for (int y = 0; y < H; y++) for (int x = 0; x < W; x++) {
            double u = x - W / 2.0, v = y - H / 2.0;
            int c = (y & 1) * 2 + (x & 1);
            double s = inObject(x, y, objectX) ? 0.9 * light * (((x - objectX) / 24 + y / 24) % 2 == 0 ? 1 : 0.15)
                    : scene(ca * u - sa * v + W / 2.0 + sx, sa * u + ca * v + H / 2.0 + sy, c, light);
            if (noise) s += r.nextGaussian() * Math.sqrt(A * s + B);
            f[y * W + x] = (short) Math.max(0, Math.min(WHITE, Math.round(s + BLACK)));
        }
        return f;
    }

    static boolean inObject(int x, int y, int ox) { return ox >= 0 && x >= ox && x < ox + 200 && y >= 400 && y < 600; }

    static LumiaRawMerger.Frame of(short[] f) {
        return (row, rows, dst) -> System.arraycopy(f, row * W, dst, 0, rows * W);
    }

    private static LumiaRawMerger.Stats merge(short[] out, short[] ref, short[]... extra) throws IOException {
        List<LumiaRawMerger.Frame> l = new ArrayList<>();
        for (short[] e : extra) l.add(of(e));
        return LumiaRawMerger.merge(of(ref), l, W, H, BLACK, WHITE, 4,
                (row, rows, src) -> System.arraycopy(src, 0, out, row * W, rows * W));
    }

    private static double rmse(short[] a, short[] b, int x0, int y0, int x1, int y1) {
        double s = 0;
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) { double d = a[y * W + x] - b[y * W + x]; s += d * d; }
        return Math.sqrt(s / ((x1 - x0) * (y1 - y0)));
    }

    @Test public void handheldBurstHalvesTheNoise() throws IOException {
        short[] truth = frame(0, 0, 0, 500, -1, 0, false), ref = frame(0, 0, 0, 500, -1, 1, true), out = new short[W * H];
        LumiaRawMerger.Stats s = merge(out, ref, frame(3.3, -7.7, 0.001, 500, -1, 2, true),
                frame(-21.4, 13.6, -0.002, 500, -1, 3, true), frame(38.2, 30.9, 0.003, 500, -1, 4, true));
        double before = rmse(ref, truth, 64, 64, W - 64, H - 64), after = rmse(out, truth, 64, 64, W - 64, H - 64);
        System.out.printf("handheld: before %.2f after %.2f a=%.3f b=%.2f w=%s%n", before, after, s.noiseA, s.noiseB, Arrays.toString(s.weight));
        assertEquals(A, s.noiseA, 0.12);
        assertTrue("before " + before + " after " + after, after < 0.6 * before);
    }

    @Test public void movingObjectLeavesNoGhost() throws IOException {
        short[] truth = frame(0, 0, 0, 500, 600, 0, false), ref = frame(0, 0, 0, 500, 600, 1, true), out = new short[W * H];
        short[] e1 = frame(4, 2, 0, 500, 690, 2, true), e2 = frame(8, 4, 0, 500, 780, 3, true), e3 = frame(12, 6, 0, 500, 870, 4, true);
        merge(out, ref, e1, e2, e3);
        // everything the object covered in any frame
        double before = rmse(ref, truth, 590, 390, 1080, 610), after = rmse(out, truth, 590, 390, 1080, 610);
        short[] mean = new short[W * H];
        for (int i = 0; i < mean.length; i++) mean[i] = (short) ((ref[i] + e1[i] + e2[i] + e3[i] + 2) / 4);
        double plain = rmse(mean, truth, 590, 390, 1080, 610);
        System.out.printf("motion: before %.2f after %.2f plain mean %.2f%n", before, after, plain);
        assertTrue("the scene must be one where a plain mean fails: " + plain, plain > 3 * before);
        assertTrue("before " + before + " after " + after, after < before);
        // worst 16x16 block: a local ghost must not hide in the average
        double worst = 0;
        for (int y = 384; y < 616; y += 16) for (int x = 576; x < 1088; x += 16) {
            double sum = 0;
            for (int j = 0; j < 16; j++) for (int i = 0; i < 16; i++) sum += out[(y + j) * W + x + i] - truth[(y + j) * W + x + i];
            worst = Math.max(worst, Math.abs(sum / 256));
        }
        System.out.printf("motion: worst block bias %.2f%n", worst);
        assertTrue("block bias " + worst, worst < 6);
    }

    @Test public void unrelatedFrameIsRefused() throws IOException {
        short[] ref = frame(0, 0, 0, 500, -1, 1, true), out = new short[W * H], other = new short[W * H];
        for (int i = 0; i < other.length; i++) other[i] = ref[other.length - 1 - i];
        LumiaRawMerger.Stats s = merge(out, ref, other);
        System.out.println("unrelated: weight " + s.weight[0] + " rmse " + rmse(ref, out, 0, 0, W, H));
        assertTrue("weight " + s.weight[0], s.weight[0] < 0.1);
    }

    @Test public void brightnessDriftIsCorrected() throws IOException {
        short[] truth = frame(0, 0, 0, 500, -1, 0, false), ref = frame(0, 0, 0, 500, -1, 1, true), out = new short[W * H];
        LumiaRawMerger.Stats s = merge(out, ref, frame(2, 1, 0, 465, -1, 2, true));
        assertEquals(500 / 465.0, s.gain[0], 0.01);
        assertTrue(s.weight[0] > 0.8);
        double mean = 0;
        for (int i = 0; i < out.length; i++) mean += out[i] - truth[i];
        assertEquals(0, mean / out.length, 0.5);
    }

    @Test public void flashOrDarkFrameChangesNothing() throws IOException {
        short[] ref = frame(0, 0, 0, 300, -1, 1, true), out = new short[W * H];
        List<LumiaRawMerger.Frame> l = new ArrayList<>();
        l.add(of(frame(0, 0, 0, 600, -1, 2, true)));
        l.add(of(frame(0, 0, 0, 300, -1, 3, true)));
        LumiaRawMerger.Stats s = LumiaRawMerger.merge(of(ref), l, W, H, BLACK, WHITE, 2,
                (row, rows, src) -> System.arraycopy(src, 0, out, row * W, rows * W));
        assertEquals(0, s.weight[0], 0);
        assertTrue(s.weight[1] > 0.8);
    }

    @Test public void darkSceneKeepsItsLevel() throws IOException {
        short[] truth = frame(0, 0, 0, 25, -1, 0, false), ref = frame(0, 0, 0, 25, -1, 1, true), out = new short[W * H];
        merge(out, ref, frame(3, 5, 0, 25, -1, 2, true), frame(7, 9, 0, 25, -1, 3, true), frame(11, 14, 0, 25, -1, 4, true));
        double before = rmse(ref, truth, 32, 32, W - 32, H - 32), after = rmse(out, truth, 32, 32, W - 32, H - 32), mean = 0;
        for (int i = 0; i < out.length; i++) mean += out[i] - truth[i];
        System.out.printf("dark: before %.2f after %.2f mean %.3f%n", before, after, mean / out.length);
        assertTrue(after < 0.62 * before);
        assertEquals(0, mean / out.length, 0.3);
    }

    @Test public void clippedSamplesStayClipped() throws IOException {
        short[] ref = frame(0, 0, 0, 2500, -1, 1, true), out = new short[W * H];
        merge(out, ref, frame(0, 0, 0, 2500, -1, 2, true));
        for (int i = 0; i < ref.length; i++) if (ref[i] == WHITE) assertEquals(WHITE, out[i]);
    }

    @Test public void resultDoesNotDependOnThreads() throws IOException {
        short[] ref = frame(0, 0, 0, 500, -1, 1, true), a = new short[W * H], b = new short[W * H];
        List<LumiaRawMerger.Frame> l = new ArrayList<>();
        l.add(of(frame(5.5, 3.2, 0.001, 500, -1, 2, true)));
        LumiaRawMerger.merge(of(ref), l, W, H, BLACK, WHITE, 1, (row, rows, s) -> System.arraycopy(s, 0, a, row * W, rows * W));
        LumiaRawMerger.merge(of(ref), l, W, H, BLACK, WHITE, 4, (row, rows, s) -> System.arraycopy(s, 0, b, row * W, rows * W));
        assertArrayEquals(a, b);
    }

    @Test(expected = IOException.class) public void readErrorIsReported() throws IOException {
        List<LumiaRawMerger.Frame> l = new ArrayList<>();
        l.add((row, rows, dst) -> { throw new IOException("closed"); });
        LumiaRawMerger.merge(of(new short[W * H]), l, W, H, BLACK, WHITE, 2, (row, rows, s) -> {});
    }

    @Test public void framePlan() {
        assertEquals(0, LumiaRawMerger.extraFrames(50, 10_000_000));
        assertEquals(1, LumiaRawMerger.extraFrames(100, 10_000_000));
        assertEquals(2, LumiaRawMerger.extraFrames(250, 33_000_000));
        assertEquals(3, LumiaRawMerger.extraFrames(800, 66_000_000));
        assertEquals(2, LumiaRawMerger.extraFrames(800, 200_000_000));
        assertEquals(0, LumiaRawMerger.extraFrames(800, 500_000_000));
        assertEquals(0, LumiaRawMerger.extraFrames(-1, -1));
        assertTrue(LumiaRawMerger.sameExposure(33_000_000, 400, 33_100_000, 396));
        assertFalse(LumiaRawMerger.sameExposure(33_000_000, 400, 66_000_000, 200));
        assertFalse(LumiaRawMerger.sameExposure(33_000_000, 400, 33_000_000, 800));
    }
}
