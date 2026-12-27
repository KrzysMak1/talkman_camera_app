package net.sourceforge.opencamera;

import android.app.ActivityManager;
import android.content.Context;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.TotalCaptureResult;
import android.media.Image;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.system.Os;
import android.util.Log;
import android.view.Surface;

import androidx.annotation.NonNull;

import java.io.FileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * RAW-only frames taken right after an ordinary still and merged into its RAW before Windows ARC.
 * NIE 1:1 z Windows. Off unless persist.debug.lumia.rawmerge=1.
 *
 * The still, its JPEG and its DNG are never touched: any missing or refused frame only means less
 * noise reduction, and any error leaves today's photo. One burst exists at a time; a photo taken
 * before the previous one is rendered is an ordinary single frame.
 */
public final class LumiaRawBurst {
    private static final String TAG = "LumiaRawBurst";
    private static final int HEADER = 56, WIDTH = 5344, HEIGHT = 3744, BLACK = 64, WHITE = 1023;
    private static final long FRAME_BYTES = 2L * WIDTH * HEIGHT;
    // Own threads: the camera handler may be blocked or gone while a session is being closed.
    private static Handler callbacks;
    private static ExecutorService copier;
    private static LumiaRawBurst live;

    private static final class Slot {
        long timestamp;
        Image image;
        CaptureResult result;
        /** The HAL is finished with this request (completed or failed). */
        boolean captured;
        /** Nothing more will happen: copied, failed or cancelled. */
        boolean done;
        boolean copying;
        FileDescriptor fd;
        long exposureNs;
        int iso;
    }

    private final Slot[] slots;
    private final long created = SystemClock.elapsedRealtime();
    private boolean claimed, cancelled;

    private LumiaRawBurst(int count) {
        slots = new Slot[count];
        for (int i = 0; i < count; i++) slots[i] = new Slot();
    }

    public static boolean enabled() { return LumiaWindowsArc.flag("persist.debug.lumia.rawmerge"); }

    /** Extra RAW buffers the picture reader needs for a burst. */
    public static int readerImages() { return enabled() ? LumiaRawMerger.MAX_EXTRA : 0; }

    /** A burst for the still about to be captured, or null = ordinary single frame. */
    public static LumiaRawBurst arm(Context context, int iso, long exposureNs) {
        int n = LumiaRawMerger.extraFrames(iso, exposureNs);
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        ((ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE)).getMemoryInfo(memory);
        // each frame exists as a camera buffer and as a copy; one more for the merged RAW
        long room = memory.lowMemory ? 0 : (memory.availMem - memory.threshold) / FRAME_BYTES;
        n = (int) Math.min(n, (room - 1) / 2);
        LumiaRawBurst stale;
        synchronized (LumiaRawBurst.class) {
            stale = live;
            if (stale != null && stale.isClaimed()) {
                Log.i(TAG, "RAWMERGE_SKIP reason=previous-photo");
                return null;
            }
            live = null;
        }
        if (stale != null) stale.discard();
        if (n <= 0) {
            Log.i(TAG, "RAWMERGE_SKIP iso=" + iso + " exposure_ns=" + exposureNs + " room=" + room);
            return null;
        }
        LumiaRawBurst b = new LumiaRawBurst(n);
        synchronized (LumiaRawBurst.class) {
            if (callbacks == null) {
                HandlerThread t = new HandlerThread("lumia-raw-burst");
                t.start();
                callbacks = new Handler(t.getLooper());
                copier = Executors.newSingleThreadExecutor(r -> new Thread(r, "lumia-raw-copy"));
            }
            live = b;
        }
        Log.i(TAG, "RAWMERGE_ARMED extra=" + n + " iso=" + iso + " exposure_ns=" + exposureNs);
        return b;
    }

    /** The burst belonging to the still whose RAW has just arrived, or null. */
    static LumiaRawBurst claim() {
        LumiaRawBurst b;
        synchronized (LumiaRawBurst.class) { b = live; }
        if (b == null) return null;
        synchronized (b) {
            if (b.claimed || b.cancelled && !b.anyFrame()) return null;
            b.claimed = true;
        }
        return b;
    }

    private synchronized boolean isClaimed() { return claimed; }

    private boolean anyFrame() {
        for (Slot s : slots) if (s.fd != null) return true;
        return false;
    }

    /** Submits the frames; the builder is the still's own, with the RAW reader as its only target. */
    public void capture(CameraCaptureSession session, CaptureRequest.Builder still) {
        try {
            still.setTag(null); // not a photo of its own for the preview callback
            still.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
            still.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_IDLE);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O)
                still.set(CaptureRequest.CONTROL_ENABLE_ZSL, false); // a past frame would not be a new sample
            // one capture() each: every callback must know its slot
            for (Slot s : slots) session.capture(still.build(), new Callback(s), callbacks);
        } catch (Exception e) { // the still itself is already submitted and goes on
            Log.w(TAG, "RAWMERGE_SUBMIT_FAILED " + e);
            synchronized (this) {
                for (Slot s : slots) if (s.timestamp == 0) fail(s);
            }
        }
    }

    private final class Callback extends CameraCaptureSession.CaptureCallback {
        private final Slot slot;
        Callback(Slot slot) { this.slot = slot; }

        @Override public void onCaptureStarted(@NonNull CameraCaptureSession c, @NonNull CaptureRequest r, long timestamp, long frame) {
            synchronized (LumiaRawBurst.this) { slot.timestamp = timestamp; }
        }

        @Override public void onCaptureCompleted(@NonNull CameraCaptureSession c, @NonNull CaptureRequest r, @NonNull TotalCaptureResult result) {
            synchronized (LumiaRawBurst.this) {
                slot.captured = true;
                slot.result = result;
                copyWhenReady(slot);
                LumiaRawBurst.this.notifyAll();
            }
        }

        @Override public void onCaptureFailed(@NonNull CameraCaptureSession c, @NonNull CaptureRequest r, @NonNull CaptureFailure f) {
            Log.w(TAG, "RAWMERGE_FRAME_FAILED reason=" + f.getReason());
            synchronized (LumiaRawBurst.this) { fail(slot); }
        }

        @Override public void onCaptureBufferLost(@NonNull CameraCaptureSession c, @NonNull CaptureRequest r, @NonNull Surface s, long frame) {
            Log.w(TAG, "RAWMERGE_BUFFER_LOST frame=" + frame);
            synchronized (LumiaRawBurst.this) { fail(slot); }
        }

        @Override public void onCaptureSequenceAborted(@NonNull CameraCaptureSession c, int sequence) {
            synchronized (LumiaRawBurst.this) { if (!slot.captured) fail(slot); }
        }
    }

    /** Takes over a RAW image that belongs to the running burst; false = it is the photo's own. */
    public static boolean take(Image image) {
        LumiaRawBurst b;
        synchronized (LumiaRawBurst.class) { b = live; }
        if (b == null) return false;
        synchronized (b) {
            for (Slot s : b.slots) {
                if (s.timestamp == 0 || s.timestamp != image.getTimestamp()) continue;
                if (s.done || s.image != null) image.close();
                else {
                    s.image = image;
                    b.copyWhenReady(s);
                }
                return true;
            }
        }
        return false;
    }

    /** With the lock held. */
    private void copyWhenReady(Slot s) {
        if (s.done || s.copying || s.image == null || s.result == null) return;
        s.copying = true;
        copier.execute(() -> copy(s));
    }

    private void copy(Slot s) {
        FileDescriptor fd = null;
        try {
            Long ts = s.result.get(CaptureResult.SENSOR_TIMESTAMP), exposure = s.result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            Integer iso = s.result.get(CaptureResult.SENSOR_SENSITIVITY), flash = s.result.get(CaptureResult.FLASH_STATE);
            Image image = s.image;
            if (ts == null || exposure == null || iso == null || ts != image.getTimestamp()) throw new IOException("metadata");
            if (flash != null && flash == CaptureResult.FLASH_STATE_FIRED) throw new IOException("flash");
            Image.Plane plane = image.getPlanes()[0];
            if (image.getWidth() != WIDTH || image.getHeight() != HEIGHT || plane.getPixelStride() != 2)
                throw new IOException("geometry");
            fd = Os.memfd_create("lumia-raw-extra", 1);
            Os.ftruncate(fd, FRAME_BYTES);
            ByteBuffer src = plane.getBuffer();
            int stride = plane.getRowStride(), row = 2 * WIDTH;
            if (stride == row) {
                src.position(0).limit((int) FRAME_BYTES);
                write(fd, src, 0);
            } else for (int y = 0; y < HEIGHT; y++) {
                src.limit(y * stride + row).position(y * stride);
                write(fd, src, (long) y * row);
            }
            synchronized (this) {
                s.exposureNs = exposure;
                s.iso = iso;
                if (!cancelled || claimed) { s.fd = fd; fd = null; }
            }
        } catch (Exception e) {
            Log.w(TAG, "RAWMERGE_COPY_FAILED " + e);
        } finally {
            close(fd);
            synchronized (this) {
                s.copying = false;
                finish(s);
            }
        }
    }

    /** With the lock held. */
    private void fail(Slot s) {
        s.captured = true;
        if (!s.copying) finish(s);
        notifyAll();
    }

    /** With the lock held. */
    private void finish(Slot s) {
        if (s.image != null) s.image.close();
        s.image = null;
        s.result = null;
        s.done = true;
        notifyAll();
    }

    /** Before the session is closed: closing it with RAW requests in flight can hang the camera HAL. */
    public static void awaitCaptured() {
        LumiaRawBurst b;
        synchronized (LumiaRawBurst.class) { b = live; }
        if (b != null) b.await(1000, true);
    }

    /** Before the RAW reader is closed: no copy may still read its buffers. Copied frames are kept. */
    public static void readerClosing() {
        LumiaRawBurst b;
        synchronized (LumiaRawBurst.class) { b = live; }
        if (b == null) return;
        boolean unclaimed;
        synchronized (b) {
            b.cancelled = true;
            for (Slot s : b.slots) if (!s.done && !s.copying) b.fail(s);
            unclaimed = !b.claimed;
        }
        b.await(1000, false);
        if (unclaimed) b.discard();
    }

    private synchronized boolean await(long ms, boolean captured) {
        long end = SystemClock.elapsedRealtime() + ms;
        while (true) {
            boolean ready = true;
            for (Slot s : slots) ready &= captured ? s.captured : s.done;
            long left = end - SystemClock.elapsedRealtime();
            if (ready) return true;
            if (left <= 0) {
                Log.w(TAG, "RAWMERGE_TIMEOUT waiting for " + (captured ? "captures" : "copies"));
                return false;
            }
            try { wait(left); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return false; }
        }
    }

    /** Ends the burst and frees its frames. Safe to call more than once. */
    void discard() {
        synchronized (LumiaRawBurst.class) { if (live == this) live = null; }
        synchronized (this) {
            cancelled = true;
            claimed = false; // a copy still running frees its own frame
            for (Slot s : slots) {
                if (!s.done && !s.copying) fail(s);
                close(s.fd);
                s.fd = null;
            }
        }
    }

    /**
     * Merges the frames into a copy of the still's ARC packet (56-byte header, then the RAW).
     * Returns false = use the still's own packet; out may then hold anything.
     */
    boolean merge(FileDescriptor packet, long stillNs, long exposureNs, int iso, FileDescriptor out) {
        long start = SystemClock.elapsedRealtime();
        await(1500, false);
        long waited = SystemClock.elapsedRealtime() - start;
        List<LumiaRawMerger.Frame> frames = new ArrayList<>();
        synchronized (this) {
            for (Slot s : slots) {
                if (!s.done || s.fd == null) continue;
                // taken after this still and close to it: never a frame of another photo
                if (s.timestamp <= stillNs || s.timestamp - stillNs > 2_000_000_000L
                        || !LumiaRawMerger.sameExposure(exposureNs, iso, s.exposureNs, s.iso)) {
                    Log.i(TAG, "RAWMERGE_FRAME_REFUSED delta_ns=" + (s.timestamp - stillNs)
                            + " exposure_ns=" + s.exposureNs + "/" + exposureNs + " iso=" + s.iso + "/" + iso);
                    continue;
                }
                frames.add(new File(s.fd, 0));
            }
        }
        if (frames.isEmpty()) {
            Log.i(TAG, "RAWMERGE_FALLBACK no usable frame, waited_ms=" + waited);
            return false;
        }
        try {
            Os.ftruncate(out, HEADER + FRAME_BYTES);
            ByteBuffer header = ByteBuffer.allocate(HEADER);
            if (Os.pread(packet, header, 0) != HEADER) throw new IOException("header");
            header.flip();
            write(out, header, 0);
            File target = new File(out, HEADER);
            LumiaRawMerger.Stats s = LumiaRawMerger.merge(new File(packet, HEADER), frames, WIDTH, HEIGHT, BLACK, WHITE,
                    Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())), target);
            StringBuilder each = new StringBuilder();
            for (int i = 0; i < s.weight.length; i++)
                each.append(String.format(Locale.US, " [weight=%.2f gain=%.3f shift=%.1fpx]", s.weight[i], s.gain[i], s.shift[i]));
            Log.i(TAG, "RAWMERGE_APPLIED frames=" + (1 + frames.size()) + each
                    + String.format(Locale.US, " noise=%.4f/%.2f", s.noiseA, s.noiseB)
                    + " waited_ms=" + waited + " merge_ms=" + (SystemClock.elapsedRealtime() - start - waited)
                    + " since_still_ms=" + (SystemClock.elapsedRealtime() - created));
            return true;
        } catch (Exception | OutOfMemoryError e) {
            Log.w(TAG, "RAWMERGE_FALLBACK " + e);
            return false;
        }
    }

    /** RAW rows of a memfd. */
    private static final class File implements LumiaRawMerger.Frame, LumiaRawMerger.Sink {
        private static final int CHUNK = 32; // rows per transfer
        private final ThreadLocal<ByteBuffer> buffers = ThreadLocal.withInitial(
                () -> ByteBuffer.allocateDirect(CHUNK * 2 * WIDTH).order(ByteOrder.LITTLE_ENDIAN));
        private final FileDescriptor fd;
        private final long base;

        File(FileDescriptor fd, long base) { this.fd = fd; this.base = base; }

        @Override public void read(int row, int rows, short[] dst) throws IOException {
            ByteBuffer b = buffers.get();
            for (int y = 0; y < rows; y += CHUNK) {
                int n = Math.min(CHUNK, rows - y);
                b.clear().limit(n * 2 * WIDTH);
                long at = base + (long) (row + y) * 2 * WIDTH;
                try {
                    while (b.hasRemaining()) {
                        int got = Os.pread(fd, b, at);
                        if (got <= 0) throw new IOException("short RAW");
                        at += got;
                    }
                } catch (android.system.ErrnoException e) { throw new IOException(e); }
                b.flip();
                b.asShortBuffer().get(dst, y * WIDTH, n * WIDTH);
            }
        }

        @Override public void write(int row, int rows, short[] src) throws IOException {
            ByteBuffer b = buffers.get();
            for (int y = 0; y < rows; y += CHUNK) {
                int n = Math.min(CHUNK, rows - y);
                b.clear();
                b.asShortBuffer().put(src, y * WIDTH, n * WIDTH);
                b.limit(n * 2 * WIDTH);
                LumiaRawBurst.write(fd, b, base + (long) (row + y) * 2 * WIDTH);
            }
        }
    }

    private static void write(FileDescriptor fd, ByteBuffer src, long at) throws IOException {
        try {
            while (src.hasRemaining()) at += Os.pwrite(fd, src, at);
        } catch (android.system.ErrnoException e) { throw new IOException(e); }
    }

    private static void close(FileDescriptor fd) {
        if (fd != null) try { Os.close(fd); } catch (Exception ignored) {}
    }
}
