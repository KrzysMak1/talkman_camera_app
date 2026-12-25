package net.sourceforge.opencamera;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Temporal merge of several equally exposed Bayer RAW frames into the first one.
 * NIE 1:1 z Windows: Windows takes one frame for an ordinary photo.
 *
 * The output has the format, black level and brightness of the reference, only with less noise:
 * 1. every frame is aligned to the reference tile by tile, coarse to fine, to a fraction of a pixel;
 * 2. the noise model (variance = a * signal + b) is measured from the aligned frames themselves;
 * 3. each frame is added with a per-pixel weight that drops to zero where the difference from the
 *    reference is larger than that noise explains (motion, misalignment, flicker).
 * Where every frame is rejected the reference is returned unchanged.
 *
 * The order of the steps (tile alignment, noise model fitted from frame differences, noise-relative
 * weights) follows Arco (org.cityman.camera, PrzemekWolw/talkman-camera, GPL-3.0) and
 * HDR+ (Hasinoff et al. 2016); this is a separate CPU implementation without Android classes.
 */
final class LumiaRawMerger {
    /** Rows of 16-bit samples of one frame; called from several threads. */
    interface Frame { void read(int row, int rows, short[] dst) throws IOException; }
    interface Sink { void write(int row, int rows, short[] src) throws IOException; }

    static final class Stats {
        double noiseA, noiseB;
        /** Mean weight of each added frame, 0..1; 0 = the whole frame was refused. */
        double[] weight;
        /** Measured brightness correction of each added frame. */
        double[] gain;
        /** Mean displacement of each added frame in RAW pixels. */
        double[] shift;
    }

    static final int MAX_EXTRA = 3;
    private static final long BURST_NS = 400_000_000L, FRAME_NS = 42_000_000L;

    /** How many frames to take after the still: none in good light, and never a long series. */
    static int extraFrames(int iso, long exposureNs) {
        if (iso <= 0 || exposureNs <= 0) return 0;
        int n = iso < 100 ? 0 : iso < 200 ? 1 : iso < 400 ? 2 : MAX_EXTRA;
        return (int) Math.min(n, BURST_NS / Math.max(exposureNs, FRAME_NS));
    }

    /** Whether a frame may be merged at all: the same light within 12%. */
    static boolean sameExposure(long refNs, int refIso, long ns, int iso) {
        if (refNs <= 0 || refIso <= 0 || ns <= 0 || iso <= 0) return false;
        double r = (double) refNs * refIso / ((double) ns * iso), t = (double) refNs / ns;
        return r > 0.88 && r < 1.12 && t > 0.88 && t < 1.12;
    }

    private static final int LEVELS = 5;       // quad (2x2) grey image and four halvings
    private static final int TILE = 16;        // coarse levels
    private static final int FINE_TILE = 32;   // finest level: more samples against noise
    private static final int BLOCK = 8;        // quads that share one displacement
    private static final int BAND = 64;        // quad rows per work item
    private static final int R = 2;            // radius of the 5x5 quad window of the weights
    private static final float MODEL_ERROR = 0.01f; // gain/shading/flicker mismatch, part of the signal
    private static final int STEPS = 16;       // sub-pixel positions
    private static final int[][] CUBIC = cubic();

    private final int w, h, qw, qh, black, white;
    private final ExecutorService pool;

    private LumiaRawMerger(int w, int h, int black, int white, ExecutorService pool) {
        this.w = w; this.h = h; this.black = black; this.white = white; this.pool = pool;
        qw = w / 2; qh = h / 2;
    }

    static Stats merge(Frame ref, List<Frame> extra, int w, int h, int black, int white, int threads, Sink out)
            throws IOException {
        if ((w | h) % 2 != 0 || w < 1024 || h < 1024 || extra.isEmpty())
            throw new IOException("geometry " + w + "x" + h + " frames=" + extra.size());
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            return new LumiaRawMerger(w, h, black, white, pool).run(ref, extra, out);
        } finally {
            pool.shutdownNow();
        }
    }

    private Stats run(Frame ref, List<Frame> extra, Sink out) throws IOException {
        int n = extra.size();
        Stats s = new Stats();
        s.weight = new double[n]; s.gain = new double[n]; s.shift = new double[n];
        Field[] fields = new Field[n];
        List<float[]> noise = new ArrayList<>();
        short[][] refPyr = pyramid(ref);
        for (int i = 0; i < n; i++) {
            short[][] alt = pyramid(extra.get(i));
            Field f = align(refPyr, alt);
            f.gain = gainOf(refPyr[1], alt[1], f);
            s.gain[i] = f.gain;
            s.shift[i] = f.meanShift();
            // more than this is another scene brightness, not another sample of the same one
            f.usable = f.gain > 0.85f && f.gain < 1.18f;
            if (f.usable) sampleNoise(ref, extra.get(i), f, noise);
            fields[i] = f;
        }
        float[] model = fitNoise(noise);
        if (model == null) throw new IOException("no noise model");
        s.noiseA = model[0]; s.noiseB = model[1];
        List<Callable<double[]>> jobs = new ArrayList<>();
        for (int y = 0; y < qh; y += BAND) {
            final int top = y;
            jobs.add(() -> band(ref, extra, fields, model, top, Math.min(BAND, qh - top), out));
        }
        for (double[] sum : all(jobs)) for (int i = 0; i < n; i++) s.weight[i] += sum[i] / ((double) qw * qh);
        return s;
    }

    private <T> List<T> all(List<Callable<T>> jobs) throws IOException {
        try {
            List<T> r = new ArrayList<>();
            for (Future<T> f : pool.invokeAll(jobs)) r.add(f.get());
            return r;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        } catch (ExecutionException e) {
            throw new IOException(String.valueOf(e.getCause()), e.getCause());
        }
    }

    // ---- alignment -------------------------------------------------------------------------------

    private int lw(int level) { return qw >> level; }
    private int lh(int level) { return qh >> level; }

    /** Level 0: sum of each 2x2 Bayer quad; next levels: mean of 2x2. */
    private short[][] pyramid(Frame f) throws IOException {
        short[][] p = new short[LEVELS][];
        p[0] = new short[qw * qh];
        List<Callable<Void>> jobs = new ArrayList<>();
        for (int y = 0; y < qh; y += BAND) {
            final int top = y, rows = Math.min(BAND, qh - y);
            jobs.add(() -> {
                short[] raw = new short[rows * 2 * w];
                f.read(top * 2, rows * 2, raw);
                for (int r = 0; r < rows; r++) {
                    int a = r * 2 * w, b = a + w, o = (top + r) * qw;
                    for (int x = 0; x < qw; x++, a += 2, b += 2)
                        p[0][o + x] = (short) Math.min(32767, (raw[a] & 0xffff) + (raw[a + 1] & 0xffff)
                                + (raw[b] & 0xffff) + (raw[b + 1] & 0xffff));
                }
                return null;
            });
        }
        all(jobs);
        for (int l = 1; l < LEVELS; l++) {
            int sw = lw(l - 1), dw = lw(l), dh = lh(l);
            short[] s = p[l - 1], d = p[l] = new short[dw * dh];
            for (int y = 0; y < dh; y++) {
                int a = 2 * y * sw, b = a + sw, o = y * dw;
                for (int x = 0; x < dw; x++, a += 2, b += 2) d[o + x] = (short) ((s[a] + s[a + 1] + s[b] + s[b + 1] + 2) >> 2);
            }
        }
        return p;
    }

    /** Displacement of every tile: reference (x, y) is at (x + dx, y + dy) in the other frame. */
    private static final class Field {
        final int tile, tw, th;
        final float[] dx, dy;
        float gain = 1f;
        boolean usable;

        Field(int tile, int w, int h) {
            this.tile = tile;
            tw = Math.max(1, w / tile); th = Math.max(1, h / tile);
            dx = new float[tw * th]; dy = new float[tw * th];
        }

        int at(int x, int y) { return Math.min(y / tile, th - 1) * tw + Math.min(x / tile, tw - 1); }

        double meanShift() {
            double s = 0;
            for (int i = 0; i < dx.length; i++) s += Math.hypot(dx[i], dy[i]);
            return 2 * s / dx.length;
        }
    }

    private Field align(short[][] ref, short[][] alt) throws IOException {
        Field coarse = null;
        for (int l = LEVELS - 1; l >= 0; l--) {
            final int level = l, tile = l == 0 ? FINE_TILE : TILE;
            final Field prev = coarse, f = new Field(tile, lw(l), lh(l));
            List<Callable<Void>> jobs = new ArrayList<>();
            for (int ty = 0; ty < f.th; ty++) {
                final int row = ty;
                jobs.add(() -> {
                    for (int tx = 0; tx < f.tw; tx++) alignTile(ref[level], alt[level], lw(level), lh(level), f, prev, tx, row, level);
                    return null;
                });
            }
            all(jobs);
            coarse = f;
        }
        return coarse;
    }

    private static void alignTile(short[] ref, short[] alt, int lw, int lh, Field f, Field prev, int tx, int ty, int level) {
        int x0 = tx * f.tile, y0 = ty * f.tile, bx = 0, by = 0, search = prev == null ? 4 : 1;
        long best = Long.MAX_VALUE;
        if (prev != null) {
            // the coarser tile below this one and its four neighbours, against motion borders
            int cx = Math.min((x0 + f.tile / 2) / 2 / prev.tile, prev.tw - 1);
            int cy = Math.min((y0 + f.tile / 2) / 2 / prev.tile, prev.th - 1);
            for (int k = 0; k < 5; k++) {
                int nx = cx + (k == 1 ? -1 : k == 2 ? 1 : 0), ny = cy + (k == 3 ? -1 : k == 4 ? 1 : 0);
                if (nx < 0 || ny < 0 || nx >= prev.tw || ny >= prev.th) continue;
                int i = ny * prev.tw + nx, dx = Math.round(prev.dx[i] * 2), dy = Math.round(prev.dy[i] * 2);
                if (k > 0 && dx == bx && dy == by) continue;
                long d = ssd(ref, alt, lw, lh, x0, y0, f.tile, dx, dy, best);
                if (d < best) { best = d; bx = dx; by = dy; }
            }
        }
        // descent: re-centre while the minimum is on the border of the searched window
        for (int pass = 0; pass < 3; pass++) {
            int cx = bx, cy = by;
            for (int dy = -search; dy <= search; dy++) for (int dx = -search; dx <= search; dx++) {
                if (dx == 0 && dy == 0 && best != Long.MAX_VALUE) continue;
                long d = ssd(ref, alt, lw, lh, x0, y0, f.tile, cx + dx, cy + dy, best);
                if (d < best) { best = d; bx = cx + dx; by = cy + dy; }
            }
            if (bx == cx && by == cy || prev == null) break;
        }
        float sx = 0, sy = 0;
        if (level == 0 && best != Long.MAX_VALUE) {
            sx = vertex(ssd(ref, alt, lw, lh, x0, y0, f.tile, bx - 1, by, Long.MAX_VALUE), best,
                    ssd(ref, alt, lw, lh, x0, y0, f.tile, bx + 1, by, Long.MAX_VALUE));
            sy = vertex(ssd(ref, alt, lw, lh, x0, y0, f.tile, bx, by - 1, Long.MAX_VALUE), best,
                    ssd(ref, alt, lw, lh, x0, y0, f.tile, bx, by + 1, Long.MAX_VALUE));
        }
        int i = ty * f.tw + tx;
        f.dx[i] = bx + sx; f.dy[i] = by + sy;
    }

    /** Minimum of the parabola through three equally spaced costs. */
    static float vertex(long l, long c, long r) {
        if (l == Long.MAX_VALUE || r == Long.MAX_VALUE) return 0;
        double k = (double) l - 2.0 * c + r;
        return k <= 0 ? 0 : (float) Math.max(-0.5, Math.min(0.5, 0.5 * ((double) l - r) / k));
    }

    /** Sum of squared differences of a tile; MAX_VALUE outside the frame. Stops above limit. */
    private static long ssd(short[] ref, short[] alt, int w, int h, int x0, int y0, int tile, int dx, int dy, long limit) {
        if (x0 + dx < 0 || y0 + dy < 0 || x0 + dx + tile > w || y0 + dy + tile > h) return Long.MAX_VALUE;
        long sum = 0;
        for (int y = 0; y < tile; y++) {
            int a = (y0 + y) * w + x0, b = (y0 + dy + y) * w + x0 + dx;
            long row = 0;
            for (int x = 0; x < tile; x++) { int d = ref[a + x] - alt[b + x]; row += (long) d * d; }
            sum += row;
            if (sum >= limit) return limit;
        }
        return sum;
    }

    /** Median brightness ratio of aligned tiles, from the half-size grey level. */
    private float gainOf(short[] ref, short[] alt, Field f) {
        int lw = lw(1), lh = lh(1), size = f.tile / 2, n = 0;
        float[] r = new float[f.dx.length];
        for (int ty = 0; ty < f.th; ty++) for (int tx = 0; tx < f.tw; tx++) {
            int i = ty * f.tw + tx, x0 = tx * size, y0 = ty * size;
            int dx = Math.round(f.dx[i] / 2), dy = Math.round(f.dy[i] / 2);
            if (x0 + dx < 0 || y0 + dy < 0 || x0 + dx + size > lw || y0 + dy + size > lh) continue;
            long a = 0, b = 0; int peak = 0;
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                int v = ref[(y0 + y) * lw + x0 + x];
                peak = Math.max(peak, v);
                a += v - 4 * black; b += alt[(y0 + dy + y) * lw + x0 + dx + x] - 4 * black;
            }
            // dark tiles say little about a ratio, clipped ones nothing
            if (a > 40L * size * size && b > 0 && peak < 4 * white * 9 / 10) r[n++] = (float) a / b;
        }
        if (n < 16) return 1f;
        Arrays.sort(r, 0, n);
        return r[n / 2];
    }

    // ---- noise model -----------------------------------------------------------------------------

    /** (mean signal, variance of one frame) of sparse 8x8 quad blocks, from the frame difference. */
    private void sampleNoise(Frame ref, Frame alt, Field f, List<float[]> out) throws IOException {
        final int stepY = 40, stepX = 24, size = 8;
        List<Callable<List<float[]>>> jobs = new ArrayList<>();
        for (int y = 16; y + size + 16 < qh; y += stepY) {
            final int y0 = y;
            jobs.add(() -> {
                List<float[]> r = new ArrayList<>();
                short[] a = new short[size * 2 * w];
                ref.read(y0 * 2, size * 2, a);
                short[] b = null; int loaded = Integer.MIN_VALUE;
                for (int x0 = 16; x0 + size + 16 < qw; x0 += stepX) {
                    int i = f.at(x0 + size / 2, y0 + size / 2);
                    int dx = Math.round(f.dx[i]), dy = Math.round(f.dy[i]);
                    if (x0 + dx < 0 || x0 + dx + size > qw || y0 + dy < 0 || y0 + dy + size > qh) continue;
                    if (b == null || loaded != dy) {
                        if (b == null) b = new short[size * 2 * w];
                        alt.read((y0 + dy) * 2, size * 2, b);
                        loaded = dy;
                    }
                    for (int c = 0; c < 4; c++) {
                        double sum = 0, sq = 0, level = 0; boolean clipped = false;
                        for (int y1 = 0; y1 < size; y1++) for (int x1 = 0; x1 < size; x1++) {
                            int row = (2 * y1 + (c >> 1)) * w;
                            int va = a[row + 2 * (x0 + x1) + (c & 1)] & 0xffff, vb = b[row + 2 * (x0 + dx + x1) + (c & 1)] & 0xffff;
                            if (va >= white * 95 / 100 || va == 0) clipped = true;
                            float d = va - black - (vb - black) * f.gain;
                            sum += d; sq += d * d; level += va - black;
                        }
                        int m = size * size;
                        if (!clipped) r.add(new float[]{(float) (level / m), (float) ((sq - sum * sum / m) / (m - 1) / 2)});
                    }
                }
                return r;
            });
        }
        for (List<float[]> r : all(jobs)) out.addAll(r);
    }

    /**
     * Least squares line through a low percentile of the variance per brightness bin. Texture and
     * motion only ever add variance, so the low percentile is the noise. Null without enough data.
     */
    static float[] fitNoise(List<float[]> samples) {
        final int bins = 24;
        List<List<float[]>> bin = new ArrayList<>();
        for (int i = 0; i < bins; i++) bin.add(new ArrayList<>());
        for (float[] s : samples) bin.get(Math.min(bins - 1, (int) (Math.sqrt(Math.max(0, s[0]) / 1024) * bins))).add(s);
        double sw = 0, sx = 0, sy = 0, sxx = 0, sxy = 0; int used = 0;
        for (List<float[]> b : bin) {
            if (b.size() < 40) continue;
            b.sort((p, q) -> Float.compare(p[1], q[1]));
            double level = 0;
            for (float[] s : b) level += s[0];
            level = Math.max(0, level / b.size());
            // 30th percentile; 1.10 = median-free correction for 64 samples per block (63 degrees of freedom)
            double v = Math.max(0.05, b.get(b.size() * 3 / 10)[1] * 1.10);
            // relative precision is the same in every bin, so the weight is 1 / v^2
            double k = Math.min(b.size(), 2000) / (v * v);
            sw += k; sx += k * level; sy += k * v; sxx += k * level * level; sxy += k * level * v; used++;
        }
        if (used == 0) return null;
        double det = sw * sxx - sx * sx, a = 0, c = sy / sw;
        if (used > 1 && det > 1e-9 * sw * sxx) { a = (sw * sxy - sx * sy) / det; c = (sy - a * sx) / sw; }
        if (a < 0) { a = 0; c = sy / sw; }
        if (c < 0.05) { c = 0.05; a = Math.max(0, sxx > 0 ? (sxy - c * sx) / sxx : 0); }
        return new float[]{(float) a, (float) c};
    }

    // ---- merge -----------------------------------------------------------------------------------

    /** Catmull-Rom weights, 1/256. */
    private static int[][] cubic() {
        int[][] k = new int[STEPS][4];
        for (int i = 0; i < STEPS; i++) {
            double t = (double) i / STEPS;
            k[i][0] = (int) Math.round(128 * (-t + 2 * t * t - t * t * t));
            k[i][2] = (int) Math.round(128 * (t + 4 * t * t - 3 * t * t * t));
            k[i][3] = (int) Math.round(128 * (-t * t + t * t * t));
            k[i][1] = 256 - k[i][0] - k[i][2] - k[i][3];
        }
        return k;
    }

    /** Merges quad rows [top, top + rows); returns the summed weight of every frame. */
    private double[] band(Frame ref, List<Frame> extra, Field[] fields, float[] noise, int top, int rows, Sink out)
            throws IOException {
        // the window of the weights needs R more rows on both sides
        int y0 = Math.max(0, top - R), y1 = Math.min(qh, top + rows + R), n = y1 - y0;
        short[] base = new short[n * 2 * w];
        ref.read(y0 * 2, n * 2, base);
        float[] acc = new float[rows * 2 * w], total = new float[rows * qw];
        for (int y = 0; y < rows * 2; y++) {
            int o = y * w, s = ((top - y0) * 2 + y) * w;
            for (int x = 0; x < w; x++) acc[o + x] = (base[s + x] & 0xffff) - black;
        }
        Arrays.fill(total, 1f);
        double[] sums = new double[extra.size()];
        float[] warped = new float[n * 2 * w], sq = new float[n * qw], df = new float[n * qw], va = new float[n * qw];
        for (int i = 0; i < sums.length; i++) {
            if (!fields[i].usable) continue;
            warp(extra.get(i), fields[i], y0, n, warped);
            for (int y = 0; y < n; y++) {
                int a = 2 * y * w, b = a + w, o = y * qw;
                for (int x = 0; x < qw; x++, a += 2, b += 2) {
                    float r0 = (base[a] & 0xffff) - black, r1 = (base[a + 1] & 0xffff) - black,
                            r2 = (base[b] & 0xffff) - black, r3 = (base[b + 1] & 0xffff) - black;
                    float d0 = warped[a] - r0, d1 = warped[a + 1] - r1, d2 = warped[b] - r2, d3 = warped[b + 1] - r3;
                    float level = Math.max(0, r0 + r1 + r2 + r3 + 0.5f * (d0 + d1 + d2 + d3)), e = level * MODEL_ERROR;
                    sq[o + x] = d0 * d0 + d1 * d1 + d2 * d2 + d3 * d3;
                    df[o + x] = d0 + d1 + d2 + d3;
                    va[o + x] = 2 * (noise[0] * level + 4 * noise[1]) + 0.25f * e * e;
                }
            }
            box(sq, n); box(df, n); box(va, n);
            double sum = 0;
            for (int y = 0; y < rows; y++) {
                int o = y * qw, s = (top - y0 + y) * qw, a = 2 * y * w, b = a + w;
                int wa = (top - y0 + y) * 2 * w, wb = wa + w;
                for (int x = 0; x < qw; x++, a += 2, b += 2, wa += 2, wb += 2) {
                    float k = weight(sq[s + x] / va[s + x], df[s + x] * df[s + x] / va[s + x]);
                    if (k <= 0) continue;
                    sum += k;
                    total[o + x] += k;
                    acc[a] += k * warped[wa]; acc[a + 1] += k * warped[wa + 1];
                    acc[b] += k * warped[wb]; acc[b + 1] += k * warped[wb + 1];
                }
            }
            sums[i] = sum;
        }
        short[] res = new short[rows * 2 * w];
        for (int y = 0; y < rows * 2; y++) {
            int o = y * w, t = (y >> 1) * qw, s = ((top - y0) * 2 + y) * w;
            for (int x = 0; x < w; x++) {
                float k = total[t + (x >> 1)];
                // an untouched or clipped reference sample stays exactly as the sensor gave it
                int r = base[s + x] & 0xffff;
                res[o + x] = (short) (k == 1f || r >= white ? r
                        : Math.max(0, Math.min(white, Math.round(acc[o + x] / k) + black)));
            }
        }
        out.write(top * 2, rows * 2, res);
        return sums;
    }

    /**
     * Weight of a window of 25 quads from its two noise-relative statistics, both 1 on average for
     * pure noise: energy of the difference (texture out of place) and its squared mean (another
     * object or brightness, which the energy alone misses in the dark).
     */
    static float weight(float energy, float mean) {
        float e = Math.max(0, Math.min(1, (2.0f - energy) / 0.6f));
        float m = Math.max(0, Math.min(1, (14f - mean) / 7f));
        return e * m;
    }

    /** Samples the frame at the displaced positions, per colour plane, minus black, gain applied. */
    private void warp(Frame f, Field field, int y0, int n, float[] dst) throws IOException {
        int blocks = (qw + BLOCK - 1) / BLOCK;
        // block rows stay on a fixed grid, so neighbouring bands agree on the shared rows
        int first = y0 / BLOCK, last = (y0 + n - 1) / BLOCK, count = last - first + 1;
        float[] mx = new float[blocks * count], my = new float[blocks * count];
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int by = 0; by < count; by++) for (int bx = 0; bx < blocks; bx++) {
            int i = by * blocks + bx;
            motion(field, bx * BLOCK + BLOCK / 2, (first + by) * BLOCK + BLOCK / 2, mx, my, i);
            min = Math.min(min, my[i]); max = Math.max(max, my[i]);
        }
        int lo = Math.max(0, y0 + (int) Math.floor(min) - 2), hi = Math.min(qh, y0 + n + (int) Math.ceil(max) + 3);
        if (hi <= lo) { Arrays.fill(dst, 1e6f); return; }
        short[] src = new short[(hi - lo) * 2 * w];
        f.read(lo * 2, (hi - lo) * 2, src);
        int[] tmp = new int[(BLOCK + 3) * BLOCK];
        for (int by = 0; by < count; by++) {
            int ya = Math.max(y0, (first + by) * BLOCK), yb = Math.min(y0 + n, (first + by + 1) * BLOCK);
            for (int bx = 0; bx < blocks; bx++) {
                int i = by * blocks + bx, xa = bx * BLOCK, xb = Math.min(qw, xa + BLOCK), bw = xb - xa, bh = yb - ya;
                int px = Math.round(mx[i] * STEPS), py = Math.round(my[i] * STEPS);
                int ix = Math.floorDiv(px, STEPS), iy = Math.floorDiv(py, STEPS);
                int[] kx = CUBIC[px - ix * STEPS], ky = CUBIC[py - iy * STEPS];
                boolean outside = xa + ix - 1 < 0 || xb + ix + 2 > qw || ya + iy - 1 < lo || yb + iy + 2 > hi;
                for (int c = 0; c < 4; c++) {
                    int cx = c & 1, cy = c >> 1;
                    if (outside) { // nothing to sample: a difference no noise explains
                        for (int y = ya; y < yb; y++) for (int x = xa; x < xb; x++)
                            dst[(2 * (y - y0) + cy) * w + 2 * x + cx] = 1e6f;
                        continue;
                    }
                    for (int y = 0; y < bh + 3; y++) {
                        int s = (2 * (ya + iy - 1 + y - lo) + cy) * w + 2 * (xa + ix - 1) + cx, t = y * BLOCK;
                        for (int x = 0; x < bw; x++, s += 2)
                            tmp[t + x] = kx[0] * (src[s] & 0xffff) + kx[1] * (src[s + 2] & 0xffff)
                                    + kx[2] * (src[s + 4] & 0xffff) + kx[3] * (src[s + 6] & 0xffff);
                    }
                    for (int y = 0; y < bh; y++) {
                        int o = (2 * (ya + y - y0) + cy) * w + 2 * xa + cx, t = y * BLOCK;
                        for (int x = 0; x < bw; x++, o += 2)
                            dst[o] = ((ky[0] * tmp[t + x] + ky[1] * tmp[t + BLOCK + x] + ky[2] * tmp[t + 2 * BLOCK + x]
                                    + ky[3] * tmp[t + 3 * BLOCK + x]) * (1f / 65536) - black) * field.gain;
                    }
                }
            }
        }
    }

    /** Displacement of a block: between tile centres, or the nearest tile across a motion border. */
    private static void motion(Field f, int x, int y, float[] mx, float[] my, int i) {
        float fx = Math.max(0, Math.min(f.tw - 1, (x + 0.0f) / f.tile - 0.5f)), fy = Math.max(0, Math.min(f.th - 1, (y + 0.0f) / f.tile - 0.5f));
        int tx = (int) fx, ty = (int) fy, rx = Math.min(tx + 1, f.tw - 1), ry = Math.min(ty + 1, f.th - 1);
        fx -= tx; fy -= ty;
        int a = ty * f.tw + tx, b = ty * f.tw + rx, c = ry * f.tw + tx, d = ry * f.tw + rx;
        float spread = Math.max(range(f.dx[a], f.dx[b], f.dx[c], f.dx[d]), range(f.dy[a], f.dy[b], f.dy[c], f.dy[d]));
        if (spread > 1.5f) { int k = f.at(x, y); mx[i] = f.dx[k]; my[i] = f.dy[k]; return; }
        mx[i] = (1 - fy) * ((1 - fx) * f.dx[a] + fx * f.dx[b]) + fy * ((1 - fx) * f.dx[c] + fx * f.dx[d]);
        my[i] = (1 - fy) * ((1 - fx) * f.dy[a] + fx * f.dy[b]) + fy * ((1 - fx) * f.dy[c] + fx * f.dy[d]);
    }

    private static float range(float a, float b, float c, float d) {
        return Math.max(Math.max(a, b), Math.max(c, d)) - Math.min(Math.min(a, b), Math.min(c, d));
    }

    /** In-place sum over (2R+1)^2 quads, clipped at the borders. */
    private void box(float[] v, int rows) {
        float[] line = new float[qw];
        for (int y = 0; y < rows; y++) {
            int o = y * qw;
            for (int x = 0; x < qw; x++) {
                float s = v[o + x];
                if (x >= 1) s += v[o + x - 1];
                if (x >= 2) s += v[o + x - 2];
                if (x + 1 < qw) s += v[o + x + 1];
                if (x + 2 < qw) s += v[o + x + 2];
                line[x] = s;
            }
            System.arraycopy(line, 0, v, o, qw);
        }
        float[] src = v.clone();
        for (int y = 0; y < rows; y++) {
            int o = y * qw;
            for (int k = -R; k <= R; k++) {
                int t = y + k;
                if (k == 0 || t < 0 || t >= rows) continue;
                int s = t * qw;
                for (int x = 0; x < qw; x++) v[o + x] += src[s + x];
            }
        }
    }
}
