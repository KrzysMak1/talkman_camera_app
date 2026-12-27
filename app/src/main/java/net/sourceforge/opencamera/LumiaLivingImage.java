// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.view.Surface;

import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Lumia Living Images (R16) as written by the Windows Lumia Camera on this phone:
 *  the viewfinder is H.264-encoded continuously (Constrained Baseline, 30 fps,
 *  ~11 Mbit/s at 1080p) and every photo gets the second before the shutter as
 *  formats/living/living.mp4 plus its first frame as formats/living/living.jpg in an
 *  OPC package appended to the JPEG (LumiaOpcPackage), with XMP
 *  MicrosoftPhoto:ItemSubType Lumia.LivingImage[.Rich][.Disabled] (.Disabled: no motion, LumiaLivingMotion).
 *
 *  The camera stream stays an ordinary preview stream: frames go to a private
 *  SurfaceTexture and are drawn with GLES to both the TextureView and the encoder
 *  input surface. (Giving the camera stream the video-encoder usage would switch
 *  the HAL to video mode: live-snapshot stills and no Windows ARC.) */
public final class LumiaLivingImage {
    private static final String TAG = "LumiaLivingImage";
    public static final String OPTION = "living_images"; // catalogue row: off / auto / on
    /** Set by MyApplicationInterface for the next capture session (standard photo, Camera2, ARC path). */
    public static volatile boolean wanted;
    /** Front camera: Windows stores 21 frames (0.7 s) instead of 30 (1.0 s). Set with {@link #wanted}. */
    public static volatile boolean front;

    private LumiaLivingImage() {}

    public static boolean optionOn(int cameraId) {
        try { return "on".equals(LumiaControls.value(cameraId, OPTION, "on")); }
        catch (Exception e) { return false; }
    }

    // ---------------------------------------------------------------- relay
    private static Relay relay;

    /** Surface for the camera's preview stream, or null to let the camera draw to the view directly. */
    public static synchronized Surface start(SurfaceTexture view, int w, int h) {
        if (!wanted || Build.VERSION.SDK_INT < 28 || view == null || w <= 0 || h <= 0) { stop(); return null; }
        if (relay != null && relay.view == view && relay.w == w && relay.h == h && relay.alive) return relay.cameraSurface;
        stop();
        Relay r = new Relay(view, w, h);
        if (!r.begin()) { r.end(); return null; }
        relay = r;
        Log.i(TAG, "LIVING_RELAY_START " + w + "x" + h);
        return r.cameraSurface;
    }

    public static synchronized void stop() {
        if (relay != null) { relay.end(); relay = null; Log.i(TAG, "LIVING_RELAY_STOP"); }
    }

    private static final class Sample {
        final long ptsUs; final int flags; final byte[] data;
        Sample(long p, int f, byte[] d) { ptsUs = p; flags = f; data = d; }
    }
    private static final class Clip {
        final MediaFormat format; final List<Sample> samples; final int w, h; final byte[] poster; final float motion;
        Clip(MediaFormat f, List<Sample> s, int w, int h, byte[] poster, float motion) { format = f; samples = s; this.w = w; this.h = h; this.poster = poster; this.motion = motion; }
    }

    private static final Object clipLock = new Object();
    private static long serial;
    private static final Map<Long, Long> pendingCuts = new HashMap<>();   // serial -> shutter (camera clock, ns)
    private static final Map<Long, Clip> clips = new HashMap<>();
    private static final Map<byte[], Long> jpegs = Collections.synchronizedMap(new IdentityHashMap<>());

    /** The still is being captured now: keep the second before it. */
    public static void markShutter() {
        Relay r;
        synchronized (LumiaLivingImage.class) { r = relay; }
        synchronized (clipLock) {
            serial++;
            if (r == null || !r.alive || r.clockOffsetNs == Long.MAX_VALUE) return;
            pendingCuts.put(serial, System.nanoTime() - r.clockOffsetNs);
            for (Long k : new ArrayList<>(clips.keySet())) if (k < serial - 4) clips.remove(k);
        }
    }

    public static void tagJpeg(byte[] data) {
        synchronized (clipLock) { if (serial > 0) jpegs.put(data, serial); }
    }

    /** Inspect this exact JPEG's sidecar without consuming its capture association. */
    static boolean hasTag(byte[] data) {
        synchronized (jpegs) { return data != null && jpegs.containsKey(data); }
    }

    public static Long take(byte[] data) { return data == null ? null : jpegs.remove(data); }

    private static final class Relay implements SurfaceTexture.OnFrameAvailableListener {
        final SurfaceTexture view; final int w, h;
        volatile boolean alive;
        volatile long clockOffsetNs = Long.MAX_VALUE;
        Surface cameraSurface;
        private HandlerThread thread; private Handler handler;
        private EGLDisplay display = EGL14.EGL_NO_DISPLAY; private EGLContext context = EGL14.EGL_NO_CONTEXT;
        private EGLConfig config; private EGLSurface pbuffer = EGL14.EGL_NO_SURFACE, viewSurface = EGL14.EGL_NO_SURFACE, encSurface = EGL14.EGL_NO_SURFACE;
        private SurfaceTexture cameraTexture; private int oesTexture, program, aPos, aTex, uTexM;
        private final float[] texMatrix = new float[16];
        private MediaCodec encoder; private Surface encoderInput; private MediaFormat outFormat;
        private final ArrayDeque<Sample> ring = new ArrayDeque<>();
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private int viewRetries; private long frames;
        // posters: the relay requests a sync frame every POSTER_EVERY frames and reads that frame back
        // (no video decoding later: decoders stalled the camera preview), JPEG-compressed off-thread
        private static final int POSTER_EVERY = 10;
        private final java.util.concurrent.ConcurrentHashMap<Long, byte[]> posters = new java.util.concurrent.ConcurrentHashMap<>();
        private final java.util.concurrent.ExecutorService posterWorker = java.util.concurrent.Executors.newSingleThreadExecutor();
        private final java.util.concurrent.atomic.AtomicBoolean posterBusy = new java.util.concurrent.atomic.AtomicBoolean();
        private ByteBuffer readback; private int sinceSync = POSTER_EVERY;
        private long statStart, statLastTs, statMaxGap, statMaxWork; private int statFrames, statGaps;
        // motion test (LumiaLivingMotion): every frame drawn into a small framebuffer and averaged to 64x36 luma
        private static final int THUMB_W = LumiaLivingMotion.TW * 4, THUMB_H = LumiaLivingMotion.TH * 4;
        private int thumbFbo, thumbTex; private ByteBuffer thumbBuf;
        private final ArrayDeque<long[]> thumbPts = new ArrayDeque<>(); private final ArrayDeque<byte[]> thumbData = new ArrayDeque<>();

        Relay(SurfaceTexture view, int w, int h) { this.view = view; this.w = w; this.h = h; }

        boolean begin() {
            thread = new HandlerThread("LumiaLiving"); thread.start(); handler = new Handler(thread.getLooper());
            final boolean[] ok = {false}; CountDownLatch done = new CountDownLatch(1);
            handler.post(() -> { try { setup(); ok[0] = true; } catch (Throwable e) { Log.w(TAG, "LIVING_RELAY_FAILED " + e); } done.countDown(); });
            try { done.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            alive = ok[0];
            return ok[0];
        }

        void end() {
            alive = false;
            if (handler == null) return;
            CountDownLatch done = new CountDownLatch(1);
            handler.post(() -> { teardown(); done.countDown(); });
            try { done.await(3, TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            thread.quitSafely();
        }

        private void setup() throws Exception {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] v = new int[2];
            if (!EGL14.eglInitialize(display, v, 0, v, 1)) throw new IllegalStateException("eglInitialize");
            int[] attr = {EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142 /* EGL_RECORDABLE_ANDROID */, 1,
                    EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT | EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE};
            EGLConfig[] configs = new EGLConfig[1]; int[] n = new int[1];
            if (!EGL14.eglChooseConfig(display, attr, 0, configs, 0, 1, n, 0) || n[0] == 0) throw new IllegalStateException("eglChooseConfig");
            config = configs[0];
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            pbuffer = EGL14.eglCreatePbufferSurface(display, config, new int[]{EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
            EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context);
            program = buildProgram();
            int[] t = new int[1]; GLES20.glGenTextures(1, t, 0); oesTexture = t[0];
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
            cameraTexture = new SurfaceTexture(oesTexture);
            cameraTexture.setDefaultBufferSize(w, h);
            cameraTexture.setOnFrameAvailableListener(this, handler);
            cameraSurface = new Surface(cameraTexture);
            // Windows: 1920x1080 at ~11.1 Mbit/s, Constrained Baseline, 30 fps; scaled by area for other viewfinders
            MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, (int) (11_120_000L * w * h / (1920L * 1080L)));
            f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            f.setFloat(MediaFormat.KEY_I_FRAME_INTERVAL, 1f); // plus requested sync frames every 10 frames (posters), so a clip can start ~1 s before the shutter
            f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
            f.setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel4);
            findSoftwareDecoder();
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
            try { encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); }
            catch (Exception e) { f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1); f.removeKey(MediaFormat.KEY_LEVEL); encoder.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); }
            encoderInput = encoder.createInputSurface();
            encoder.start();
            encSurface = EGL14.eglCreateWindowSurface(display, config, encoderInput, new int[]{EGL14.EGL_NONE}, 0);
            try { setupThumbs(); } catch (Throwable e) { thumbFbo = 0; Log.w(TAG, "LIVING_MOTION_SETUP " + e); }
        }

        private void setupThumbs() {
            int[] t = new int[1];
            GLES20.glGenTextures(1, t, 0); thumbTex = t[0];
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, thumbTex);
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, THUMB_W, THUMB_H, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
            GLES20.glGenFramebuffers(1, t, 0); thumbFbo = t[0];
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, thumbFbo);
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, thumbTex, 0);
            int st = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            if (st != GLES20.GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("fbo " + st);
            thumbBuf = ByteBuffer.allocateDirect(THUMB_W * THUMB_H * 4).order(ByteOrder.nativeOrder());
        }

        /** Small copy of the frame just sent to the encoder, for the motion test. */
        private void grabThumb(long ptsUs) {
            if (thumbFbo == 0) return;
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, thumbFbo);
            draw(SENSOR_MATRIX, THUMB_W, THUMB_H);
            thumbBuf.rewind();
            GLES20.glReadPixels(0, 0, THUMB_W, THUMB_H, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, thumbBuf);
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0);
            byte[] t = LumiaLivingMotion.thumb(thumbBuf, THUMB_W, THUMB_H);
            synchronized (thumbPts) {
                thumbPts.addLast(new long[]{ptsUs}); thumbData.addLast(t);
                while (!thumbPts.isEmpty() && ptsUs - thumbPts.peekFirst()[0] > 3_000_000L) { thumbPts.removeFirst(); thumbData.removeFirst(); }
            }
        }

        /** Motion score of the frames between two presentation times (both inclusive). */
        private float motionBetween(long fromUs, long toUs) {
            List<byte[]> sel = new ArrayList<>();
            synchronized (thumbPts) {
                java.util.Iterator<long[]> p = thumbPts.iterator(); java.util.Iterator<byte[]> d = thumbData.iterator();
                while (p.hasNext()) { long t = p.next()[0]; byte[] b = d.next(); if (t >= fromUs && t <= toUs) sel.add(b); }
            }
            return LumiaLivingMotion.score(sel);
        }

        private void teardown() {
            try {
                posterWorker.shutdown(); posters.clear();
                if (thumbFbo != 0) { GLES20.glDeleteFramebuffers(1, new int[]{thumbFbo}, 0); GLES20.glDeleteTextures(1, new int[]{thumbTex}, 0); thumbFbo = 0; }
                synchronized (thumbPts) { thumbPts.clear(); thumbData.clear(); }
                if (encoder != null) { try { encoder.stop(); } catch (Exception ignored) {} encoder.release(); encoder = null; }
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if (viewSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, viewSurface);
                    if (encSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, encSurface);
                    if (pbuffer != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuffer);
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
                    EGL14.eglReleaseThread();
                    EGL14.eglTerminate(display);
                }
                viewSurface = encSurface = pbuffer = EGL14.EGL_NO_SURFACE; context = EGL14.EGL_NO_CONTEXT; display = EGL14.EGL_NO_DISPLAY;
                if (encoderInput != null) encoderInput.release();
                if (cameraSurface != null) cameraSurface.release();
                if (cameraTexture != null) cameraTexture.release();
            } catch (Throwable e) { Log.w(TAG, "LIVING_RELAY_TEARDOWN " + e); }
            synchronized (ring) { ring.clear(); }
        }

        @Override public void onFrameAvailable(SurfaceTexture st) {
            if (!alive || display == EGL14.EGL_NO_DISPLAY) return;
            try {
                long t0 = System.nanoTime();
                EGL14.eglMakeCurrent(display, pbuffer, pbuffer, context);
                cameraTexture.updateTexImage();
                long ts = cameraTexture.getTimestamp();
                if (statLastTs != 0) { long gap = ts - statLastTs; if (gap > 50_000_000L) statGaps++; if (gap > 150_000_000L) Log.i(TAG, "LIVING_GAP ms=" + gap / 1_000_000); statMaxGap = Math.max(statMaxGap, gap); }
                statLastTs = ts;
                long off = System.nanoTime() - ts;
                if (off < clockOffsetNs || frames % 300 == 0) clockOffsetNs = Math.min(off, frames % 300 == 0 ? off : clockOffsetNs);
                cameraTexture.getTransformMatrix(texMatrix);
                // viewfinder: created lazily, the camera may still hold the view's queue for a moment
                if (viewSurface == EGL14.EGL_NO_SURFACE && viewRetries < 600) {
                    viewRetries++;
                    try { viewSurface = EGL14.eglCreateWindowSurface(display, config, view, new int[]{EGL14.EGL_NONE}, 0); }
                    catch (Throwable e) { viewSurface = EGL14.EGL_NO_SURFACE; }
                    if (viewSurface == null) viewSurface = EGL14.EGL_NO_SURFACE;
                }
                if (viewSurface != EGL14.EGL_NO_SURFACE) {
                    EGL14.eglMakeCurrent(display, viewSurface, viewSurface, context);
                    draw(texMatrix); // with the camera's display transform, as the TextureView expects
                    EGL14.eglSwapBuffers(display, viewSurface);
                }
                boolean grab = sinceSync >= POSTER_EVERY && !posterBusy.get();
                if (grab) {
                    android.os.Bundle p = new android.os.Bundle(); p.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                    encoder.setParameters(p); sinceSync = 0;
                } else sinceSync++;
                EGL14.eglMakeCurrent(display, encSurface, encSurface, context);
                draw(SENSOR_MATRIX); // sensor orientation, like the JPEG; rotation goes into the MP4 header
                if (grab) grabPoster(ts / 1000);
                grabThumb(ts / 1000);
                EGLExt.eglPresentationTimeANDROID(display, encSurface, ts);
                EGL14.eglSwapBuffers(display, encSurface);
                frames++;
                drain();
                statFrames++; statMaxWork = Math.max(statMaxWork, System.nanoTime() - t0);
                if (statStart == 0) statStart = t0;
                if (t0 - statStart >= 2_000_000_000L) {
                    Log.i(TAG, "LIVING_FPS frames=" + statFrames + " per_s=" + String.format(java.util.Locale.US, "%.1f", statFrames * 1e9 / (t0 - statStart))
                            + " camera_gaps_gt50ms=" + statGaps + " max_gap_ms=" + statMaxGap / 1_000_000 + " max_work_ms=" + statMaxWork / 1_000_000);
                    statStart = t0; statFrames = statGaps = 0; statMaxGap = statMaxWork = 0;
                }
            } catch (Throwable e) {
                Log.w(TAG, "LIVING_FRAME " + e);
            }
        }

        private void grabPoster(final long ptsUs) {
            if (readback == null) readback = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder());
            readback.rewind();
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readback);
            readback.rewind();
            final Bitmap bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bm.copyPixelsFromBuffer(readback);
            posterBusy.set(true);
            posterWorker.execute(() -> {
                try {
                    Matrix flip = new Matrix(); flip.preScale(1, -1); // GL rows are bottom-up
                    Bitmap up = Bitmap.createBitmap(bm, 0, 0, w, h, flip, false);
                    ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 19);
                    up.compress(Bitmap.CompressFormat.JPEG, 90, o);
                    up.recycle();
                    posters.put(ptsUs, o.toByteArray());
                    for (Long k : posters.keySet()) if (ptsUs - k > 3_000_000L) posters.remove(k);
                } catch (Throwable e) {
                    Log.w(TAG, "LIVING_POSTER_GRAB " + e);
                } finally { bm.recycle(); posterBusy.set(false); }
            });
        }

        private void draw(float[] m) { draw(m, w, h); }

        private void draw(float[] m, int vw, int vh) {
            GLES20.glViewport(0, 0, vw, vh);
            GLES20.glUseProgram(program);
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTexture);
            GLES20.glUniformMatrix4fv(uTexM, 1, false, m, 0);
            GLES20.glEnableVertexAttribArray(aPos); GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, QUAD);
            GLES20.glEnableVertexAttribArray(aTex); GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, TEX);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        }

        private void drain() {
            while (true) {
                int idx = encoder.dequeueOutputBuffer(info, 0);
                if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) break;
                if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { outFormat = encoder.getOutputFormat(); continue; }
                if (idx < 0) continue;
                ByteBuffer b = encoder.getOutputBuffer(idx);
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && b != null) {
                    byte[] d = new byte[info.size]; b.position(info.offset); b.get(d);
                    synchronized (ring) {
                        ring.addLast(new Sample(info.presentationTimeUs, info.flags, d));
                        while (!ring.isEmpty() && info.presentationTimeUs - ring.peekFirst().ptsUs > 2_500_000L) ring.removeFirst();
                    }
                    cutPending(info.presentationTimeUs);
                }
                encoder.releaseOutputBuffer(idx, false);
            }
        }

        /** Once the encoder has passed a shutter time, keep the second before it. */
        private void cutPending(long newestUs) {
            synchronized (clipLock) {
                if (pendingCuts.isEmpty() || outFormat == null) return;
                for (Map.Entry<Long, Long> e : new ArrayList<>(pendingCuts.entrySet())) {
                    long shutterUs = e.getValue() / 1000;
                    if (newestUs < shutterUs) continue;
                    pendingCuts.remove(e.getKey());
                    List<Sample> list;
                    synchronized (ring) { list = new ArrayList<>(ring); }
                    int end = -1;
                    for (int i = 0; i < list.size(); i++) if (list.get(i).ptsUs <= shutterUs) end = i;
                    if (end < 0) { Log.w(TAG, "LIVING_CUT_EMPTY serial=" + e.getKey()); continue; }
                    // Windows: 30 frames at 30 fps (rear), 21 frames (front)
                    long from = list.get(end).ptsUs - (front ? 666_667L : 966_667L);
                    int start = -1;
                    // prefer a sync frame whose poster was read back
                    for (int i = 0; i <= end; i++) if ((list.get(i).flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 && list.get(i).ptsUs <= from && posters.containsKey(list.get(i).ptsUs)) start = i;
                    if (start < 0) for (int i = 0; i <= end; i++) if ((list.get(i).flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0 && list.get(i).ptsUs <= from) start = i;
                    if (start < 0) for (int i = 0; i <= end; i++) if ((list.get(i).flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) { start = i; break; }
                    if (start < 0) { Log.w(TAG, "LIVING_CUT_NO_SYNC serial=" + e.getKey()); continue; }
                    List<Sample> clip = new ArrayList<>(list.subList(start, end + 1));
                    float motion = motionBetween(clip.get(0).ptsUs, clip.get(clip.size() - 1).ptsUs);
                    clips.put(e.getKey(), new Clip(outFormat, clip, w, h, posters.get(clip.get(0).ptsUs), motion));
                    clipLock.notifyAll();
                    Log.i(TAG, "LIVING_CUT serial=" + e.getKey() + " frames=" + clip.size() + " ms=" + (clip.get(clip.size() - 1).ptsUs - clip.get(0).ptsUs) / 1000
                            + " front=" + front + " motion=" + String.format(java.util.Locale.US, "%.3f", motion) + " moving=" + LumiaLivingMotion.moving(motion));
                }
            }
        }

        private int buildProgram() {
            String vs = "attribute vec4 aPos; attribute vec4 aTex; uniform mat4 uTexM; varying vec2 vTex;"
                    + "void main(){ gl_Position = aPos; vTex = (uTexM * aTex).xy; }";
            String fs = "#extension GL_OES_EGL_image_external : require\nprecision mediump float; varying vec2 vTex;"
                    + "uniform samplerExternalOES sTex; void main(){ gl_FragColor = texture2D(sTex, vTex); }";
            int p = GLES20.glCreateProgram();
            GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vs));
            GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fs));
            GLES20.glLinkProgram(p);
            int[] s = new int[1]; GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, s, 0);
            if (s[0] == 0) throw new IllegalStateException("link " + GLES20.glGetProgramInfoLog(p));
            aPos = GLES20.glGetAttribLocation(p, "aPos"); aTex = GLES20.glGetAttribLocation(p, "aTex"); uTexM = GLES20.glGetUniformLocation(p, "uTexM");
            return p;
        }
        private static int shader(int type, String src) {
            int s = GLES20.glCreateShader(type); GLES20.glShaderSource(s, src); GLES20.glCompileShader(s);
            int[] ok = new int[1]; GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0);
            if (ok[0] == 0) throw new IllegalStateException("shader " + GLES20.glGetShaderInfoLog(s));
            return s;
        }
    }

    private static FloatBuffer fb(float[] a) {
        FloatBuffer b = ByteBuffer.allocateDirect(a.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(); b.put(a).position(0); return b;
    }
    /** SurfaceTexture matrix of a buffer without transform (GL vertical flip only). */
    private static final float[] SENSOR_MATRIX = {1, 0, 0, 0, 0, -1, 0, 0, 0, 0, 1, 0, 0, 1, 0, 1};
    private static final FloatBuffer QUAD = fb(new float[]{-1, -1, 1, -1, -1, 1, 1, 1});
    private static final FloatBuffer TEX = fb(new float[]{0, 0, 1, 0, 0, 1, 1, 1});

    // ---------------------------------------------------------------- saving
    /** Appends the Living Image of capture `tag` to this JPEG (background saver thread). */
    public static byte[] attach(Context context, byte[] jpeg, Long tag, boolean rich) {
        if (tag == null || jpeg == null || LumiaOpcPackage.isLivingImage(jpeg)) return jpeg;
        Clip clip = null;
        long until = System.currentTimeMillis() + 3000;
        synchronized (clipLock) {
            while ((clip = clips.remove(tag)) == null && pendingCuts.containsKey(tag) && System.currentTimeMillis() < until) {
                try { clipLock.wait(100); } catch (InterruptedException e) { break; }
            }
        }
        if (clip == null) { Log.i(TAG, "LIVING_NONE serial=" + tag); return jpeg; }
        File mp4 = null;
        long start = System.currentTimeMillis();
        try {
            int degrees = 0;
            ExifInterface exif = new ExifInterface(new ByteArrayInputStream(jpeg));
            int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90) degrees = 90;
            else if (orientation == ExifInterface.ORIENTATION_ROTATE_180) degrees = 180;
            else if (orientation == ExifInterface.ORIENTATION_ROTATE_270) degrees = 270;
            mp4 = File.createTempFile("living", ".mp4", context.getCacheDir());
            MediaMuxer muxer = new MediaMuxer(mp4.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            muxer.setOrientationHint(degrees);
            int track = muxer.addTrack(clip.format);
            muxer.start();
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            // Windows clips carry exact 30 fps time stamps (n x 33.333 ms, measured on 50 clips), not camera times
            int n = 0;
            for (Sample s : clip.samples) {
                bi.set(0, s.data.length, n++ * 1_000_000L / 30, s.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME);
                muxer.writeSampleData(track, ByteBuffer.wrap(s.data), bi);
            }
            muxer.stop(); muxer.release();
            byte[] mp4Bytes = Files.readAllBytes(mp4.toPath());
            Log.i(TAG, "LIVING_STEP muxed");
            byte[] poster = clip.poster != null ? withOrientation(clip.poster, orientation) : poster(mp4, clip, orientation);
            Log.i(TAG, "LIVING_STEP poster");
            Calendar now = Calendar.getInstance();
            String subType = LumiaLivingMotion.subType(rich, LumiaLivingMotion.moving(clip.motion));
            byte[] main = LumiaOpcPackage.withSubType(jpeg, subType);
            byte[] out = LumiaOpcPackage.build(main, poster, mp4Bytes, LumiaOpcPackage.dosTime(now), LumiaOpcPackage.dosDate(now));
            Log.i(TAG, "LIVING_ATTACHED serial=" + tag + " frames=" + clip.samples.size() + " size=" + clip.w + "x" + clip.h
                    + " mp4=" + mp4Bytes.length + " poster=" + poster.length + (clip.poster != null ? "(readback)" : "(decoded)") + " rich=" + rich + " subtype=" + subType + " ms=" + (System.currentTimeMillis() - start));
            return out;
        } catch (Throwable e) {
            Log.w(TAG, "LIVING_FAILED serial=" + tag + " " + e);
            return jpeg;
        } finally {
            if (mp4 != null) //noinspection ResultOfMethodCallIgnored
                mp4.delete();
        }
    }

    /** First frame of the clip, stored like Windows: sensor orientation plus the photo's EXIF orientation.
     *  Decoded on the CPU (Android software decoder): the hardware decoder used by
     *  MediaMetadataRetriever stalled the camera preview for 230-420 ms per gap. */
    private static byte[] poster(File mp4, Clip clip, int orientation) throws Exception {
        try {
            byte[] p = posterSoftware(clip, orientation);
            if (p != null) return p;
        } catch (Throwable e) {
            Log.w(TAG, "LIVING_POSTER_SW " + e);
        }
        return posterRetriever(mp4, clip, orientation);
    }

    /** Looked up once while the camera starts: enumerating codecs also queries the hardware
     *  codec service, which stalled the running preview when done after a photo. */
    private static volatile String softwareAvcDecoder;
    static void findSoftwareDecoder() {
        if (softwareAvcDecoder != null) return;
        try {
            for (android.media.MediaCodecInfo ci : new android.media.MediaCodecList(android.media.MediaCodecList.ALL_CODECS).getCodecInfos()) {
                if (ci.isEncoder()) continue;
                String n = ci.getName();
                if (!(n.startsWith("c2.android.") || n.startsWith("OMX.google."))) continue;
                for (String t : ci.getSupportedTypes()) if (t.equalsIgnoreCase(MediaFormat.MIMETYPE_VIDEO_AVC)) { softwareAvcDecoder = n; return; }
            }
        } catch (Throwable e) { Log.w(TAG, "LIVING_DECODER_LOOKUP " + e); }
    }


    private static byte[] posterSoftware(Clip clip, int orientation) throws Exception {
        String name = softwareAvcDecoder;
        if (name == null) return null;
        MediaFormat f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, clip.w, clip.h);
        f.setByteBuffer("csd-0", clip.format.getByteBuffer("csd-0"));
        if (clip.format.containsKey("csd-1")) f.setByteBuffer("csd-1", clip.format.getByteBuffer("csd-1"));
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        MediaCodec dec = MediaCodec.createByCodecName(name);
        try {
            dec.configure(f, null, null, 0);
            dec.start();
            Sample first = clip.samples.get(0);
            boolean fed = false, eos = false;
            MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
            long until = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < until) {
                if (!eos) {
                    int in = dec.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        ByteBuffer b = dec.getInputBuffer(in);
                        if (!fed) { b.clear(); b.put(first.data); dec.queueInputBuffer(in, 0, first.data.length, 0, 0); fed = true; }
                        else { dec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eos = true; }
                    }
                }
                int out = dec.dequeueOutputBuffer(bi, 10_000);
                if (out >= 0) {
                    android.media.Image img = dec.getOutputImage(out);
                    byte[] jpeg = img == null ? null : yuvToJpeg(img, clip.w, clip.h);
                    if (img != null) img.close();
                    dec.releaseOutputBuffer(out, false);
                    if (jpeg != null) return withOrientation(jpeg, orientation);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
                }
            }
            return null;
        } finally {
            try { dec.stop(); } catch (Exception ignored) {}
            dec.release();
        }
    }

    private static byte[] yuvToJpeg(android.media.Image img, int w, int h) {
        android.media.Image.Plane[] p = img.getPlanes();
        byte[] nv21 = new byte[w * h * 3 / 2];
        ByteBuffer y = p[0].getBuffer(); int ys = p[0].getRowStride(), yp = p[0].getPixelStride();
        for (int r = 0; r < h; r++) for (int c = 0; c < w; c++) nv21[r * w + c] = y.get(r * ys + c * yp);
        ByteBuffer u = p[1].getBuffer(), v = p[2].getBuffer(); int us = p[1].getRowStride(), up = p[1].getPixelStride(), vs = p[2].getRowStride(), vp = p[2].getPixelStride();
        int o = w * h;
        for (int r = 0; r < h / 2; r++) for (int c = 0; c < w / 2; c++) { nv21[o++] = v.get(r * vs + c * vp); nv21[o++] = u.get(r * us + c * up); }
        ByteArrayOutputStream out = new ByteArrayOutputStream(1 << 20);
        new android.graphics.YuvImage(nv21, android.graphics.ImageFormat.NV21, w, h, null).compressToJpeg(new android.graphics.Rect(0, 0, w, h), 90, out);
        return out.toByteArray();
    }

    private static byte[] withOrientation(byte[] jpeg, int orientation) throws Exception {
        File tmp = File.createTempFile("living", ".jpg");
        try {
            Files.write(tmp.toPath(), jpeg);
            ExifInterface e = new ExifInterface(tmp.getPath());
            e.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(orientation));
            e.saveAttributes();
            return Files.readAllBytes(tmp.toPath());
        } finally { //noinspection ResultOfMethodCallIgnored
            tmp.delete(); }
    }

    private static byte[] posterRetriever(File mp4, Clip clip, int orientation) throws Exception {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        Bitmap b;
        try {
            r.setDataSource(mp4.getPath());
            b = Build.VERSION.SDK_INT >= 28 ? r.getFrameAtIndex(0) : r.getFrameAtTime(0);
        } finally { r.release(); }
        if (b == null) throw new IllegalStateException("no first frame");
        if ((b.getWidth() > b.getHeight()) != (clip.w > clip.h)) {
            // the retriever applied the track rotation; store the frame unrotated, as Windows does
            int deg = orientation == ExifInterface.ORIENTATION_ROTATE_90 ? -90 : orientation == ExifInterface.ORIENTATION_ROTATE_270 ? 90 : 0;
            Matrix m = new Matrix(); m.postRotate(deg);
            Bitmap u = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
            b.recycle(); b = u;
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 20);
        b.compress(Bitmap.CompressFormat.JPEG, 90, o);
        b.recycle();
        File tmp = File.createTempFile("living", ".jpg", mp4.getParentFile());
        try {
            Files.write(tmp.toPath(), o.toByteArray());
            ExifInterface e = new ExifInterface(tmp.getPath());
            e.setAttribute(ExifInterface.TAG_ORIENTATION, String.valueOf(orientation));
            e.saveAttributes();
            return Files.readAllBytes(tmp.toPath());
        } finally { //noinspection ResultOfMethodCallIgnored
            tmp.delete(); }
    }
}
