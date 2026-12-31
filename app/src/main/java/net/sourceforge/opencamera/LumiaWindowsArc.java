// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.media.Image;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.Build;
import android.os.Looper;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.system.Os;
import android.util.Log;

import androidx.exifinterface.media.ExifInterface;

import net.sourceforge.opencamera.cameracontroller.RawImage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;

/** Lumia/Windows still processing (R02): the original Windows ARC "Analyzer"
 *  pipe (talkman-icarosd, abstract socket @talkman_arc) processes the RAW of the
 *  same capture in the background, like Windows. The ordinary JPEG is produced
 *  immediately; only its saving waits for the Windows image, which replaces the
 *  pixels (EXIF copied from the original JPEG). Any failure keeps the original
 *  JPEG. Only full-resolution Windows still windows are replaced. */
public final class LumiaWindowsArc {
    private static final String TAG = "LumiaWindowsArc";
    public static final String PREF = "lumia_windows_arc";
    public static final String PREF_ZSL = "lumia_zsl_app";
    private static final Object lock = new Object();
    private static long serial;
    // v6 height, populated off the UI thread by the signed client's existing query.
    private static volatile int timingFlags;
    static boolean backgroundEnabled() { return (timingFlags & 8)!=0; }
    public static boolean fastShot() { return (timingFlags & 2)!=0; }
    public static boolean cafWait() { return (timingFlags & 128)!=0; }
    public static boolean timing() { return (timingFlags & 1)!=0; }
    // NOT 1:1 with Windows. v6 height bit 12, absent on older services.
    public static boolean winFast2() {
        int bits = stillFeatures;
        return bits >= 0 && (bits & (1 << 20)) != 0;
    }
    // v6 height bit 8: persist.vendor.camera.talkman.re16.arcface=1, the service takes a face hint (B01).
    private static final int FEATURE_ARC_FACE = 1 << 16;
    private static volatile boolean arcFaceAvailable;
    // v6 height bit 9: persist.vendor.camera.talkman.re16.richon=1, the 3A takes TMultiframeMode 10 (B04a).
    private static final int FEATURE_RICH_ON = 1 << 17;
    private static volatile boolean richOnAvailable;
    public static boolean richOn() { return richOnAvailable; }
    /** Rich Capture mode of the current settings, 0 or 10 (LumiaBracketPlan.richMode). */
    public static volatile int richMode;
    private static final LumiaFaceHint[] faceHints = {new LumiaFaceHint(), new LumiaFaceHint()};
    public static void mark(String stage) {
        if (timing()) Log.i(TAG, "RE16_SHOT_TIME stage="+stage+" us="+System.nanoTime()/1000);
    }
    static boolean tagged(byte[] data) {
        synchronized (lock) { return jpegs.containsKey(data) || exactJpegs.containsKey(data); }
    }
    static void discard(byte[] data) {
        synchronized(lock) {
            ExactPhoto exact = exactJpegs.remove(data);
            if (exact != null) { exact.identity.cancel(); close(exact.packet); lock.notifyAll(); }
            Long id=jpegs.remove(data);
            if (id!=null) discardRaw(id);
        }
    }
    // NOT 1:1 with Windows. renderOne has already removed the JPEG tag
    // when its RAW wait ends. Retire that serial under lock as well.
    private static void discardRaw(long id) {
        if (winFast2()) discarded.add(id);
        close(packets.remove(id));
        close(noFlash.remove(id));
    }

    // NOT 1:1 with Windows. A RAW copy can finish after the saver gives up.
    // Called under lock, in the same five-capture window as packets.
    private static void publishRaw(Map<Long, Packet> target, long id, Packet p) {
        if (winFast2() && (id < serial - 4 || discarded.contains(id))) close(p);
        else close(target.put(id, p));
        lock.notifyAll();
    }

    static int backgroundLimit() {
        if (!backgroundEnabled()) return 0;
        int bits=queryWindowsFeatures(winFast2() ? -1 : 0);
        if (bits < 0) {
            Log.w(TAG, "ARC background budget query failed");
            return -1;
        }
        return (bits >>> 12) & 3;
    }
    private static FileDescriptor rawFile(String name) throws Exception {
        if ((timingFlags & 4)!=0) {
            try { return Os.memfd_create(name, 3); } // CLOEXEC | ALLOW_SEALING
            catch (android.system.ErrnoException ignored) {}
        }
        return Os.memfd_create(name, 1);
    }
    private static int sequence;
    private static final Map<byte[], Long> jpegs = Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Long, Packet> packets = new HashMap<>();
    private static final java.util.Set<Long> discarded = new java.util.HashSet<>();
    private static final Map<Long, java.util.List<Packet>> bursts = new HashMap<>();
    private static final Map<byte[], Long> burstJpegs = Collections.synchronizedMap(new IdentityHashMap<>());

    // Separate identity namespace; managed stills never use the mutable legacy serial.
    private static final java.util.LinkedHashMap<byte[], ExactPhoto> exactJpegs = new java.util.LinkedHashMap<>();
    private static final class ExactPhoto {
        final LumiaPrimaryArcIdentity identity;
        final long logSerial;
        Packet packet;
        ExactPhoto(LumiaPrimaryArcIdentity identity, long logSerial) {
            this.identity = identity; this.logSerial = logSerial;
        }
    }

    public static void tagExactJpeg(byte[] data, LumiaPrimaryArcIdentity identity) {
        synchronized (lock) {
            if (!identity.jpegMatches(data)) return;
            if (exactJpegs.containsKey(data)) return;
            while (exactJpegs.size() >= 4) {
                byte[] oldest = exactJpegs.keySet().iterator().next();
                ExactPhoto old = exactJpegs.remove(oldest);
                old.identity.cancel();
                close(old.packet);
            }
            exactJpegs.put(data, new ExactPhoto(identity, serial));
            lock.notifyAll();
        }
    }

    public static void cancelExact(LumiaPrimaryArcIdentity identity) {
        if (identity == null) return;
        synchronized (lock) {
            ExactPhoto entry = exactJpegs.get(identity.jpegBytes());
            // A completed copy belongs to the saver, independently of camera closure.
            if (entry == null || entry.identity != identity || entry.packet == null)
                identity.cancel();
            lock.notifyAll();
        }
    }

    static void abandonExactJpeg(byte[] data, LumiaPrimaryArcIdentity identity) {
        synchronized (lock) {
            ExactPhoto entry = exactJpegs.get(data);
            if (entry != null && entry.identity == identity) {
                exactJpegs.remove(data);
                close(entry.packet);
                entry.packet = null;
            }
            identity.cancel();
            lock.notifyAll();
        }
    }

    public static void offerExactRaw(LumiaPrimaryArcIdentity identity,
                                     net.sourceforge.opencamera.cameracontroller.RawImage raw) {
        byte[] jpeg = identity.jpegBytes();
        ExactPhoto entry;
        synchronized (lock) {
            entry = exactJpegs.get(jpeg);
            if (entry == null || entry.identity != identity || entry.packet != null
                    || !identity.rawMatches(raw)) {
                cancelExact(identity);
                return;
            }
        }
        // Synchronous copy while the ordinary RawImage is still owned by the callback.
        Packet packet = makePacket(raw.getImage(), raw.captureResult, raw.cameraId, entry.logSerial);
        synchronized (lock) {
            if (exactJpegs.get(jpeg) == entry && identity.rawMatches(raw) && entry.packet == null) {
                entry.packet = packet;
            } else close(packet);
            lock.notifyAll();
        }
    }

    private static final class Packet {
        FileDescriptor fd;
        int bytes, camera, width, height, orientation;
        boolean failed, flashFired, requireFired;
        boolean cubicFlashOff;
        int exifFlash = -1;
        int zslFrame;
        long zslWallMs, zslDeltaNs;
        Integer zslEv, captureWb;
        long exposureNs;
        int sensitivity;
        float[] lensShading;
        float zoom = 1f; // digital zoom of this capture (CONTROL_ZOOM_RATIO or SCALER_CROP_REGION)
        long rawNs; // header words 10..11
        float[] face; // main face as fractions of this packet's frame, or null (B01)
    }

    private LumiaWindowsArc() {}

    /** Device/OS support and the user option (default on, as on Windows). */
    public static boolean enabled(Context context) {
        if (!"talkman".equals(Build.DEVICE) || Build.VERSION.SDK_INT < 30) return false;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        return prefs.getBoolean(PREF, true);
    }

    public static Capture captureStarted() {
        synchronized (lock) {
            serial++;
            if (winFast2()) {
                discarded.removeIf(k -> k < serial - 4);
                noFlash.entrySet().removeIf(e -> {
                    if (e.getKey() >= serial - 4) return false;
                    close(e.getValue());
                    return true;
                });
                // NOT 1:1 with Windows. Both tags can refer to one photo.
                java.util.Set<Long> pruned = new java.util.HashSet<>();
                java.util.function.Predicate<Long> stale = id -> {
                    if (id >= serial - 4) return false;
                    pruned.add(id);
                    return true;
                };
                jpegs.values().removeIf(stale);
                burstJpegs.values().removeIf(stale);
                for (long id : pruned)
                    Log.w(TAG, "ARC_FALLBACK capture=" + id + " reason=stale_jpeg_tag");
            }
            // drop stale packets of earlier captures
            for (Map.Entry<Long, Packet> e : packets.entrySet()) if (e.getKey() < serial - 4) close(e.getValue());
            packets.keySet().removeIf(k -> k < serial - 4);
            for (Map.Entry<Long, java.util.List<Packet>> e : bursts.entrySet()) if (e.getKey() < serial - 4) for (Packet q : e.getValue()) close(q);
            bursts.keySet().removeIf(k -> k < serial - 4);
            return winFast2() ? new Capture(serial) : null;
        }
    }

    // NOT 1:1 with Windows. A delayed JPEG or RAW callback still belongs
    // to the PictureCallback that started it, even after a camera switch.
    public static final class Capture {
        final long id;
        final boolean hdr = autoHdrCapture;
        final BracketFrame[] night = lowLightFrames;
        private Capture(long id) { this.id = id; }
    }
    private static final ThreadLocal<Capture> activeCapture = new ThreadLocal<>();

    public static boolean forCapture(Capture capture, java.util.function.BooleanSupplier callback) {
        if (capture == null) return callback.getAsBoolean();
        Capture previous = activeCapture.get();
        activeCapture.set(capture);
        try {
            return callback.getAsBoolean();
        } finally {
            if (previous == null) activeCapture.remove();
            else activeCapture.set(previous);
        }
    }

    private static long packetId() {
        Capture capture = activeCapture.get();
        return capture == null ? serial : capture.id;
    }

    static BracketFrame[] nightPlan() {
        Capture capture = activeCapture.get();
        return capture == null ? lowLightFrames : capture.night;
    }

    static boolean autoHdr() {
        Capture capture = activeCapture.get();
        return capture == null ? autoHdrCapture : capture.hdr;
    }

    public static void tagJpeg(byte[] data) {
        synchronized (lock) { jpegs.put(data, packetId()); }
    }

    /** Copies the RAW16 plane of this capture into a memfd packet (56-byte header
     *  as consumed by the original ARC harness). Must be called before the RAW
     *  image is closed. */
    public static void offerRaw(Image image, CaptureResult result, String cameraId) {
        long s;
        synchronized (lock) { s = packetId(); }
        Long timestamp = result == null ? null : result.get(CaptureResult.SENSOR_TIMESTAMP);
        // Opt-in (re16 rear-still): reject a RAW whose result belongs to another frame.
        // With the property off the previous behaviour is kept.
        if ((strictRawMatch || winFast2())
                && (timestamp == null || timestamp <= 0 || timestamp != image.getTimestamp())) {
            Log.w(TAG, "ARC_RAW_UNMATCHED capture=" + s + " image_ns=" + image.getTimestamp()
                    + " result_ns=" + timestamp);
            Packet rejected = new Packet();
            rejected.failed = true;
            synchronized (lock) {
                publishRaw(packets, s, rejected);
            }
            return;
        }
        Packet p = makePacket(image, result, cameraId, s);
        synchronized (lock) {
            publishRaw(packets, s, p);
        }
    }

    public static boolean offerZsl(Image image, CaptureResult result, String cameraId,
                                   int frame, int orientation, long trigger, boolean realtime) {
        Long ns = result.get(CaptureResult.SENSOR_TIMESTAMP);
        if (ns == null || ns <= 0 || ns != image.getTimestamp() || frame <= 0) return false;
        long s;
        synchronized (lock) { s = packetId(); }
        Packet p = makePacket(image, result, cameraId, s);
        if (p.failed || p.flashFired || p.zoom != 1f || p.exposureNs <= 0 || p.sensitivity <= 0) {
            close(p);
            Log.w(TAG, "RE16_ZSL_APP frame=" + frame + " delta_ns=" + (ns-trigger) + " reason=packet");
            return false;
        }
        p.orientation = orientation;
        p.exifFlash = 0x10; // only OFF and no fired/partial frame passed the controller
        p.zslFrame = frame;
        p.zslDeltaNs = ns - trigger;
        long sensorNow = realtime ? android.os.SystemClock.elapsedRealtimeNanos() : System.nanoTime();
        p.zslWallMs = System.currentTimeMillis() - (sensorNow - ns) / 1_000_000L;
        p.zslEv = result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION);
        p.captureWb = result.get(CaptureResult.CONTROL_AWB_MODE);
        synchronized (lock) {
            publishRaw(packets, s, p);
        }
        Log.i(TAG, "RE16_ZSL_APP frame=" + frame + " raw_ns=" + ns + " delta_ns=" + (ns-trigger)
                + " et_ns=" + p.exposureNs + " iso=" + p.sensitivity + " reason=queued");
        return true;
    }

    /** RAW frames of a bracketed capture (order as captured: dark, base, light). */
    public static void offerRawBurst(java.util.List<Image> images, java.util.List<CaptureResult> results, String cameraId) {
        long s;
        synchronized (lock) { s = packetId(); }
        java.util.List<Packet> list = new java.util.ArrayList<>();
        boolean valid = images.size() == 3 && results.size() == 3;
        long previousTimestamp = 0;
        for (int i = 0; valid && i < 3; i++) {
            Image image = images.get(i);
            CaptureResult result = results.get(i);
            long timestamp = image != null ? image.getTimestamp() : 0;
            Long metadataTimestamp = result != null ? result.get(CaptureResult.SENSOR_TIMESTAMP) : null;
            valid = timestamp > previousTimestamp && metadataTimestamp != null && timestamp == metadataTimestamp;
            previousTimestamp = timestamp;
        }
        if (valid) {
            for (int i = 0; i < images.size(); i++) list.add(makePacket(images.get(i), results.get(i), cameraId, s));
        } else {
            Log.w(TAG, "HDR_FALLBACK capture=" + s + " invalid RAW bracket identity");
        }
        synchronized (lock) {
            putBurst(s, list);
            lock.notifyAll();
        }
    }

    // Caller holds lock. NOT 1:1 with Windows. A duplicate callback must
    // not orphan the previous bracket's memfds or mix HDR and LLF frames.
    private static void putBurst(long id, java.util.List<Packet> frames) {
        java.util.List<Packet> old = bursts.put(id, frames);
        if (winFast2() && old != null) {
            for (Packet p : old) close(p);
            for (Packet p : frames) close(p);
            bursts.put(id, Collections.emptyList());
        }
    }

    private static Packet makePacket(Image image, CaptureResult result, String cameraId, long s) {
        return makePacket(image, result, cameraId, s, 0);
    }

    public static int llfRawIso(int targetIso) {
        return Math.min(400, targetIso);
    }

    static int llfIspGainQ8(int targetIso, int reportedIso) {
        return Math.max(256, Math.round(256f * targetIso / reportedIso));
    }

    private static Packet makePacket(Image image, CaptureResult result, String cameraId, long s, int targetIso) {
        Packet p = new Packet();
        try {
            int camera = Integer.parseInt(cameraId);
            int w = image.getWidth(), h = image.getHeight();
            if (!((camera == 0 && w == 5344 && h == 3744) || (camera == 1 && w == 2592 && h == 1944)))
                throw new IllegalStateException("not a full sensor RAW " + w + "x" + h);
            Image.Plane plane = image.getPlanes()[0];
            if (plane.getPixelStride() != 2) throw new IllegalStateException("pixel stride");
            Long exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
            Long ts = result.get(CaptureResult.SENSOR_TIMESTAMP);
            Integer orientation = result.get(CaptureResult.JPEG_ORIENTATION);
            if (exposure == null || iso == null || ts == null || exposure <= 0 || iso <= 0) throw new IllegalStateException("metadata");
            int ispGainQ8 = 0;
            if (targetIso > 0) {
                // LLF requests at most 8x sensor gain. ARC restores the remaining gain after RAW.
                int requestedIso = llfRawIso(targetIso);
                Long requestedEt = result.getRequest().get(CaptureRequest.SENSOR_EXPOSURE_TIME);
                if (Math.abs(iso - requestedIso) > 2 || requestedEt == null
                        || Math.abs(exposure - requestedEt) > Math.max(100_000, requestedEt / 50))
                    throw new IllegalStateException("LLF exposure did not latch " + exposure + "/" + iso);
                ispGainQ8 = llfIspGainQ8(targetIso, iso);
            }
            int rowBytes = w * 2, plane_bytes = rowBytes * h;
            p.fd = rawFile("lumia-arc-raw");
            p.bytes = 56 + plane_bytes;
            Os.ftruncate(p.fd, p.bytes);
            ByteBuffer hd = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
            hd.putInt(0x5741524c).putInt(2).putInt(w).putInt(h).putInt(rowBytes).putInt(10)
                    .putInt(camera == 0 ? 2 : 1).putInt((int) Math.max(1, (exposure + 500) / 1000)).putInt(isoWithEv(iso, result))
                    .putInt(plane_bytes).putLong(ts).putInt(0).putInt(ispGainQ8); // LLF mode transports the extra gain
            writeFully(p.fd, hd.array(), 0);
            mark("transfer_begin");
            ByteBuffer src = plane.getBuffer();
            int stride = plane.getRowStride();
            { // diagnostic: centre RAW signal vs reported exposure (detects frames whose exposure did not latch)
                long sum = 0; int n = 0; ByteBuffer le = src.duplicate().order(ByteOrder.LITTLE_ENDIAN);
                for (int y = h * 3 / 8; y < h * 5 / 8; y += 16) for (int x = w * 3 / 8; x < w * 5 / 8; x += 16) {
                    sum += (le.getShort(y * stride + x * 2) & 0xffff) - 64; n++;
                }
                double mean = n > 0 ? (double) sum / n : 0;
                Log.i(TAG, "ARC_RAW_SIGNAL camera=" + camera + " exposure_ns=" + exposure + " iso=" + iso + " mean=" + String.format(java.util.Locale.US, "%.1f", mean)
                        + " per_exposure=" + String.format(java.util.Locale.US, "%.4g", mean / ((double) exposure * iso / 1e9)));
            }
            if (winFast2()) {
                if (stride < rowBytes) throw new java.io.IOException("short RAW stride");
                writePlane(p.fd, src, stride, rowBytes, h);
            } else if (stride == rowBytes) {
                src.position(0).limit(plane_bytes);
                long off = 56;
                while (src.hasRemaining()) off += Os.pwrite(p.fd, src, off);
            } else {
                byte[] row = new byte[rowBytes];
                for (int y = 0; y < h; y++) {
                    src.position(y * stride);
                    src.get(row);
                    writeFully(p.fd, row, 56L + (long) y * rowBytes);
                }
            }
            mark("transfer_end");
            Integer flash = result.get(CaptureResult.FLASH_STATE);
            p.flashFired = flash != null && flash == CaptureResult.FLASH_STATE_FIRED;
            // Do not infer OFF from a missing state or from "not FIRED".
            if (camera == 0 && ts > 0 && ts == image.getTimestamp() && flash != null
                    && (flash == CaptureResult.FLASH_STATE_READY || flash == CaptureResult.FLASH_STATE_UNAVAILABLE)) {
                try {
                    CaptureRequest request = result.getRequest();
                    if (request != null) {
                        Integer ae = request.get(CaptureRequest.CONTROL_AE_MODE);
                        Integer mode = request.get(CaptureRequest.FLASH_MODE);
                        p.cubicFlashOff = ae != null && ae == CaptureRequest.CONTROL_AE_MODE_ON
                                && mode != null && mode == CaptureRequest.FLASH_MODE_OFF;
                    }
                } catch (RuntimeException ignored) {
                    // Unknown optional evidence must not alter ordinary RAW packet handling.
                    p.cubicFlashOff = false;
                }
            }
            if (camera == 0 && flash != null && flag("persist.debug.lumia.arc_exif_flash")) {
                CaptureRequest request = result.getRequest();
                Integer ae = request.get(CaptureRequest.CONTROL_AE_MODE);
                Integer mode = request.get(CaptureRequest.FLASH_MODE);
                p.exifFlash = LumiaArcFlash.exifValue(flash, ae, mode);
                if (p.exifFlash >= 0)
                    Log.i(TAG, "ARC_EXIF_FLASH capture=" + s + " state=" + flash
                            + " ae=" + ae + " mode=" + mode + " value=" + p.exifFlash);
            }
            p.camera = camera; p.width = w; p.height = h; p.orientation = orientation != null ? orientation : 0;
            p.zoom = zoomOf(result, w, h);
            p.rawNs = ts;
            if (arcFaceAvailable && ts > 0 && ts == image.getTimestamp()) p.face = faceOf(result, camera, w, h, ts);
            if (ts == image.getTimestamp()) {
                if (winExif()) p.captureWb = result.get(CaptureResult.CONTROL_AWB_MODE);
                p.exposureNs = exposure;
                p.sensitivity = iso;
                Integer shadingMode = result.getRequest().get(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE);
                if (useSingleLsc && camera == 0 && shadingMode != null
                        && shadingMode == CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE_ON) {
                    android.hardware.camera2.params.LensShadingMap map =
                            result.get(CaptureResult.STATISTICS_LENS_SHADING_CORRECTION_MAP);
                    if (map != null && map.getColumnCount() == 17 && map.getRowCount() == 13) {
                        p.lensShading = new float[map.getGainFactorCount()];
                        map.copyGainFactors(p.lensShading, 0);
                    }
                }
            }
            Log.i(TAG, "ARC_RAW_QUEUED capture=" + s + " camera=" + camera + " exposure_ns=" + exposure + " iso=" + iso + " flash=" + p.flashFired);
        } catch (Exception e) {
            Log.w(TAG, "ARC_RAW_UNAVAILABLE capture=" + s + " " + e);
            close(p);
            p.failed = true;
        } catch (OutOfMemoryError e) {
            if (!winFast2()) throw e;
            close(p);
            p.failed = true;
        }
        return p;
    }

    /** Windows Dynamic Flash (Nips3A.Bracketing.Decision.FnF.Enable=1, FnF.FlashFrameIndex=1):
     *  a still that fires the flash is preceded by one RAW frame without flash and
     *  the pair goes to the original MultiFrame_FnF. Set while Standard photo mode
     *  with Windows processing and the Dynamic Flash option are active. */
    public static final String PREF_DYNAMIC_FLASH = "lumia_dynamic_flash";
    public static volatile boolean fnfActive;
    private static final Map<Long, Packet> noFlash = new HashMap<>();

    /** RAW reference. In the ambient-first path, the still's onStarted is still pending. */
    public static long offerRawNoFlash(Image image, CaptureResult result, String cameraId,
                                       boolean beforeStill, boolean requireFired) {
        long s;
        synchronized (lock) { s = beforeStill ? serial + 1 : serial; }
        Packet p = makePacket(image, result, cameraId, s);
        synchronized (lock) {
            p.requireFired = requireFired;
            publishRaw(noFlash, s, p);
            noFlash.keySet().removeIf(k -> { if (k < serial - 4) { close(noFlash.get(k)); return true; } return false; });
        }
        Log.i(TAG, "FNF_NOFLASH_QUEUED capture=" + s + " ok=" + !p.failed);
        return s;
    }

    public static void discardRawNoFlash(long capture) {
        synchronized (lock) { close(noFlash.remove(capture)); }
    }

    /** One frame of the original Windows Nips3A bracketing plan (CBracketing AEC
     *  results computed by the Windows 3A in talkman-stock-awbd, R14). */
    public static final class BracketFrame {
        public final long exposureNs; public final int iso; public final float ev;
        BracketFrame(long e, int i, float v) { exposureNs = e; iso = i; ev = v; }
        @Override public String toString() { return "ev=" + ev + " et=" + exposureNs / 1000 + "us iso=" + iso; }
    }
    private static final int LIVE_HEADER = 40, LIVE_BRACKETING = 0xf8, LIVE_PROCEDURE = 0x44, LIVE_AEC = 0xa68, LIVE_CTX_A = 0x100;
    private static final int[] FACTORY_BASE_ISO = {80, 110};
    private static volatile boolean useSingleLsc;
    private static volatile boolean strictRawMatch;
    /** E8: the service reported persist.vendor.camera.talkman.re16.hwjpeg=1 (feature bit 32). */
    private static volatile boolean hwJpegAvailable;
    private static volatile int requestedMode = -1;
    private static volatile long modeRequestedUs;
    private static final java.util.concurrent.Executor strictModeExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(r -> new Thread(r, "lumia-capture-plan"));
    private static Object planOwner;
    private static int planMode = -1;
    private static long planSinceUs;

    public static synchronized void requestCapturePlan(Object owner, String cameraId, int mode) {
        if (planOwner == owner && planMode == mode) return;
        planOwner = owner;
        planMode = mode;
        planSinceUs = Long.MAX_VALUE;
        strictModeExecutor.execute(() -> {
            synchronized (LumiaWindowsArc.class) {
                if (planOwner != owner || planMode != mode) return;
            }
            boolean acknowledged = setCapturePlanMode("1".equals(cameraId) ? 1 : 0, mode);
            synchronized (LumiaWindowsArc.class) {
                if (planOwner != owner || planMode != mode) return;
                if (!acknowledged) planMode = -1;
                else planSinceUs = System.nanoTime() / 1000;
            }
            Log.i(TAG, "RICH_PLAN_REQUEST camera=" + cameraId + " mode=" + mode + " ok=" + acknowledged);
        });
    }

    public static synchronized void releaseCapturePlan(Object owner) {
        if (planOwner != owner) return;
        planOwner = null;
        planMode = -1;
        planSinceUs = Long.MAX_VALUE;
    }

    public static void queryWindowsFeaturesAsync(java.util.function.IntConsumer result) {
        strictModeExecutor.execute(() -> {
            int features = queryWindowsFeatures();
            timingFlags = (features >>> 8) & 255;
            useSingleLsc = (features & 8) != 0;
            strictRawMatch = (features & (16 | 128)) != 0;
            hwJpegAvailable = (features & 32) != 0;
            arcFaceAvailable = (features & FEATURE_ARC_FACE) != 0;
            richOnAvailable = (features & FEATURE_RICH_ON) != 0;
            result.accept(features);
        });
    }

    public static void queryFrontStrictMatchAsync() {
        strictModeExecutor.execute(() -> {
            int features = queryWindowsFeatures();
            timingFlags = (features >>> 8) & 255;
            if ((features & 128) != 0) strictRawMatch = true;
            arcFaceAvailable = (features & FEATURE_ARC_FACE) != 0;
            richOnAvailable = (features & FEATURE_RICH_ON) != 0;
        });
    }

    private static boolean setCapturePlanMode(int camera, int mode) {
        // ARC v3 reports status 3 if writing succeeded before the worker's first snapshot.
        ByteBuffer reply = bracketing(camera, mode, true);
        return reply != null;
    }

    // The vendor property is readable by the camera service, not by an app UID.
    // ARC reply v6 width bits 0..6. Java reserves bit 0 for output_bytes.
    private static final int ARC_V6_WIDTH_MASK = (1 << 7) - 1;

    private static volatile boolean serviceMissingLogged;

    /** A failed connect means there is no usable talkman-icarosd (not installed, not running or
     *  blocked by SELinux). That is logged apart from a service which answers with an error; either
     *  way the caller keeps the ordinary picture. */
    private static void connect(LocalSocket socket) throws java.io.IOException {
        try {
            socket.connect(new LocalSocketAddress("talkman_arc", LocalSocketAddress.Namespace.ABSTRACT));
        } catch (java.io.IOException e) {
            if (!serviceMissingLogged) Log.w(TAG, "ARC_SERVICE_MISSING " + e);
            serviceMissingLogged = true;
            throw e;
        }
        serviceMissingLogged = false;
    }

    // NOT 1:1 with Windows. The asynchronous open probe may still be pending at restore.
    private static volatile int stillFeatures = -1;
    private static volatile boolean proProbed;

    public static boolean winPro() {
        if (!"talkman".equals(Build.DEVICE)) return false;
        int bits = stillFeatures;
        if (bits < 0 && !proProbed) { // called on the UI thread: at most one wait per process
            proProbed = true;
            bits = queryWindowsFeatures();
        }
        return bits >= 0 && (bits & (1 << 19)) != 0;
    }

    static boolean winExif() {
        int bits = stillFeatures;
        return bits >= 0 && (bits & (1 << 18)) != 0;
    }

    private static int queryWindowsFeatures() {
        return queryWindowsFeatures(0);
    }

    private static int queryWindowsFeatures(int failure) {
        try (LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_SEQPACKET)) {
            connect(socket);
            socket.setSoTimeout(250);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            ByteBuffer q = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            q.putInt(0x43524154).putInt(6).putInt(0).putInt(0).putInt(seq);
            socket.getOutputStream().write(q.array());
            byte[] reply = new byte[32];
            if (socket.getInputStream().read(reply) != 32) return failure;
            ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
            if (r.getInt(0) != 0x43524154 || r.getInt(4) != 6 || r.getInt(8) != seq
                    || r.getInt(12) != 0) return failure;
            stillFeatures = (r.getInt(24) & 0x1c00) << 8;
            // Width was reserved in v6. Legacy daemons return zero there.
            return (r.getInt(16) == 1 ? 1 : 0) | ((r.getInt(20) & ARC_V6_WIDTH_MASK) << 1)
                    | ((r.getInt(24) & 255) << 8)
                    | ((r.getInt(24) & 0xf00) << 8);
        } catch (Exception e) {
            return failure;
        }
    }

    public static boolean hdrSelector() { return flag("persist.debug.lumia.hdrsel"); }
    public static boolean lowLightFusion() { return flag("persist.debug.lumia.llf"); }

    public static final class CapturePlan {
        public final int mode;
        public final BracketFrame[] frames;

        CapturePlan(int mode, BracketFrame[] frames) { this.mode = mode; this.frames = frames; }
    }

    public static CapturePlan capturePlan(Object owner, int camera, int requested) {
        long sinceUs;
        synchronized (LumiaWindowsArc.class) {
            if (planOwner != owner || planMode != requested || planSinceUs == Long.MAX_VALUE) return null;
            sinceUs = planSinceUs;
        }
        ByteBuffer b = bracketing(camera, 0xff);
        synchronized (LumiaWindowsArc.class) {
            if (planOwner != owner || planMode != requested || planSinceUs != sinceUs) return null;
        }
        CapturePlan plan = readCapturePlan(b, camera, requested, System.nanoTime() / 1000, sinceUs);
        Log.i(TAG, "RICH_PLAN camera=" + camera + " requested=" + requested
                + " sourceFrame=" + (b != null && b.limit() >= LIVE_HEADER ? b.getInt(12) : -1)
                + " scene=" + (b != null && b.limit() >= LIVE_HEADER ? b.getInt(20) : -1)
                + " accepted=" + (plan == null ? "none" : plan.mode + " " + java.util.Arrays.toString(plan.frames)));
        return plan;
    }

    static CapturePlan readCapturePlan(ByteBuffer b, int camera, int requested, long nowUs, long sinceUs) {
        int base = LIVE_HEADER + LIVE_BRACKETING + LIVE_PROCEDURE + LIVE_AEC + LIVE_CTX_A;
        if (b == null || b.limit() < base || b.getInt(0) != LumiaBracketPlan.MAGIC
                || b.getInt(4) != LumiaBracketPlan.SNAPSHOT_VERSION || b.getInt(8) != camera
                || b.getInt(16) != requested) return null;
        long published = b.getLong(LumiaBracketPlan.TIME_US);
        if (published < sinceUs || published > nowUs || nowUs - published > 500_000) return null;
        int mode = LumiaBracketPlan.effectiveMode(requested, b.getInt(20));
        int count = b.getInt(LIVE_HEADER + 0x2c);
        if (!((mode == 3 && count == 3) || (mode == 9 && count == 2))
                || b.getInt(LIVE_HEADER + 0x30) == 0 || b.getInt(LIVE_HEADER + 0x10) != 1
                || b.getInt(LIVE_HEADER + 0x28) != 2 || b.getInt(LIVE_HEADER + LIVE_BRACKETING + 8) != mode
                || b.limit() < base + count * 0x58) return null;
        BracketFrame[] frames = new BracketFrame[count];
        for (int i = 0; i < count; i++) {
            int entry = base + i * 0x58;
            long us = Integer.toUnsignedLong(b.getInt(entry + 4));
            int factoryIso = b.getInt(entry + 0x3c);
            float ev = b.getFloat(entry + 0x40);
            if (b.getInt(entry) != 0x5e8740 || us < 1 || us > 1_000_000
                    || factoryIso < 1 || factoryIso > 32767 || !Float.isFinite(ev)
                    || b.getInt(entry + 0x24) != 0) return null;
            frames[i] = new BracketFrame(us * 1000, Math.round(factoryIso * 50f / FACTORY_BASE_ISO[camera]), ev);
        }
        return new CapturePlan(mode, frames);
    }

    /** B04 measurement, only with re16.shottime=1: the Windows 3A scene decision at every still,
     *  also when no plan is asked for (flash on or auto, Rich Capture off). Query only, off the
     *  capture thread; the iso and exposure are the preview's at the press. */
    public static void logScene(String cameraId, String flash, int iso, long exposureNs) {
        if (!timing()) return;
        int camera = "1".equals(cameraId) ? 1 : 0;
        boolean rich = richCaptureActive;
        strictModeExecutor.execute(() -> {
            ByteBuffer b = bracketing(camera, 0xff);
            if (b == null || b.limit() < LIVE_HEADER + 0x34) return;
            Log.i(TAG, "RE16_SCENE camera=" + camera + " mode=" + b.getInt(16) + " scene=" + b.getInt(20)
                    + " state=" + b.getInt(24) + " count=" + b.getInt(LIVE_HEADER + 0x2c)
                    + " age_us=" + (System.nanoTime() / 1000 - b.getLong(LumiaBracketPlan.TIME_US))
                    + " rich=" + rich + " flash=" + flash + " iso=" + iso + " exposure_ns=" + exposureNs);
        });
    }

    /** TMultiframeMode for the Windows 3A (0 Auto, 1 OFF, 2 FnF, 3 HDR); 0xff = query only.
     *  Returns the raw live state or null. Runs off the UI thread. */
    private static ByteBuffer bracketing(int camera, int mode) {
        return bracketing(camera, mode, false);
    }

    private static ByteBuffer bracketing(int camera, int mode, boolean acknowledgementOnly) {
        FileDescriptor fd = null;
        LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_SEQPACKET);
        try {
            fd = Os.memfd_create("lumia-bracketing", 1);
            connect(socket);
            socket.setSoTimeout(acknowledgementOnly ? 250 : 2000);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            ByteBuffer q = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            q.putInt(0x43524154).putInt(3).putInt(camera | (mode << 8)).putInt(0).putInt(seq);
            socket.setFileDescriptorsForSend(new FileDescriptor[]{fd});
            OutputStream os = socket.getOutputStream();
            os.write(q.array());
            os.flush();
            byte[] reply = new byte[32];
            if (socket.getInputStream().read(reply) != 32) return null;
            ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
            if (acknowledgementOnly) {
                int status = r.getInt(12);
                return r.getInt(0) == 0x43524154 && r.getInt(4) == 1 && r.getInt(8) == seq
                        && (status == 0 || status == 3) ? r : null;
            }
            int bytes = r.getInt(16);
            if (r.getInt(0) != 0x43524154 || r.getInt(8) != seq || r.getInt(12) != 0
                    || bytes < LIVE_HEADER || bytes > 8192) return null;
            byte[] data = new byte[bytes];
            int done = 0;
            while (done < bytes) { int n = Os.pread(fd, data, done, bytes - done, done); if (n <= 0) return null; done += n; }
            return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        } catch (Exception e) {
            Log.w(TAG, "BRACKETING_QUERY_FAILED " + e);
            return null;
        } finally {
            try { socket.close(); } catch (Exception ignored) {}
            if (fd != null) try { Os.close(fd); } catch (Exception ignored) {}
        }
    }

    /** Sets the Windows multiframe mode once per change (background thread). */
    public static void requestMultiframeMode(final String cameraId, final int mode) {
        if (requestedMode == mode) return;
        modeRequestedUs = System.nanoTime() / 1000;
        requestedMode = mode;
        new Thread(() -> {
            ByteBuffer b = bracketing(cameraId != null && cameraId.equals("1") ? 1 : 0, mode);
            if (b == null && requestedMode == mode) requestedMode = -1; // retry on the next request
            Log.i(TAG, "BRACKETING_MODE_SET mode=" + mode + " ok=" + (b != null));
        }, "lumia-bracketing").start();
    }

    /** The Windows HDR bracket for this scene: frames in Windows order
     *  (reference, darker, lighter) or null when the plan is not available.
     *  wantMode 3: forced HDR; 0 (automatic) and 10 (Rich Capture on): only when the decision is HDR. */
    private static BracketFrame[] plan(String cameraId, int wantMode) {
        int camera = cameraId != null && cameraId.equals("1") ? 1 : 0;
        ByteBuffer b = bracketing(camera, 0xff);
        if (b == null || b.limit() < LIVE_HEADER + LIVE_BRACKETING + LIVE_PROCEDURE + LIVE_AEC + LIVE_CTX_A + 3 * 0x58) return null;
        int mode = b.getInt(16), state = b.getInt(24), scene = b.getInt(20);
        long nowUs = System.nanoTime() / 1000;
        long ageUs = nowUs - b.getLong(LumiaBracketPlan.TIME_US);
        if (LumiaBracketPlan.richSingle(wantMode, mode, scene)) { Log.i(TAG, "RICH_CAPTURE_DECISION scene=" + scene + " -> single still"); return null; }
        // R14: persist.debug.lumia.autohdr_v2=1 reads the count from CBracketing and checks the series is ready
        // (r14-auto-hdr-re-20261123); off = the 9642 check on procedure+8 (the procedure mode).
        boolean v2 = flag("persist.debug.lumia.autohdr_v2");
        String reject = LumiaBracketPlan.hdrReject(b, wantMode, v2, camera, nowUs, modeRequestedUs);
        if (reject != null || (!v2 && (ageUs < 0 || ageUs > 2000000))) {
            Log.w(TAG, "HDR_PLAN_UNAVAILABLE mode=" + mode + " scene=" + scene + " reason=" + reject + " v2=" + v2
                    + " count=" + b.getInt(LIVE_HEADER + 0x2c) + " proc=" + b.getInt(LIVE_HEADER + LIVE_BRACKETING + 8)
                    + " state=" + state + " age_us=" + ageUs);
            return null;
        }
        int base = LIVE_HEADER + LIVE_BRACKETING + LIVE_PROCEDURE + LIVE_AEC + LIVE_CTX_A;
        BracketFrame[] plan = new BracketFrame[3];
        for (int i = 0; i < 3; i++) {
            int e = base + i * 0x58;
            if (b.getInt(e) != 0x5e8740) { Log.w(TAG, "HDR_PLAN_UNAVAILABLE entry " + i); return null; }
            long us = b.getInt(e + 4) & 0xffffffffL;
            int factoryIso = b.getInt(e + 0x3c);
            float ev = b.getFloat(e + 0x40);
            if (us <= 0 || factoryIso <= 0) return null;
            plan[i] = new BracketFrame(us * 1000L, Math.round(factoryIso * 50f / FACTORY_BASE_ISO[camera]), ev);
        }
        Log.i(TAG, (wantMode != 3 ? "RICH_CAPTURE_HDR " : "HDR_PLAN_WINDOWS ") + "ref " + plan[0] + " | dark " + plan[1] + " | light " + plan[2] + " state=" + state);
        return plan;
    }

    /** Windows Rich Capture: Standard photo mode runs the Windows 3A in automatic
     *  multiframe mode (0); a still becomes the HDR bracket when the original
     *  decision chose HDR (CBracketing scene 3). */
    public static final String PREF_RICH_CAPTURE = "lumia_rich_capture";
    public static volatile boolean richCaptureActive, autoHdrCapture;
    public static volatile BracketFrame[] pendingAutoPlan;
    public static volatile BracketFrame[] lowLightFrames;
    public static BracketFrame[] takeAutoPlan() { BracketFrame[] p = pendingAutoPlan; pendingAutoPlan = null; return p; }
    public static BracketFrame[] autoHdrPlan(String cameraId) { return plan(cameraId, richMode); }
    public static BracketFrame[] hdrPlan(String cameraId) { return plan(cameraId, 3); }

    /** Fallback HDR bracket when the live Windows CBracketing plan is unavailable.
     *  Measured on the Windows Lumia Camera (21.11.2026, 4 indoor Rich captures, makernote ET x gain of the
     *  three DNGs): -1.652 / +1.200 EV, exposure time only. Outdoors at base gain Windows used +0.800 EV and a
     *  scene-dependent -1.93..-2.33 EV (outputs/windows-ref-session/analysis/R14-hdr-wyniki.md).
     *  (Factory FE9D Nips3A.Bracketing.Hdr range: -1.18..-1.66 EV, +1.0..+1.5 EV.) */
    public static final double HDR_DARK_STOPS = 1.652, HDR_LIGHT_STOPS = 1.200;
    /** Set while the app is in HDR photo mode with Windows processing (bracket EVs). */
    public static volatile boolean hdrActive;

    public static void tagBurst(java.util.List<byte[]> jpegs) {
        synchronized (lock) { if (!jpegs.isEmpty()) burstJpegs.put(jpegs.get(0), packetId()); }
    }

    /** Original Windows MultiFrame_HDR on the RAW bracket of this capture; returns
     *  the JPEG (EXIF of the base frame) or null to keep the app's own HDR. */
    public static byte[] processHdr(Context context, java.util.List<byte[]> jpegs) {
        if (jpegs.size() != 3) return null;
        Long s = burstJpegs.remove(jpegs.get(0));
        if (s == null) return null;
        long start = System.currentTimeMillis();
        long deadline = waitDeadline(8000);
        java.util.List<Packet> list;
        synchronized (lock) {
            list = bursts.get(s);
            while (list == null && waiting(deadline, start, 8000)) {
                try { lock.wait(200); } catch (InterruptedException e) { return null; }
                list = bursts.get(s);
            }
            bursts.remove(s);
        }
        if (list == null || list.size() != 3) {
            if (winFast2() && list != null) for (Packet p : list) close(p);
            Log.w(TAG, "HDR_FALLBACK capture=" + s + " no RAW bracket"); return null;
        }
        for (Packet p : list) if (p.failed || p.fd == null) { for (Packet q : list) close(q); Log.w(TAG, "HDR_FALLBACK capture=" + s + " RAW failed"); return null; }
        // service frame order: reference (base), darker, lighter
        Packet[] ordered = {list.get(1), list.get(0), list.get(2)};
        byte[] base = jpegs.get(1);
        try {
            byte[] r = runBracket(context, base, ordered, 3, "HDR", s, start);
            return r;
        } finally {
            for (Packet q : list) close(q);
        }
    }

    public static void offerLowLightBurst(java.util.List<RawImage> images,
                                          BracketFrame[] plan) {
        long capture;
        synchronized (lock) { capture = packetId(); }
        java.util.List<Packet> packets = new java.util.ArrayList<>(2);
        long previousTimestamp = 0;
        for (int i = 0; i < 2; i++) {
            if (winFast2() && (images.size() != 2 || plan == null || plan.length != 2
                    || plan[i] == null || images.get(i) == null
                    || images.get(i).cameraId == null
                    || !images.get(i).cameraId.equals(images.get(0).cameraId))) {
                for (Packet packet : packets) close(packet);
                packets.clear();
                break;
            }
            RawImage raw = images.get(i);
            long ts = raw.getImage().getTimestamp();
            Long metadataTs = raw.captureResult == null ? null : raw.captureResult.get(CaptureResult.SENSOR_TIMESTAMP);
            if (metadataTs == null || ts != metadataTs || ts <= previousTimestamp) {
                for (Packet packet : packets) close(packet);
                packets.clear();
                break;
            }
            packets.add(makePacket(raw.getImage(), raw.captureResult, raw.cameraId, capture, plan[i].iso));
            previousTimestamp = ts;
        }
        synchronized (lock) {
            if (serial != capture && (!winFast2() || capture < serial - 4)) {
                for (Packet packet : packets) close(packet);
                return;
            }
            putBurst(capture, packets);
            lock.notifyAll();
        }
    }

    static byte[] processLowLight(Context context, java.util.List<byte[]> jpegs) {
        Long capture = burstJpegs.remove(jpegs.get(0));
        if (capture == null) return null;
        long start = System.currentTimeMillis();
        long deadline = waitDeadline(8000);
        java.util.List<Packet> list;
        synchronized (lock) {
            while ((list = bursts.remove(capture)) == null && waiting(deadline, start, 8000)) {
                try { lock.wait(200); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
            }
        }
        if (list == null || list.size() != 2) {
            if (list != null) for (Packet packet : list) close(packet);
            Log.w(TAG, "LLF_FALLBACK capture=" + capture + " no RAW pair");
            return null;
        }
        try {
            for (Packet p : list) {
                if (p.failed || p.fd == null || p.flashFired) {
                    Log.w(TAG, "LLF_FALLBACK capture=" + capture + " invalid RAW");
                    return null;
                }
            }
            return runBracket(context, jpegs.get(0), list.toArray(new Packet[0]), 9, "LLF", capture, start);
        } finally {
            for (Packet p : list) close(p);
        }
    }

    // NOT 1:1 with Windows. A previous single may still occupy the GPU
    // after publishing its native JPEG. Bound peak render memory across modes.
    private static byte[] runBracket(Context context, byte[] base, Packet[] frames,
                                     int mode, String what, long s, long start) {
        if (!winFast2()) return runMulti(context, base, frames, mode, what, s, start);
        mark("bracket_queue");
        synchronized (renderLock) { return runMulti(context, base, frames, mode, what, s, start); }
    }

    private static byte[] runMulti(Context context, byte[] baseJpeg, Packet[] frames, int mode, String what, long s, long start) {
        FileDescriptor out = null;
        Packet ref = frames[0];
        try {
            String fast = arcFastMode();
            long boundsStart = stageStart(fast);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(baseJpeg, 0, baseJpeg.length, o);
            stage(boundsStart, s, what, "bounds");
            boolean rotated = o.outWidth < o.outHeight;
            int jw = rotated ? o.outHeight : o.outWidth, jh = rotated ? o.outWidth : o.outHeight;
            Rect win = window(ref.camera, jw, jh);
            if (win == null) { Log.i(TAG, what + "_FALLBACK capture=" + s + " size " + o.outWidth + "x" + o.outHeight); return null; }
            win = zoomWindow(win, ref.zoom); // Windows HDR/FnF at zoom: same centre crop as single stills
            out = Os.memfd_create("lumia-arc-nv12", 1);
            int outBytes = ref.width * ref.height * 3 / 2;
            boolean artistic = mode == 3 && artisticWanted();
            mark("render_submit");
            int status = callFrames(frames, mode, out, artistic);
            mark("render_return");
            if (winFast2() && (mode == 3 || mode == 9))
                for (Packet frame : frames) close(frame);
            if (status != 0) { Log.w(TAG, what + "_FALLBACK capture=" + s + " service status " + status); return null; }
            ExifInterface source = exifSource(baseJpeg, fast, s, what);
            // FnF contains an ambient reference and the flashed still at index 1.
            int flash = mode == 2 ? frames[1].exifFlash : ref.exifFlash;
            byte[] result = encodeWindow(context, out, ref.width, ref.height, win, jw, jh, 0,
                    baseJpeg, source, rotated ? ref.orientation : 0, flash, fast, s, what, multiExif(ref));
            if (artistic) {
                byte[] art = null;
                try {
                    long size = Os.fstat(out).st_size;
                    if (size == 2L * outBytes) {
                        art = encodeWindow(context, out, ref.width, ref.height, win, jw, jh, outBytes,
                                baseJpeg, source, rotated ? ref.orientation : 0, flash, fast, s, "Artistic", multiExif(ref));
                    } else Log.i(TAG, "HDR_ARTISTIC capture=" + s + " none (service returned Natural only)");
                } catch (Exception e) {
                    Log.w(TAG, "HDR_ARTISTIC_FALLBACK capture=" + s + " Natural only " + e);
                }
                if (art != null) {
                    artisticOf.put(result, art);
                    Log.i(TAG, "HDR_ARTISTIC capture=" + s + " bytes=" + art.length);
                }
            }
            Log.i(TAG, what + "_APPLIED capture=" + s + " camera=" + ref.camera + " frames=" + frames.length + " window=" + win.toShortString()
                    + " bytes=" + result.length + " ms=" + (System.currentTimeMillis() - start));
            return result;
        } catch (Throwable e) {
            Log.w(TAG, what + "_FALLBACK capture=" + s + " " + e);
            return null;
        } finally {
            if (out != null) try { Os.close(out); } catch (Exception ignored) {}
        }
    }

    // Keep multi-frame exposure/flash attribution unchanged. Only the crop and
    // illuminant come from the reference used to construct the output window.
    private static Packet multiExif(Packet ref) {
        if (!winExif()) return null;
        Packet tags = new Packet();
        tags.zoom = ref.zoom;
        tags.captureWb = ref.captureWb;
        return tags;
    }

    private static byte[] encodeWindow(Context context, FileDescriptor out, int width, int height,
                                       Rect win, int tw, int th, long offset, byte[] baseJpeg,
                                       ExifInterface source, int rotation, int flash, String fast,
                                       long capture, String render, Packet singleRaw) throws Exception {
        return encodeWindow(context, out, width, height, win, tw, th, offset, baseJpeg, source,
                rotation, flash, fast, capture, render, singleRaw, false);
    }

    private static byte[] encodeWindow(Context context, FileDescriptor out, int width, int height,
                                       Rect win, int tw, int th, long offset, byte[] baseJpeg,
                                       ExifInterface source, int rotation, int flash, String fast, long capture,
                                       String render, Packet singleRaw, boolean cubicZoom) throws Exception {
        if ("verify2".equals(fast)) {
            byte[] baseline = encodeWindow(context, out, width, height, win, tw, th, offset,
                    baseJpeg, null, rotation, flash, "0", capture, render, singleRaw);
            byte[] candidate;
            try {
                candidate = encodeWindow(context, out, width, height, win, tw, th, offset,
                        baseJpeg, source, rotation, flash, "2", capture, render, singleRaw);
            } catch (Exception e) {
                Log.w(TAG, "ARC_APP_VERIFY capture=" + capture + " render=" + render + " failed", e);
                return baseline;
            }
            boolean same = java.util.Arrays.equals(baseline, candidate);
            Log.i(TAG, "ARC_APP_VERIFY capture=" + capture + " render=" + render
                    + " same=" + same
                    + " old_bytes=" + baseline.length + " new_bytes=" + candidate.length);
            return same ? candidate : baseline;
        }
        // E8: hardware JPEG engine (talkman-hwjpeg via the service) when the service offers it; any problem
        // and the software encoder below runs exactly as before.
        mark("encode_begin");
        byte[] encoded = hwJpegAvailable
                ? hwJpegEncode(out, width, height, win, tw, th, offset, capture, render) : null;
        if (encoded == null) {
            long swStart = SystemClock.elapsedRealtimeNanos();
            encoded = cubicZoom
                    ? softwareJpeg(out, width, height, win, tw, th, offset, fast, capture, render, true)
                    : softwareJpeg(out, width, height, win, tw, th, offset, fast, capture, render);
            Log.i(TAG, "RE16_HWJPEG path=sw capture=" + capture + " render=" + render
                    + " ms=" + (SystemClock.elapsedRealtimeNanos() - swStart) / 1000000
                    + " bytes=" + encoded.length + " window=" + win.width() + "x" + win.height());
        }
        long started = stageStart(fast);
        mark("encode_end");
        mark("exif_begin");
        long exposureNs = singleRaw != null ? singleRaw.exposureNs : 0;
        int sensitivity = singleRaw != null ? singleRaw.sensitivity : 0;
        if (winExif()) sensitivity = LumiaExifIso.round(sensitivity, true);
        if (source != null) {
            try {
                zslExif(source, singleRaw);
                byte[] result = LumiaArcJpeg.writeExif(source, encoded, rotation, flash,
                        exposureNs, sensitivity);
                stage(started, capture, render, "exif_memory");
                mark("exif_end");
                return result;
            } catch (Exception e) {
                Log.w(TAG, "ARC_APP_EXIF_FALLBACK capture=" + capture + " render=" + render, e);
            }
        }
        byte[] result = copyExif(context, baseJpeg, encoded, rotation, flash, exposureNs, sensitivity, singleRaw);
        stage(started, capture, render, "exif_file");
        mark("exif_end");
        return result;
    }

    /** The software encoder: NV12 render -> NV21 -> YuvImage JPEG q95 (+ Bitmap scale when the target differs). */
    private static byte[] softwareJpeg(FileDescriptor out, int width, int height, Rect win, int tw, int th,
                                       long offset, String fast, long capture, String render) throws Exception {
        return softwareJpeg(out, width, height, win, tw, th, offset, fast, capture, render, false);
    }

    private static byte[] softwareJpeg(FileDescriptor out, int width, int height, Rect win, int tw, int th,
                                       long offset, String fast, long capture, String render, boolean cubicZoom) throws Exception {
        long started = stageStart(fast);
        // The packed crops below only feed the bilinear scaler; keep the
        // full-frame path when the cubic zoom was requested and can apply.
        boolean cubic = cubicZoom && LumiaArcCubicScale.eligible(win.width(), win.height(), tw, th);
        // Same full-width samples/stride, without reading the unused vertical rows.
        // Keep this separate experiment in the ordinary rear software fast path.
        if (!cubic && "2".equals(fast) && "ARC".equals(render) &&
                flag("persist.debug.lumia.arc_pack_vertical") && width == 5344 && height == 3744 &&
                LumiaArcVerticalCrop.eligible(width,height,win.left,win.top,win.width(),win.height(),offset)) {
            try {
                // The old full-frame read requires the complete service output.
                // eligible() already establishes checked long end arithmetic.
                long fullBytes = (long)width * height * 3 / 2;
                if (Os.fstat(out).st_size < offset + fullBytes)
                    throw new IllegalStateException("short NV12");
                byte[] packed = LumiaArcVerticalCrop.read(
                        (dst, at, count, position) -> Os.pread(out, dst, at, count, position),
                        width,height,win.left,win.top,win.width(),win.height(),offset);
                stage(started, capture, render, "pread_crop");
                started = stageStart(fast);
                LumiaArcJpeg.swapCrop(packed, width, win.height(), 0, 0, width, win.height());
                stage(started, capture, render, "uv_swap");
                YuvImage yuv = new YuvImage(packed, ImageFormat.NV21, width, win.height(), null);
                return jpegFor(yuv, new Rect(0,0,width,win.height()), tw, th, fast, capture, render);
            } catch (Exception e) {
                Log.w(TAG, "ARC_APP_CROP_PACK_FALLBACK capture=" + capture + " render=" + render, e);
                started = stageStart(fast);
            }
        }
        // Independent horizontal rectangle experiment; the vertical fast path
        // above and the original full-frame read below keep their own behavior.
        if (!cubic && "2".equals(fast) && "ARC".equals(render) &&
                flag("persist.debug.lumia.arc_pack_rect") && width == 5344 && height == 3744 &&
                LumiaArcRectCrop.eligible(width,height,win.left,win.top,win.width(),win.height(),offset)) {
            try {
                long fullBytes = (long)width * height * 3 / 2;
                if (Os.fstat(out).st_size < offset + fullBytes)
                    throw new IllegalStateException("short NV12");
                byte[] packed = LumiaArcRectCrop.read(
                        (dst, at, count, position) -> Os.pread(out, dst, at, count, position),
                        width,height,win.left,win.top,win.width(),win.height(),offset);
                stage(started, capture, render, "pread_rect");
                started = stageStart(fast);
                int cropWidth = win.width(), cropHeight = win.height();
                LumiaArcJpeg.swapCrop(packed, cropWidth, cropHeight, 0, 0, cropWidth, cropHeight);
                stage(started, capture, render, "uv_swap");
                YuvImage yuv = new YuvImage(packed, ImageFormat.NV21, cropWidth, cropHeight, null);
                return jpegFor(yuv, new Rect(0,0,cropWidth,cropHeight), tw, th, fast, capture, render);
            } catch (Exception e) {
                Log.w(TAG, "ARC_APP_RECT_PACK_FALLBACK capture=" + capture + " render=" + render, e);
                started = stageStart(fast);
            }
        }
        int outBytes = width * height * 3 / 2;
        byte[] nv = new byte[outBytes];
        int done = 0;
        while (done < outBytes) {
            int n = Os.pread(out, nv, done, outBytes - done, offset + done);
            if (n <= 0) throw new IllegalStateException("short NV12");
            done += n;
        }
        stage(started, capture, render, "pread");
        started = stageStart(fast);
        // YuvImage rounds NV21 crops to even coordinates. Share its input
        // samples only when the requested crop is already within that ABI.
        boolean evenCrop = ((width | height | win.left | win.top | win.width() | win.height()) & 1) == 0;
        if ("2".equals(fast) && evenCrop && win.left >= 0 && win.top >= 0
                && win.right <= width && win.bottom <= height) {
            LumiaArcJpeg.swapCrop(nv, width, height, win.left, win.top, win.width(), win.height());
        } else {
            for (int i = width * height; i + 1 < outBytes; i += 2) { byte t = nv[i]; nv[i] = nv[i + 1]; nv[i + 1] = t; }
        }
        stage(started, capture, render, "uv_swap");
        YuvImage yuv = new YuvImage(nv, ImageFormat.NV21, width, height, null);
        if (cubicZoom) return jpegFor(yuv, win, tw, th, fast, capture, render, true);
        return jpegFor(yuv, win, tw, th, fast, capture, render);
    }

    /** E8 protocol v8 (talkman_hwjpeg_protocol.h): the window (zoom crop) is copied to the JPEG engine, which also
     *  scales it to the target size (tw x th). Accepted: even geometry inside the frame, both axes scaled the same
     *  direction, ratio 1/4 .. 4 (same limits as hwj_check_params in the service, which checks again). Anything
     *  else keeps the software scaler. */
    static boolean hwJpegGeometryOk(int width, int height, int left, int top, int w, int h,
                                    int tw, int th, long offset) {
        if (!(w >= 64 && h >= 64 && tw >= 64 && th >= 64
                && ((width | height | left | top | w | h | tw | th) & 1) == 0
                && left >= 0 && top >= 0 && left + w <= width && top + h <= height
                && width <= 8192 && height <= 8192 && offset >= 0 && offset <= Integer.MAX_VALUE
                && (long) tw * th <= 24L * 1024 * 1024)) return false;
        if (w == tw && h == th) return true;
        boolean down = w >= tw && h >= th, up = w <= tw && h <= th;
        return (down || up) && w <= 4L * tw && tw <= 4L * w && h <= 4L * th && th <= 4L * h;
    }

    /** struct talkman_hwjpeg_params version 2 (56 bytes, little endian). */
    static byte[] hwJpegParams(int width, int height, int offset, int left, int top, int w, int h,
                               int tw, int th, int quality) {
        ByteBuffer b = ByteBuffer.allocate(56).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x504a5748).putInt(2).putInt(width).putInt(height).putInt(offset)
                .putInt(left).putInt(top).putInt(w).putInt(h)
                .putInt(quality).putInt(0).putInt(tw).putInt(th).putInt(0);
        return b.array();
    }

    private static final int HW_JPEG_TIMEOUT_MS = 7000; // the service stops its helper after 5 s

    /** E8: JPEG of the window from the hardware encoder (protocol v8), or null = use the software encoder. */
    private static byte[] hwJpegEncode(FileDescriptor nv12, int width, int height, Rect win, int tw, int th,
                                       long offset, long capture, String render) {
        if (!hwJpegGeometryOk(width, height, win.left, win.top, win.width(), win.height(), tw, th, offset)) {
            Log.i(TAG, "RE16_HWJPEG_FALLBACK capture=" + capture + " render=" + render
                    + " reason=geometry-or-scale-range window=" + win.toShortString() + " target=" + tw + "x" + th);
            return null;
        }
        long t0 = SystemClock.elapsedRealtimeNanos();
        FileDescriptor jpg = null, prm = null;
        LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_SEQPACKET);
        try {
            jpg = Os.memfd_create("lumia-arc-jpeg", 1);
            prm = Os.memfd_create("lumia-arc-jpegp", 1);
            writeFully(prm, hwJpegParams(width, height, (int) offset, win.left, win.top, win.width(), win.height(), tw, th, 95), 0);
            connect(socket);
            socket.setSoTimeout(HW_JPEG_TIMEOUT_MS);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            ByteBuffer q = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            q.putInt(0x43524154).putInt(8).putInt(0).putInt(0).putInt(seq);
            socket.setFileDescriptorsForSend(new FileDescriptor[]{nv12, jpg, prm});
            OutputStream os = socket.getOutputStream();
            os.write(q.array());
            os.flush();
            byte[] reply = new byte[32];
            int n = socket.getInputStream().read(reply);
            if (n != 32) throw new IllegalStateException("reply " + n);
            ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
            int status = r.getInt(12), bytes = r.getInt(16), serviceMs = r.getInt(28);
            if (r.getInt(0) != 0x43524154 || r.getInt(4) != 8 || r.getInt(8) != seq)
                throw new IllegalStateException("reply header");
            if (status != 0) throw new IllegalStateException("service status " + status);
            if (bytes < 4 || bytes > width * height * 3 / 2 + 65536 || r.getInt(20) != tw || r.getInt(24) != th)
                throw new IllegalStateException("reply size " + bytes + " " + r.getInt(20) + "x" + r.getInt(24));
            byte[] jpeg = new byte[bytes];
            int done = 0;
            while (done < bytes) {
                int got = Os.pread(jpg, jpeg, done, bytes - done, done);
                if (got <= 0) throw new IllegalStateException("short JPEG");
                done += got;
            }
            if ((jpeg[0] & 0xff) != 0xff || (jpeg[1] & 0xff) != 0xd8
                    || (jpeg[bytes - 2] & 0xff) != 0xff || (jpeg[bytes - 1] & 0xff) != 0xd9)
                throw new IllegalStateException("not a JPEG");
            Log.i(TAG, "RE16_HWJPEG path=hw capture=" + capture + " render=" + render
                    + " ms=" + (SystemClock.elapsedRealtimeNanos() - t0) / 1000000
                    + " service_ms=" + serviceMs + " bytes=" + bytes + " window=" + win.width() + "x" + win.height()
                    + " target=" + tw + "x" + th + (win.width() == tw && win.height() == th ? "" : " scaled=1"));
            return jpeg;
        } catch (Throwable e) {
            Log.w(TAG, "RE16_HWJPEG_FALLBACK capture=" + capture + " render=" + render + " " + e);
            return null;
        } finally {
            try { socket.close(); } catch (Exception ignored) {}
            if (jpg != null) try { Os.close(jpg); } catch (Exception ignored) {}
            if (prm != null) try { Os.close(prm); } catch (Exception ignored) {}
        }
    }

    private static String arcFastMode() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return (String) sp.getMethod("get", String.class, String.class)
                    .invoke(null, "persist.camera.talkman.arcfast", "0");
        } catch (Exception e) {
            return "0";
        }
    }

    private static long stageStart(String mode) {
        return "trace".equals(mode) || "2".equals(mode) || "verify2".equals(mode) ? SystemClock.elapsedRealtimeNanos() : 0;
    }

    private static void stage(long start, long capture, String render, String stage) {
        if (start != 0) Log.i(TAG, "ARC_APP_STAGE capture=" + capture + " render=" + render
                + " stage=" + stage + " wall_us=" + (SystemClock.elapsedRealtimeNanos() - start) / 1000);
    }

    private static ExifInterface exifSource(byte[] base, String fast, long capture, String render) {
        // NOT 1:1 with Windows. Reuse the in-memory EXIF serializer only.
        // Keep all crop, chroma and JPEG decisions on their original paths.
        if (!"2".equals(fast) && !"verify2".equals(fast)
                && !(winFast2() && "ARC".equals(render))) return null;
        long started = stageStart(fast);
        try {
            return new ExifInterface(new ByteArrayInputStream(base));
        } catch (Exception e) {
            Log.w(TAG, "ARC_APP_EXIF_FALLBACK capture=" + capture + " render=" + render, e);
            return null;
        } finally {
            stage(started, capture, render, "exif_source");
        }
    }

    /** R14 Artistic rendering (Windows .nar ArtisticHDR): second original HDR run with Config[Artistic].
     *  Off unless persist.debug.lumia.hdr_artistic=1. */
    static boolean artisticWanted() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return "1".equals(sp.getMethod("get", String.class, String.class).invoke(null, "persist.debug.lumia.hdr_artistic", "0"));
        } catch (Throwable e) { return false; }
    }
    private static final java.util.Map<byte[], byte[]> artisticOf = java.util.Collections.synchronizedMap(new java.util.IdentityHashMap<>());
    /** Artistic JPEG rendered with this HDR result, or null. */
    public static byte[] takeArtistic(byte[] hdr) { return hdr == null ? null : artisticOf.remove(hdr); }

    public static boolean flag(String name) {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return "1".equals(sp.getMethod("get", String.class, String.class).invoke(null, name, "0"));
        } catch (Throwable e) { return false; }
    }

    // NOT 1:1 with Windows. Keep Image buffer state intact. Skip padding
    // without copying every row through a separate Java byte array.
    private static void writePlane(FileDescriptor fd, ByteBuffer src, int stride,
                                   int rowBytes, int rows) throws Exception {
        ByteBuffer view = src.duplicate();
        if ((long)(rows - 1) * stride + rowBytes > view.limit())
            throw new java.io.IOException("short RAW plane");
        if (stride == rowBytes) { rowBytes *= rows; rows = 1; }
        long offset = 56;
        for (int y = 0; y < rows; y++) {
            view.limit(y * stride + rowBytes).position(y * stride);
            while (view.hasRemaining()) {
                int n = Os.pwrite(fd, view, offset);
                if (n <= 0) throw new java.io.IOException("short RAW write");
                offset += n;
            }
        }
    }

    // Both files are private to this operation. Restore output position
    // even on a partial send so the old positional copy can restart at 56.
    private static boolean copyRows(FileDescriptor out, FileDescriptor in, long from,
                                    long bytes) throws Exception {
        android.system.Int64Ref offset = new android.system.Int64Ref(from);
        try {
            Os.lseek(out, 56, android.system.OsConstants.SEEK_SET);
            while (bytes > 0) {
                long n = Os.sendfile(out, in, offset, bytes);
                if (n <= 0) return false;
                bytes -= n;
            }
            return true;
        } catch (android.system.ErrnoException unsupported) {
            return false;
        } finally {
            Os.lseek(out, 0, android.system.OsConstants.SEEK_SET);
        }
    }

    /** Copy of a RAW packet with only rows [top, top+rows): the 16:9 still window that Windows ARC gets. */
    private static Packet cropPacket(Packet p, int top, int rows) throws Exception {
        int rowBytes = p.width * 2;
        byte[] hd = new byte[56];
        int got = 0; while (got < 56) { int n = Os.pread(p.fd, hd, got, 56 - got, got); if (n <= 0) throw new IllegalStateException("header"); got += n; }
        ByteBuffer h = ByteBuffer.wrap(hd).order(ByteOrder.LITTLE_ENDIAN);
        h.putInt(12, rows).putInt(36, rowBytes * rows);
        Packet c = new Packet();
        boolean complete = false;
        try {
            c.fd = rawFile("lumia-arc-raw169");
            c.bytes = 56 + rowBytes * rows;
            Os.ftruncate(c.fd, c.bytes);
            writeFully(c.fd, hd, 0);
            boolean copied = winFast2() && copyRows(c.fd, p.fd, 56L + (long)top * rowBytes,
                    (long)rows * rowBytes);
            byte[] buf = copied ? null : new byte[rowBytes * 64];
            for (int y = 0; !copied && y < rows; y += 64) {
                int n = Math.min(64, rows - y) * rowBytes, done = 0;
                long from = 56L + (long) (top + y) * rowBytes;
                while (done < n) { int r = Os.pread(p.fd, buf, done, n - done, from + done); if (r <= 0) throw new IllegalStateException("short RAW"); done += r; }
                int w = 0;
                while (w < n) {
                    int r = Os.pwrite(c.fd, buf, w, n - w, 56L + (long)y * rowBytes + w);
                    if (r <= 0 && winFast2()) throw new java.io.IOException("short RAW crop");
                    w += r;
                }
            }
            c.camera = p.camera; c.width = p.width; c.height = rows; c.orientation = p.orientation; c.zoom = p.zoom; c.flashFired = p.flashFired;
            c.rawNs = p.rawNs; c.face = LumiaFaceHint.crop(p.face, p.height, top, rows);
            complete = true;
            return c;
        } finally {
            if (!complete) close(c);
        }
    }

    /** W13 (W12 review 3): with rawfd the worker seals the packet memfd during the
     *  first job and the service cannot write into it again, so a retry gets an
     *  unsealed copy of the same packet. */
    private static Packet retryPacket(Packet p) throws Exception {
        Packet c = cropPacket(p, 0, p.height);
        c.lensShading = p.lensShading;
        c.zslFrame = p.zslFrame;
        return c;
    }

    /** Faces reach the hint only when the service asks for them and the app's face detection is on
     *  (off by default): without it Camera2 reports none. */
    public static void offerPreviewFaces(String cameraId, CaptureResult result) {
        if (!arcFaceAvailable) return;
        Rect a = activeArray;
        Long ns = result.get(CaptureResult.SENSOR_TIMESTAMP);
        int[][] faces = facesOf(result);
        if (a == null || ns == null || faces == null) return;
        faceHints["1".equals(cameraId) ? 1 : 0].record(ns,
                LumiaFaceHint.unzoom(faces, a.width(), a.height(), zoomRatioOf(result)), a.width(), a.height());
    }

    /** The faces of one result, or null when it was taken without face detection. */
    private static int[][] facesOf(CaptureResult result) {
        Integer mode = result.get(CaptureResult.STATISTICS_FACE_DETECT_MODE);
        if (mode == null || mode == CaptureResult.STATISTICS_FACE_DETECT_MODE_OFF) return null;
        android.hardware.camera2.params.Face[] faces = result.get(CaptureResult.STATISTICS_FACES);
        if (faces == null) return null;
        int[][] rects = new int[faces.length][];
        for (int i = 0; i < faces.length; i++) {
            Rect b = faces[i].getBounds();
            rects[i] = new int[]{b.left, b.top, b.right, b.bottom};
        }
        return rects;
    }

    private static float zoomRatioOf(CaptureResult result) {
        if (Build.VERSION.SDK_INT < 30) return 1f;
        Float ratio = result.get(CaptureResult.CONTROL_ZOOM_RATIO);
        return ratio == null ? 1f : ratio;
    }

    /** Main face of the RAW frame of this result, else of the nearest preview frame. */
    private static float[] faceOf(CaptureResult result, int camera, int width, int height, long ns) {
        try {
            Rect a = activeArray;
            // the RAW frame and the active array must be the same pixels
            if (camera < 0 || camera > 1 || a == null || a.width() != width || a.height() != height) return null;
            int[][] faces = facesOf(result);
            boolean own = faces != null && faces.length > 0;
            float[] box = own ? faceHints[camera].mainFace(
                    LumiaFaceHint.unzoom(faces, width, height, zoomRatioOf(result)), width, height)
                    : faceHints[camera].near(ns);
            if (box != null)
                Log.i(TAG, "RE16_ARCFACE camera=" + camera + " source=" + (own ? "raw-frame" : "preview (NOT 1:1)")
                        + " box=" + java.util.Arrays.toString(box));
            return box;
        } catch (Exception e) {
            Log.w(TAG, "RE16_ARCFACE_UNAVAILABLE " + e);
            return null;
        }
    }

    /** A connected socket for one render request of ref, after its face hint (protocol v11) if it
     *  has one. A failed hint never fails the render: it goes on a new connection without it. */
    private static LocalSocket renderSocket(Packet ref) throws java.io.IOException {
        LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_SEQPACKET);
        boolean ready = false;
        try {
            connect(socket);
            if (arcFaceAvailable && ref.face != null && !sendFace(socket, ref)) {
                socket.close();
                socket = new LocalSocket(LocalSocket.SOCKET_SEQPACKET);
                connect(socket);
            }
            ready = true;
            return socket;
        } finally {
            if (!ready) socket.close();
        }
    }

    private static boolean sendFace(LocalSocket socket, Packet p) {
        FileDescriptor fd = null;
        try {
            fd = Os.memfd_create("lumia-arc-face", 1);
            writeFully(fd, LumiaFaceHint.payload(p.camera, p.rawNs, p.face), 0);
            socket.setSoTimeout(250);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            socket.setFileDescriptorsForSend(new FileDescriptor[]{fd});
            OutputStream os = socket.getOutputStream();
            os.write(LumiaFaceHint.request(p.camera, seq));
            os.flush();
            byte[] reply = new byte[32];
            boolean ok = LumiaFaceHint.accepted(reply, socket.getInputStream().read(reply), seq);
            if (!ok) Log.w(TAG, "RE16_ARCFACE_REFUSED camera=" + p.camera);
            return ok;
        } catch (Exception e) {
            Log.w(TAG, "RE16_ARCFACE_FAILED " + e);
            return false;
        } finally {
            if (fd != null) try { Os.close(fd); } catch (Exception ignored) {}
        }
    }

    /** Protocol v4: single still with the Windows zoom done by the original ARC scaler; output w x h NV12. */
    private static int callZoom(Packet p, FileDescriptor out, float zoom, int w, int h) throws Exception {
        FileDescriptor prm = Os.memfd_create("lumia-arc-zoom", 1);
        LocalSocket socket = null;
        try {
            ByteBuffer z = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
            z.putFloat(zoom).putInt(w).putInt(h).putInt(0);
            writeFully(prm, z.array(), 0);
            socket = renderSocket(p);
            socket.setSoTimeout(90000);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            ByteBuffer q = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            q.putInt(0x43524154).putInt(4).putInt(p.camera).putInt(p.bytes).putInt(seq);
            socket.setFileDescriptorsForSend(new FileDescriptor[]{p.fd, out, prm});
            OutputStream os = socket.getOutputStream();
            os.write(q.array());
            os.flush();
            byte[] reply = new byte[32];
            int n = socket.getInputStream().read(reply);
            if (n != 32) return -1;
            ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
            if (r.getInt(0) != 0x43524154 || r.getInt(8) != seq) return -2;
            int status = r.getInt(12);
            if (status == 0 && (r.getInt(16) != w * h * 3 / 2 || r.getInt(20) != w || r.getInt(24) != h)) return -3;
            return status;
        } finally {
            if (socket != null) socket.close();
            try { Os.close(prm); } catch (Exception ignored) {}
        }
    }

    /** Multi-frame request (protocol v2): camera|mode<<8|count<<16, count packets + output. */
    private static int callFrames(Packet[] frames, int mode, FileDescriptor out, boolean artistic) throws Exception {
        LocalSocket socket = renderSocket(frames[0]); // the service matches the hint to this frame
        try {
            socket.setSoTimeout(300000);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            Packet ref = frames[0];
            ByteBuffer q = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            q.putInt(0x43524154).putInt(2).putInt(ref.camera | (mode << 8) | (frames.length << 16) | (artistic ? 1 << 24 : 0)).putInt(ref.bytes).putInt(seq);
            FileDescriptor[] fds = new FileDescriptor[frames.length + 1];
            for (int i = 0; i < frames.length; i++) fds[i] = frames[i].fd;
            fds[frames.length] = out;
            socket.setFileDescriptorsForSend(fds);
            OutputStream os = socket.getOutputStream();
            os.write(q.array());
            os.flush();
            byte[] reply = new byte[32];
            int n = socket.getInputStream().read(reply);
            if (n != 32) return -1;
            ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
            if (r.getInt(0) != 0x43524154 || r.getInt(8) != seq) return -2;
            int status = r.getInt(12);
            int one = ref.width * ref.height * 3 / 2;
            if (status == 0 && r.getInt(16) != one && !(artistic && r.getInt(16) == 2 * one)) return -3;
            return status;
        } finally {
            socket.close();
        }
    }

    /** Packet word 8: ISO in bits 0..15 plus the exposure compensation for the Windows ARC setting
     *  "Settings.EvShift" (R09: Windows passes EV to ARC, which changes the gamma/contrast curve):
     *  bits 16..23 = EV in 1/6 steps (signed), bits 24..31 = 0xE5 marker. EV 0 keeps the plain ISO. */
    static int isoWithEv(int iso, CaptureResult result) {
        if (iso <= 0 || iso > 0xffff) return iso;
        int sixths = 0;
        Integer idx = result.get(CaptureResult.CONTROL_AE_EXPOSURE_COMPENSATION);
        if (idx != null && idx != 0 && evShiftService()) sixths = Math.round(idx * aeStepSixths);
        // R10: Windows passes the WB preset to ARC as "Settings.AwbMode" (ARC recomputes AWB for the still);
        // bits 12..15, only with a service that decodes them (persist.debug.lumia.arc_awbmode=1, icarosd r10)
        int awb = -1;
        Integer mode = result.get(CaptureResult.CONTROL_AWB_MODE);
        if (mode != null && flag("persist.debug.lumia.arc_awbmode")) awb = LumiaArcWord.windowsAwbMode(mode);
        return LumiaArcWord.pack(iso, sixths, awb);
    }
    /** The marker is sent only when the installed ARC service masks the ISO word (talkman-icarosd r09 and later);
     *  the installer sets persist.debug.lumia.arc_evshift=1 together with that service. An older service would read
     *  the packed word as a huge ISO. */
    static boolean evShiftService() {
        try {
            Class<?> sp = Class.forName("android.os.SystemProperties");
            return "1".equals(sp.getMethod("get", String.class, String.class).invoke(null, "persist.debug.lumia.arc_evshift", "0"));
        } catch (Throwable e) { return false; }
    }
    /** EV per compensation index, in 1/6 EV (the HAL advertises a 1/6 step); set by CameraController2. */
    public static volatile float aeStepSixths = 1f;
    /** SENSOR_INFO_ACTIVE_ARRAY_SIZE of the open camera; set by CameraController2. */
    public static volatile Rect activeArray;

    /** Digital zoom of a capture: CONTROL_ZOOM_RATIO (API 30) or the crop region against the full sensor. */
    private static float zoomOf(CaptureResult result, int w, int h) {
        float z = 1f;
        if (Build.VERSION.SDK_INT >= 30) {
            Float r = result.get(CaptureResult.CONTROL_ZOOM_RATIO);
            if (r != null && r > z) z = r;
        }
        Rect c = result.get(CaptureResult.SCALER_CROP_REGION);
        Rect a = activeArray; // the crop region is in active-array coordinates, not RAW pixels
        int aw = a != null && a.width() > 0 ? a.width() : w, ah = a != null && a.height() > 0 ? a.height() : h;
        if (c != null && c.width() > 0 && c.height() > 0) z = Math.max(z, Math.min((float) aw / c.width(), (float) ah / c.height()));
        // Windows crops already at 1.01x (makernote CropRect 5278x2970), so only rounding noise is ignored
        return z <= 1.005f ? 1f : Math.min(z, 8f);
    }

    /** Windows zoom (R17, measured on the Windows Lumia Camera 21.11.2026, makernote Scaler.Output.CropRect):
     *  the centre of the still window divided by the zoom factor, then scaled to the output size
     *  (8 MP 3840x2160 or 16 MP 5344x3008). Coordinates even for the NV21 encoder. */
    static Rect zoomWindow(Rect win, float zoom) {
        if (zoom <= 1.005f) return win;
        int w = Math.round(win.width() / zoom) & ~1, h = Math.round(win.height() / zoom) & ~1;
        int x = (win.left + (win.width() - w) / 2) & ~1, y = (win.top + (win.height() - h) / 2) & ~1;
        return new Rect(x, y, x + w, y + h);
    }

    /** Windows still window (full-resolution sensor coordinates) for a JPEG with
     *  this aspect ratio (0.5% tolerance), or null (keep native). Smaller JPEG
     *  sizes are scaled from the window. */
    private static Rect window(int camera, int w, int h) {
        double a = (double) w / h;
        boolean r43 = Math.abs(a / (4.0 / 3.0) - 1) < 0.005, r169 = Math.abs(a / (16.0 / 9.0) - 1) < 0.005;
        if (camera == 0 && r43) return new Rect(176, 0, 176 + 4992, 3744);
        if (camera == 0 && r169) return new Rect(0, 368, 5344, 368 + 3008);
        if (camera == 1 && r43) return new Rect(0, 0, 2592, 1944);
        if (camera == 1 && r169) return new Rect(0, 242, 2592, 242 + 1458);
        return null;
    }

    // Initial capacity only: ByteArrayOutputStream still grows as needed.
    private static int jpegInitialCapacity(int width, int height) {
        return (int) Math.min(8L << 20, Math.max(64L << 10, (long) width * height / 2));
    }

    private static final class ArcJpegBuffer extends ByteArrayOutputStream {
        ArcJpegBuffer(int capacity) { super(capacity); }

        // Encoding has completed; consume only the live prefix synchronously.
        android.graphics.Bitmap decode() {
            return BitmapFactory.decodeByteArray(buf, 0, count);
        }
    }

    /** JPEG of the window, scaled to the target size when it differs. */
    private static byte[] jpegFor(YuvImage yuv, Rect win, int tw, int th, String fast,
                                  long capture, String render) throws Exception {
        return jpegFor(yuv, win, tw, th, fast, capture, render, false);
    }

    private static byte[] jpegFor(YuvImage yuv, Rect win, int tw, int th, String fast,
                                  long capture, String render, boolean cubicZoom) throws Exception {
        long started = stageStart(fast);
        // C18: like the Windows ARC scaler, resize before the only JPEG encode.
        // NOT 1:1 with Windows: bilinear planes, not the Windows scaler itself.
        if (!cubicZoom && flag("persist.debug.lumia.arc_onejpeg")
                && LumiaArcPlaneScale.eligible(yuv.getWidth(), yuv.getHeight(),
                        win.left, win.top, win.width(), win.height(), tw, th)) {
            try {
                byte[] scaled = LumiaArcPlaneScale.nv21(yuv.getYuvData(), yuv.getWidth(), yuv.getHeight(),
                        win.left, win.top, win.width(), win.height(), tw, th);
                stage(started, capture, render, "plane_scale");
                started = stageStart(fast);
                ByteArrayOutputStream once = new ByteArrayOutputStream(8 << 20);
                if (new YuvImage(scaled, ImageFormat.NV21, tw, th, null)
                        .compressToJpeg(new Rect(0, 0, tw, th), 95, once)) {
                    stage(started, capture, render, "yuv_jpeg_once");
                    return once.toByteArray();
                }
            } catch (Exception | OutOfMemoryError e) {
                Log.w(TAG, "ARC_APP_ONEJPEG_FALLBACK capture=" + capture + " render=" + render, e);
            }
            started = stageStart(fast);
        }
        // Even NV21 crops cannot be rounded by YuvImage into an unscaled window.
        boolean compact = "2".equals(fast) && "ARC".equals(render)
                && ((win.left | win.top | win.width() | win.height()) & 1) == 0
                && (win.width() != tw || win.height() != th);
        ByteArrayOutputStream encoded = compact
                ? new ArcJpegBuffer(jpegInitialCapacity(win.width(), win.height()))
                : new ByteArrayOutputStream(8 << 20);
        if (!yuv.compressToJpeg(win, 95, encoded)) throw new IllegalStateException("encode");
        stage(started, capture, render, "yuv_jpeg");
        if (win.width() == tw && win.height() == th) return encoded.toByteArray();
        started = stageStart(fast);
        android.graphics.Bitmap b;
        if (compact) {
            b = ((ArcJpegBuffer) encoded).decode();
        } else {
            byte[] full = encoded.toByteArray();
            b = BitmapFactory.decodeByteArray(full, 0, full.length);
        }
        android.graphics.Bitmap scaled = cubicZoom ? cubicZoomBitmap(b, tw, th) : null;
        if (scaled == null) scaled = android.graphics.Bitmap.createScaledBitmap(b, tw, th, true);
        b.recycle();
        stage(started, capture, render, "decode_scale");
        started = stageStart(fast);
        ByteArrayOutputStream out = compact
                ? new ByteArrayOutputStream(jpegInitialCapacity(tw, th))
                : new ByteArrayOutputStream(8 << 20);
        try {
            if (!scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out))
                throw new IllegalStateException("encode scaled");
        } finally {
            scaled.recycle();
        }
        stage(started, capture, render, "bitmap_jpeg");
        return out.toByteArray();
    }

    /** Independent quality experiment; original bitmap remains owned by jpegFor. */
    private static android.graphics.Bitmap cubicZoomBitmap(android.graphics.Bitmap src, int tw, int th) {
        if (Build.VERSION.SDK_INT < 26 || src == null || src.getConfig() != android.graphics.Bitmap.Config.ARGB_8888
                || src.hasAlpha() || src.getColorSpace() == null || !src.getColorSpace().isSrgb()
                || !LumiaArcCubicScale.eligible(src.getWidth(), src.getHeight(), tw, th))
            return null;
        android.graphics.Bitmap dst = null;
        boolean done = false;
        try {
            dst = android.graphics.Bitmap.createBitmap(tw, th, android.graphics.Bitmap.Config.ARGB_8888);
            dst.setDensity(src.getDensity());
            dst.setHasAlpha(false);
            final android.graphics.Bitmap target = dst;
            int sw = src.getWidth();
            LumiaArcCubicScale.scale(sw, src.getHeight(), tw, th,
                    (row, pixels) -> src.getPixels(pixels, 0, sw, 0, row, sw, 1),
                    (row, pixels) -> target.setPixels(pixels, 0, tw, 0, row, tw, 1));
            done = true;
            return dst;
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.w(TAG, "ARC_APP_CUBIC_FALLBACK", e);
            return null;
        } finally {
            if (!done && dst != null) dst.recycle();
        }
    }

    /** Called by the background saver for each JPEG; returns the Windows-processed
     *  JPEG or the original. Never runs on the UI thread. */
    private static final Object renderLock = new Object();
    // NOT 1:1 with Windows. A wall clock adjustment must not extend
    // an outstanding RAW, night or HDR wait. Snapshot the clock choice.
    private static long waitDeadline(int timeout) {
        return winFast2() ? SystemClock.elapsedRealtime() + timeout : 0;
    }

    private static boolean waiting(long deadline, long start, int timeout) {
        return deadline == 0 ? System.currentTimeMillis() - start < timeout
                : SystemClock.elapsedRealtime() < deadline;
    }

    public static byte[] process(Context context, byte[] jpeg) {
        mark("render_queue");
        synchronized (renderLock) { return renderOne(context,jpeg); }
    }
    private static byte[] renderOne(Context context, byte[] jpeg) {
        ExactPhoto exact;
        synchronized (lock) { exact = exactJpegs.get(jpeg); }
        Long s = exact != null ? Long.valueOf(exact.logSerial) : jpegs.remove(jpeg);
        if (s == null) return jpeg;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            if (exact != null) discard(jpeg);
            else if (winFast2()) synchronized (lock) { discardRaw(s); }
            Log.w(TAG, "ARC_SKIPPED ui thread"); return jpeg;
        }
        long start = System.currentTimeMillis();
        Packet p;
        Packet nf = null;
        mark("raw_wait_begin");
        synchronized (lock) {
            if (exact != null) {
                final long exactStart = android.os.SystemClock.elapsedRealtime();
                while (exactJpegs.get(jpeg) == exact && exact.packet == null
                        && !exact.identity.cancelled()) {
                    long remaining = 5000L - (android.os.SystemClock.elapsedRealtime() - exactStart);
                    if (remaining <= 0) break;
                    try { lock.wait(Math.min(200L, remaining)); }
                    catch (InterruptedException e) { break; }
                }
                if (exactJpegs.get(jpeg) != exact) return jpeg;
                exactJpegs.remove(jpeg);
                p = exact.packet;
                exact.packet = null;
                exact.identity.cancel();
                nf = null; // No managed still may claim a legacy FnF packet.
            } else {
                p = packets.get(s);
                long deadline = waitDeadline(5000);
                while (p == null && waiting(deadline, start, 5000)) {
                    try { lock.wait(200); } catch (InterruptedException e) {
                        if (winFast2()) discardRaw(s);
                        return jpeg;
                    }
                    p = packets.get(s);
                }
                if (p == null && winFast2()) discardRaw(s);
                else packets.remove(s);
            }
        }
        mark("raw_wait_end");
        if (exact == null) synchronized (lock) { nf = noFlash.remove(s); }
        if (p == null || p.failed || p.fd == null) { close(nf); Log.w(TAG, "ARC_FALLBACK capture=" + s + " no RAW"); return jpeg; }
        if (nf != null) {
            // Dynamic Flash: reference without flash, flash frame at index 1
            try {
                // the controller requests the no-flash frame only when this still fires the
                // flash (flash on, or auto with FLASH_REQUIRED); the HAL does not report FIRED
                boolean flashConfirmed = (!nf.requireFired && !flag("persist.debug.lumia.flash_guard")) || (p.flashFired && !nf.flashFired);
                if (flashConfirmed && !nf.failed && nf.fd != null && nf.camera == p.camera && nf.width == p.width && nf.height == p.height
                        && nf.rawNs > 0 && p.rawNs > 0 && nf.rawNs != p.rawNs
                        && nf.exposureNs > 0 && p.exposureNs > 0
                        && nf.sensitivity > 0 && p.sensitivity > 0) {
                    byte[] r = runMulti(context, jpeg, new Packet[]{nf, p}, 2, "FNF", s, start);
                    if (r != null) { close(p); return r; }
                } else Log.w(TAG, "FNF_FALLBACK capture=" + s
                        + " usableFlashPair=" + flashConfirmed + " stillFired=" + p.flashFired
                        + " referenceFired=" + nf.flashFired);
            } finally {
                close(nf);
            }
        }
        FileDescriptor out = null;
        Packet cropped = null;
        Packet retry = null;
        try {
            String fast = arcFastMode();
            long boundsStart = stageStart(fast);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
            stage(boundsStart, s, "ARC", "bounds");
            boolean rotated = o.outWidth < o.outHeight;
            int jw = rotated ? o.outHeight : o.outWidth, jh = rotated ? o.outWidth : o.outHeight;
            Rect win = window(p.camera, jw, jh);
            if (win == null) { Log.i(TAG, "ARC_FALLBACK capture=" + s + " size " + o.outWidth + "x" + o.outHeight); return jpeg; }
            // R17 (opt-in): ARC gets the 16:9 still window like Windows (5344x3008), and the zoom goes
            // through the original ARC scaler (Arc.Scaler.Config[LowRes]) instead of the app's crop + scale
            Packet src = p;
            boolean windowIn = p.zslFrame == 0 && flag("persist.debug.lumia.arc_window") && p.camera == 0 && p.height == 3744
                    && win.left == 0 && win.top == 368 && win.width() == 5344 && win.height() == 3008;
            if (windowIn) {
                mark("crop_begin");
                cropped = cropPacket(p, 368, 3008);
                src = cropped;
                win = new Rect(0, 0, 5344, 3008);
                mark("crop_end");
            }
            boolean arcZoom = p.zslFrame == 0 && flag("persist.debug.lumia.arc_zoom")
                    && LumiaArcDetail.resize(windowIn, p.zoom, jw, jh);
            out = Os.memfd_create("lumia-arc-nv12", 1);
            mark("render_submit");
            int status = arcZoom ? callZoom(src, out, p.zoom, jw, jh) : call(src, out);
            if (arcZoom && status != 0) {
                Log.w(TAG, "ARC_SCALER_RETRY capture=" + s + " service status " + status);
                arcZoom = false;
                retry = retryPacket(src);
                status = call(retry, out);
            }
            mark("render_return");
            // The service has its own descriptors. Only the packet's
            // metadata is needed while allocating JPEG and EXIF buffers.
            if (winFast2()) {
                close(p);
                close(cropped);
                close(retry);
            }
            int ow = arcZoom ? jw : src.width, oh = arcZoom ? jh : src.height;
            win = arcZoom ? new Rect(0, 0, ow, oh) : zoomWindow(win, p.zoom);
            if (status != 0 && p.zslFrame != 0)
                Log.w(TAG, "RE16_ZSL_APP frame=" + p.zslFrame + " delta_ns=" + p.zslDeltaNs
                        + " reason=service-" + status);
            if (status != 0) { Log.w(TAG, "ARC_FALLBACK capture=" + s + " service status " + status + (windowIn ? " window16x9" : "") + (arcZoom ? " arczoom" : "")); return jpeg; }
            // Separate quality experiment: ordinary rear still only, never a paired,
            // ZSL, service-scaler, cropped-input or byte-equality verification result.
            boolean cubicZoom = nf == null && p.camera == 0 && p.zslFrame == 0 && p.cubicFlashOff && !p.flashFired
                    && !windowIn && retry == null && !arcZoom && p.zoom >= 1.5f && !"verify2".equals(fast)
                    && p.width == 5344 && p.height == 3744
                    && ((win.left | win.top) & 1) == 0 && win.left >= 0 && win.top >= 0
                    && win.right <= ow && win.bottom <= oh
                    && LumiaArcCubicScale.eligible(win.width(), win.height(), jw, jh)
                    && flag("persist.debug.lumia.arc_zoom_bicubic");
            byte[] result = encodeWindow(context, out, ow, oh, win, jw, jh, 0,
                    jpeg, exifSource(jpeg, fast, s, "ARC"), rotated ? p.orientation : 0,
                    p.exifFlash, fast, s, "ARC", p, cubicZoom);
            if (p.zslFrame != 0)
                Log.i(TAG, "RE16_ZSL_APP frame=" + p.zslFrame + " delta_ns=" + p.zslDeltaNs
                        + " capture=" + s + " reason=applied");
            mark("jpeg_arc");
            Log.i(TAG, "ARC_APPLIED capture=" + s + " camera=" + p.camera + " zoom=" + p.zoom + (windowIn ? " input=5344x3008" : "") + (arcZoom ? " arc_scaler=" + ow + "x" + oh : "") + " window=" + win.toShortString()
                    + " bytes=" + result.length + " ms=" + (System.currentTimeMillis() - start));
            return result;
        } catch (Throwable e) {
            Log.w(TAG, "ARC_FALLBACK capture=" + s + " " + e);
            return jpeg;
        } finally {
            close(p);
            if (cropped != null) close(cropped);
            if (retry != null) close(retry);
            if (out != null) try { Os.close(out); } catch (Exception ignored) {}
        }
    }

    /** R19 (opt-in persist.debug.lumia.arc_dng=1, with persist.camera.talkman.arc_dng=1 on the service): the
     *  Windows DNG of this RAW from the original ARC DNG encoder (DNG 1.3, preview IFD0, RAW SubIFD, OpcodeList2,
     *  Make/Model), or null to keep DngCreator. Must run off the UI thread, before the image is closed. */
    public static byte[] windowsDng(Image image, CaptureResult result, String cameraId) {
        if (Looper.myLooper() == Looper.getMainLooper() || image == null || result == null || cameraId == null) return null;
        Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
        if (timestamp == null || timestamp <= 0 || timestamp != image.getTimestamp()) return null;
        long start = System.currentTimeMillis();
        Packet p = makePacket(image, result, cameraId, 0);
        FileDescriptor out = null;
        try {
            if (p.failed || p.fd == null) return null;
            out = Os.memfd_create("lumia-arc-dng", 1);
            int[] size = new int[1];
            int status = callDng(p, out, size);
            if (status != 0 || size[0] < 1024) { Log.w(TAG, "DNG_FALLBACK status " + status + " bytes " + size[0]); return null; }
            byte[] d = new byte[size[0]];
            int done = 0;
            while (done < d.length) {
                int n = Os.pread(out, d, done, d.length - done, done);
                if (n <= 0) throw new IllegalStateException("short DNG");
                done += n;
            }
            if (!((d[0] == 'I' && d[1] == 'I' && d[2] == 42) || (d[0] == 'M' && d[1] == 'M' && d[3] == 42))) { Log.w(TAG, "DNG_FALLBACK not TIFF"); return null; }
            Log.i(TAG, "DNG_APPLIED camera=" + p.camera + " bytes=" + d.length + " ms=" + (System.currentTimeMillis() - start));
            return d;
        } catch (Throwable e) {
            Log.w(TAG, "DNG_FALLBACK " + e);
            return null;
        } finally {
            close(p);
            if (out != null) try { Os.close(out); } catch (Exception ignored) {}
        }
    }

    /** Protocol v5 (talkman_arc_protocol.h): packet + output memfd -> DNG file of reply.output_bytes. */
    private static int callDng(Packet p, FileDescriptor out, int[] size) throws Exception {
        LocalSocket socket = new LocalSocket(LocalSocket.SOCKET_SEQPACKET);
        try {
            connect(socket);
            socket.setSoTimeout(90000);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            ByteBuffer q = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            q.putInt(0x43524154).putInt(5).putInt(p.camera).putInt(p.bytes).putInt(seq);
            socket.setFileDescriptorsForSend(new FileDescriptor[]{p.fd, out});
            OutputStream os = socket.getOutputStream();
            os.write(q.array());
            os.flush();
            byte[] reply = new byte[32];
            int n = socket.getInputStream().read(reply);
            if (n != 32) return -1;
            ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
            if (r.getInt(0) != 0x43524154 || r.getInt(8) != seq) return -2;
            size[0] = r.getInt(16);
            return r.getInt(12);
        } finally {
            socket.close();
        }
    }

    private static int call(Packet p, FileDescriptor out) throws Exception {
        FileDescriptor mesh = null;
        try {
            if (p.zslFrame == 0 && p.lensShading != null) {
                mesh = Os.memfd_create("lumia-arc-lsc", 1);
                ByteBuffer values = ByteBuffer.allocate(p.lensShading.length * 4)
                        .order(ByteOrder.LITTLE_ENDIAN);
                for (float gain : p.lensShading) values.putFloat(gain);
                writeFully(mesh, values.array(), 0);
            }
            int status = call(p, out, mesh);
            // Older service or an option changed after opening the camera.
            return mesh != null && status == 1 ? call(p, out, null) : status;
        } finally {
            if (mesh != null) Os.close(mesh);
        }
    }

    private static int call(Packet p, FileDescriptor out, FileDescriptor mesh) throws Exception {
        try (LocalSocket socket = renderSocket(p)) {
            socket.setSoTimeout(90000);
            int seq;
            synchronized (lock) { seq = ++sequence; }
            ByteBuffer q = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN);
            if (p.zslFrame != 0) seq = p.zslFrame;
            q.putInt(0x43524154).putInt(p.zslFrame != 0 ? 10 : mesh == null ? 1 : 7)
                    .putInt(p.camera).putInt(p.bytes).putInt(seq);
            socket.setFileDescriptorsForSend(mesh == null
                    ? new FileDescriptor[]{p.fd, out} : new FileDescriptor[]{p.fd, out, mesh});
            OutputStream os = socket.getOutputStream();
            os.write(q.array());
            os.flush();
            byte[] reply = new byte[32];
            InputStream is = socket.getInputStream();
            int n = is.read(reply);
            if (n != 32) return -1;
            ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
            int magic = r.getInt(0), rseq = r.getInt(8), status = r.getInt(12), bytes = r.getInt(16);
            if (magic != 0x43524154 || rseq != seq) return -2;
            if (status == 0 && bytes != p.width * p.height * 3 / 2) return -3;
            return status;
        }
    }

    // ET, ISO, APEX and flash are written by LumiaArcJpeg from this same packet.
    private static void zslExif(ExifInterface donor, Packet p) {
        if (p == null) return;
        LumiaArcJpeg.captureTags(donor, winExif(), p.zoom, p.captureWb);
        if (p.zslFrame == 0) return;
        String date = new java.text.SimpleDateFormat("yyyy:MM:dd HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date(p.zslWallMs));
        String sub = String.format(java.util.Locale.US, "%03d", p.zslWallMs % 1000);
        donor.setAttribute(ExifInterface.TAG_DATETIME, date);
        donor.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, date);
        donor.setAttribute(ExifInterface.TAG_DATETIME_DIGITIZED, date);
        donor.setAttribute(ExifInterface.TAG_SUBSEC_TIME, sub);
        donor.setAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, sub);
        donor.setAttribute(ExifInterface.TAG_SUBSEC_TIME_DIGITIZED, sub);
        donor.setAttribute(ExifInterface.TAG_EXPOSURE_BIAS_VALUE, p.zslEv == null ? null
                : Math.round(p.zslEv * aeStepSixths) + "/6");
        donor.setAttribute(ExifInterface.TAG_WHITE_BALANCE, p.captureWb == null ? null
                : p.captureWb == CaptureResult.CONTROL_AWB_MODE_AUTO ? "0" : "1");
    }

    /** All EXIF tags of the original JPEG on the Windows JPEG; orientation set
     *  when the original pixels were rotated by the encoder. */
    private static byte[] copyExif(Context context, byte[] original, byte[] encoded, int rotation,
                                   int flash, long exposureNs, int sensitivity, Packet singleRaw) throws Exception {
        File tmp = File.createTempFile("lumia-arc", ".jpg", context.getCacheDir());
        try {
            try (FileOutputStream f = new FileOutputStream(tmp)) { f.write(encoded); }
            ExifInterface src = new ExifInterface(new ByteArrayInputStream(original));
            ExifInterface dst = new ExifInterface(tmp.getPath());
            zslExif(src, singleRaw);
            LumiaArcJpeg.copyTags(src, dst, rotation, flash, exposureNs, sensitivity);
            dst.saveAttributes();
            long length = tmp.length();
            if (length <= 0 || length > Integer.MAX_VALUE)
                throw new IllegalStateException("invalid EXIF JPEG length");
            byte[] all = new byte[(int) length];
            try (FileInputStream in = new FileInputStream(tmp)) {
                int done = 0;
                while (done < all.length) { int n = in.read(all, done, all.length - done); if (n <= 0) throw new IllegalStateException("short EXIF JPEG"); done += n; }
            }
            return all;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static void writeFully(FileDescriptor fd, byte[] b, long off) throws Exception {
        int done = 0;
        while (done < b.length) {
            int n = Os.pwrite(fd, b, done, b.length - done, off + done);
            if (n <= 0 && winFast2()) throw new java.io.IOException("short ARC write");
            done += n;
        }
    }

    private static void close(Packet p) {
        if (p != null && p.fd != null) {
            try { Os.close(p.fd); } catch (Exception ignored) {}
            p.fd = null;
        }
    }
}
