// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Resizes an NV21 window without a JPEG round trip. Bilinear, pixel centres aligned. */
final class LumiaArcPlaneScale {
    private static final int THREADS = 4;

    /** Only real resizes between half and four times the size; bilinear would alias below that. */
    static boolean eligible(int width, int height, int left, int top, int w, int h, int tw, int th) {
        return width > 0 && height > 0 && w >= 4 && h >= 4 && tw >= 4 && th >= 4
                && ((width | height | left | top | w | h | tw | th) & 1) == 0
                && left >= 0 && top >= 0 && (long) left + w <= width && (long) top + h <= height
                && tw <= 8192 && th <= 8192 && (w != tw || h != th)
                && 2L * tw >= w && 2L * th >= h && tw <= 4L * w && th <= 4L * h;
    }

    static byte[] nv21(byte[] src, int width, int height, int left, int top, int w, int h, int tw, int th) {
        if (!eligible(width, height, left, top, w, h, tw, th)
                || src.length < (long) width * height * 3 / 2) throw new IllegalArgumentException("geometry");
        byte[] out = new byte[tw * th * 3 / 2];
        plane(src, top * width + left, width, w, h, out, 0, tw, th, 1);
        plane(src, width * height + top / 2 * width + left, width, w / 2, h / 2,
                out, tw * th, tw / 2, th / 2, 2);
        return out;
    }

    private static void plane(byte[] src, int base, int stride, int w, int h,
                              byte[] dst, int at, int tw, int th, int step) {
        int[] xs = new int[tw], fx = new int[tw];
        axis(w, tw, xs, fx);
        int[] ys = new int[th], fy = new int[th];
        axis(h, th, ys, fy);
        Thread[] workers = new Thread[THREADS - 1];
        for (int i = 0; i < THREADS; i++) {
            final int from = (int) ((long) th * i / THREADS), to = (int) ((long) th * (i + 1) / THREADS);
            Runnable part = () -> rows(src, base, stride, w, h, dst, at, tw, step, xs, fx, ys, fy, from, to);
            Thread t = null;
            if (i < THREADS - 1) {
                try {
                    t = new Thread(part, "LumiaArcScale");
                    t.start();
                } catch (SecurityException | OutOfMemoryError unavailable) {
                    t = null;
                }
            }
            if (t == null) part.run();
            else workers[i] = t;
        }
        boolean interrupted = false;
        for (Thread t : workers) {
            while (t != null) {
                try {
                    t.join();
                    break;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    /** Left sample and weight (0..256) of the right one, for each output position. */
    private static void axis(int n, int tn, int[] at, int[] frac) {
        for (int i = 0; i < tn; i++) {
            // ((i + 0.5) * n / tn - 0.5) in 1/256 steps, rounded and clamped to the window
            long p = Math.floorDiv((2L * i + 1) * n * 256 - 256L * tn + tn, 2L * tn);
            p = Math.max(0, Math.min(p, (n - 1) * 256L));
            at[i] = (int) (p >> 8);
            frac[i] = (int) (p & 255);
        }
    }

    private static void rows(byte[] src, int base, int stride, int w, int h, byte[] dst, int at, int tw, int step,
                             int[] xs, int[] fx, int[] ys, int[] fy, int from, int to) {
        for (int y = from; y < to; y++) {
            int r0 = base + ys[y] * stride, r1 = base + Math.min(ys[y] + 1, h - 1) * stride, b = fy[y];
            int o = at + y * tw * step;
            for (int x = 0; x < tw; x++) {
                int c0 = xs[x] * step, c1 = Math.min(xs[x] + 1, w - 1) * step, a = fx[x];
                for (int k = 0; k < step; k++) {
                    int up = (src[r0 + c0 + k] & 255) * (256 - a) + (src[r0 + c1 + k] & 255) * a;
                    int down = (src[r1 + c0 + k] & 255) * (256 - a) + (src[r1 + c1 + k] & 255) * a;
                    dst[o++] = (byte) ((up * (256 - b) + down * b + 32768) >> 16);
                }
            }
        }
    }

    private LumiaArcPlaneScale() {}
}
