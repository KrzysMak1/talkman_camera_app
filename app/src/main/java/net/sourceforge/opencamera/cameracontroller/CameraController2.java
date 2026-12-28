package net.sourceforge.opencamera.cameracontroller;

import net.sourceforge.opencamera.HDRProcessor;
import net.sourceforge.opencamera.LumiaWindowsArc;
import net.sourceforge.opencamera.LumiaNrMotion;
import net.sourceforge.opencamera.MyDebug;
import net.sourceforge.opencamera.PreferenceKeys;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Hashtable;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Executor;

import android.app.Activity;
import android.content.Context;
import android.graphics.ImageFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraExtensionCharacteristics;
import android.hardware.camera2.CameraExtensionSession;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.CaptureResult;
import android.hardware.camera2.DngCreator;
import android.hardware.camera2.TotalCaptureResult;
import android.hardware.camera2.params.Capability;
import android.hardware.camera2.params.DynamicRangeProfiles;
import android.hardware.camera2.params.ExtensionSessionConfiguration;
import android.hardware.camera2.params.MeteringRectangle;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.RggbChannelVector;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.hardware.camera2.params.TonemapCurve;
import android.location.Location;
import android.media.AudioManager;

import androidx.annotation.IntRange;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaActionSound;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.HandlerThread;
import android.os.SystemClock;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import android.util.Log;
import android.util.Pair;
import android.util.Range;
import android.util.SizeF;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.TextureView;
import android.view.WindowMetrics;

/** Provides support using Android 5's Camera 2 API
 *  android.hardware.camera2.*.
 */
public class CameraController2 extends CameraController {
    private static final String TAG = "CameraController2";

    private final Context context;
    private final boolean strict_manual_focus_metadata;
    // Shared result collector, with independent display and manual-seed opt-ins.
    private final boolean coherentExposureOverlay;
    private final boolean coherentExposureDisplay;
    private final boolean manualExposureSeed;
    private final boolean strictOrdinaryVideoFpsListing;
    private volatile LumiaPreviewExposure coherentPreviewExposure;
    // Separate eligibility for the user-triggered Auto->Manual action.
    private LumiaPreviewExposure manualSeedPreviewExposure; // background_camera_lock
    private long lastCoherentPreviewFrame = -1; // background_camera_lock
    private long lastCoherentPreviewSensorNs; // background_camera_lock
    private long coherentPreviewGeneration; // background_camera_lock

    private void clearCoherentPreviewExposure() {
        if (!coherentExposureOverlay) return;
        coherentPreviewExposure = null;
        manualSeedPreviewExposure = null;
        lastCoherentPreviewFrame = -1;
        lastCoherentPreviewSensorNs = 0;
        coherentPreviewGeneration++;
    }

    /** Display-only choice; never feeds existing capture/AE/ARC state. */
    public boolean isCoherentPreviewExposureEnabled() {
        return coherentExposureDisplay && "0".equals(cameraIdS) &&
                sessionType == SessionType.SESSIONTYPE_NORMAL && !previewIsVideoMode &&
                !LumiaWindowsArc.enabled(context);
    }

    public LumiaPreviewExposure getCoherentPreviewExposure(long nowNs) {
        LumiaPreviewExposure snapshot = coherentPreviewExposure;
        return snapshot != null && snapshot.fresh(nowNs) ? snapshot : null;
    }
    /** Only the explicit stock Auto -> generic Manual UI action may use this. */
    public boolean isManualExposureSeedEnabled() {
        return manualExposureSeed && "0".equals(cameraIdS) &&
                sessionType == SessionType.SESSIONTYPE_NORMAL && !previewIsVideoMode &&
                "flash_off".equals(camera_settings.flash_value) &&
                !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive &&
                !LumiaWindowsArc.enabled(context);
    }

    /** Return the actual fresh pair only if the existing manual request path
     * is advertised. No preference write, request mutation or clamping here. */
    public LumiaPreviewExposure getManualExposureSeed(long nowNs) {
        synchronized (background_camera_lock) {
            if (!isManualExposureSeedEnabled() || camera_settings.has_iso ||
                    captureSession == null || characteristics == null)
                return null;
            LumiaPreviewExposure pair = manualSeedPreviewExposure;
            if (pair == null || !pair.fresh(nowNs))
                return null;
            try {
                int[] caps = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
                int[] modes = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES);
                boolean manual = false, aeOff = false;
                if (caps != null) for (int cap:caps)
                    if (cap == CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) manual = true;
                if (modes != null) for (int mode:modes)
                    if (mode == CameraMetadata.CONTROL_AE_MODE_OFF) aeOff = true;
                List<CaptureRequest.Key<?>> keys = characteristics.getAvailableCaptureRequestKeys();
                boolean requestKeys = keys != null &&
                        keys.contains(CaptureRequest.CONTROL_AE_MODE) &&
                        keys.contains(CaptureRequest.SENSOR_SENSITIVITY) &&
                        keys.contains(CaptureRequest.SENSOR_EXPOSURE_TIME) &&
                        keys.contains(CaptureRequest.SENSOR_FRAME_DURATION) &&
                        keys.contains(CaptureRequest.FLASH_MODE);
                Range<Integer> iso = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
                Range<Long> exposure = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
                if (iso == null || exposure == null)
                    return null;
                return LumiaManualExposureSeed.qualifies(manual, aeOff, requestKeys,
                        iso.getLower(), iso.getUpper(), exposure.getLower(), exposure.getUpper(),
                        pair, SystemClock.elapsedRealtimeNanos()) ? pair : null;
            } catch (RuntimeException e) {
                // Incomplete or inconsistent vendor metadata cannot seed manual exposure.
                return null;
            }
        }
    }

    /** Recheck the UI seed immediately before the existing preference action. */
    public boolean isManualExposureSeedCurrent(LumiaPreviewExposure pair, long nowNs) {
        synchronized (background_camera_lock) {
            return pair != null && isManualExposureSeedEnabled() && !camera_settings.has_iso &&
                    captureSession != null && manualSeedPreviewExposure != null &&
                    manualSeedPreviewExposure.generation == coherentPreviewGeneration &&
                    manualSeedPreviewExposure.fresh(nowNs) &&
                    pair.generation == coherentPreviewGeneration && pair.fresh(nowNs);
        }
    }

    /** Optional settings-menu evidence, not a promise of recording throughput. */
    public boolean isStrictOrdinaryVideoFpsListingEnabled() {
        return strictOrdinaryVideoFpsListing && "0".equals(cameraIdS) &&
                cameraIdSPhysical == null && sessionType == SessionType.SESSIONTYPE_NORMAL &&
                !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive &&
                !LumiaWindowsArc.enabled(context);
    }

    /** At least one existing ordinary recorder size and a real AE range ending
     * at the explicit menu target must agree with the reported minimum duration. */
    public boolean supportsAdvertisedOrdinaryVideoRate(int fps, List<CameraController.Size> ordinarySizes) {
        if (!isStrictOrdinaryVideoFpsListingEnabled() || characteristics == null || ordinarySizes == null)
            return false;
        try {
            Range<Integer>[] ranges = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            StreamConfigurationMap configs = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (ranges == null || configs == null)
                return false;
            android.util.Size[] recorderSizes = configs.getOutputSizes(MediaRecorder.class);
            if (recorderSizes == null)
                return false;
            for (CameraController.Size size : ordinarySizes) {
                for (android.util.Size recorderSize : recorderSizes) {
                    if (size.width != recorderSize.getWidth() || size.height != recorderSize.getHeight())
                        continue;
                    long duration = configs.getOutputMinFrameDuration(MediaRecorder.class, recorderSize);
                    for (Range<Integer> range : ranges) {
                        if (LumiaVideoFpsListing.qualifies(fps, range.getLower(), range.getUpper(), duration))
                            return true;
                    }
                }
            }
        } catch (RuntimeException e) {
            // Incomplete recorder metadata cannot qualify an explicit listing.
            return false;
        }
        return false;
    }

    private boolean focus_distance_request_permitted = true;

    boolean permitsFocusDistanceRequest() {
        return focus_distance_request_permitted;
    }
    // Whether activity is paused - although the camera should be released when the app is paused,
    // will be a short period before that happens (especially if closing camera on background thread).
    // Note that this shouldn't block any camera access, as we clearly need to call the camera API to
    // e.g. close the capture session and release the camera. In practice it isn't necessary to check
    // this flag most the time (as in theory the application shouldn't be trying to call CameraController
    // methods after onPause()), but this flag is useful to check for things that might run on a
    // background thread (e.g., if starting the preview in createCaptureSession() is done on a
    // background thread, there's a risk the app will pause in the meantime - we don't want to try
    // creating the camera session or starting the preview at that point, even if the camera hasn't
    // yet been released.
    private boolean app_is_paused = false;
    private final Map<String, CameraFeaturesCache> camera_features_caches; // used to improve performance for subsequent CameraController2 objects; key is the cameraIdS string, value is a CameraFeaturesCache object
    private CameraDevice camera;
    private final String cameraIdS; // ID string of logical camera
    private final String cameraIdSPhysical; // if non-null, ID string of underlying physical camera

    private final boolean is_samsung;
    private final boolean is_samsung_galaxy_s;
    private final boolean is_samsung_galaxy_f; // Galaxy fold or flip series
    private final boolean block_vendor_extensions; // block specific devices that take ages or cause ANR in CameraExtensionCharacteristics.getSupportedExtensions()

    // characteristics of camera - if a specific physical camera is being used, these are characteristics for the physical camera
    private CameraCharacteristics characteristics;
    private CameraExtensionCharacteristics extension_characteristics;
    private CameraFeaturesCache camera_features_cache; // if non-null, this is the cache obtained from camera_features_caches
    // cached characteristics (use this for values that need to be frequently accessed, e.g., per frame, to improve performance);
    private int characteristics_sensor_orientation;
    private Facing characteristics_facing;

    // camera features that we save (either to avoid repeatedly accessing, or we do our own modification)
    private List<Integer> zoom_ratios;
    private List<Integer> full_zoom_ratios; // full_zoom_ratios is a saved version of zoom ratios, including repeated values so that the zoom seekbar is "sticky"
    private int current_zoom_value;
    private int zoom_value_1x; // index into zoom_ratios list that is for zoom 1x
    private List<Integer> supported_extensions_zoom; // if non-null, list of camera vendor extensions that support zoom
    private boolean supports_face_detect_mode_simple;
    private boolean supports_face_detect_mode_full;
    private boolean supports_optical_stabilization;
    private boolean supports_photo_video_recording;
    private boolean supports_white_balance_temperature;
    private String initial_focus_mode; // if non-null, focus mode to use if not set by Preview (rather than relying on the Builder template's default, which can be one that isn't supported, at least on Android emulator with its LIMITED camera!)
    private boolean supports_exposure_time;
    private long min_exposure_time;
    private long max_exposure_time;
    private float minimum_focus_distance; // for manual focus
    //private boolean supports_low_light_boost;

    private boolean supports_tonemap_preset_curve;
    final static int tonemap_log_max_curve_points_c = 64;
    private final static float [] jtvideo_values_base = new float[] {
            0.00f,    0.00f,
            0.01f,    0.055f,
            0.02f,    0.1f,
            0.05f,    0.21f,
            0.09f,    0.31f,
            0.13f,    0.38f,
            0.18f,    0.45f,
            0.28f,    0.57f,
            0.35f,    0.64f,
            0.45f,    0.72f,
            0.51f,    0.76f,
            0.60f,    0.82f,
            0.67f,    0.86f,
            0.77f,    0.91f,
            0.88f,    0.96f,
            0.97f,    0.99f,
            1.00f,    1.00f
    };
    final float [] jtvideo_values;
    private final static float [] jtlog_values_base = new float[] {
            0.00f,    0.00f,
            0.01f,    0.07f,
            0.03f,    0.17f,
            0.05f,    0.25f,
            0.07f,    0.31f,
            0.09f,    0.36f,
            0.13f,    0.44f,
            0.18f,    0.51f,
            0.24f,    0.57f,
            0.31f,    0.64f,
            0.38f,    0.70f,
            0.46f,    0.76f,
            0.58f,    0.83f,
            0.70f,    0.89f,
            0.86f,    0.95f,
            0.99f,    0.99f,
            1.00f,    1.00f
    };
    final float [] jtlog_values;
    private final static float [] jtlog2_values_base = new float[] {
            0.00f,    0.00f,
            0.01f,    0.09f,
            0.03f,    0.23f,
            0.07f,    0.37f,
            0.12f,    0.48f,
            0.17f,    0.56f,
            0.25f,    0.64f,
            0.32f,    0.70f,
            0.39f,    0.75f,
            0.50f,    0.81f,
            0.59f,    0.85f,
            0.66f,    0.88f,
            0.72f,    0.9f,
            0.78f,    0.92f,
            0.88f,    0.95f,
            0.92f,    0.96f,
            0.99f,    0.98f,
            1.00f,    1.00f
    };
    final float [] jtlog2_values;

    private final ErrorCallback preview_error_cb;
    private final ErrorCallback camera_error_cb;

    private enum SessionType {
        SESSIONTYPE_NORMAL, // standard use of Camera2 API, via CameraCaptureSession
        SESSIONTYPE_EXTENSION, // use of vendor extension, via CameraExtensionSession
    }
    private SessionType sessionType = SessionType.SESSIONTYPE_NORMAL;
    //private SessionType sessionType = SessionType.SESSIONTYPE_EXTENSION; // test
    private CameraCaptureSession captureSession; // used if sessionType == SESSIONTYPE_NORMAL
    private CameraExtensionSession extensionSession; // used if sessionType == SESSIONTYPE_EXTENSION
    private int camera_extension = 0; // used if sessionType == SESSIONTYPE_EXTENSION

    private CaptureRequest.Builder previewBuilder;
    private boolean previewIsVideoMode; // whether currently recording video
    private AutoFocusCallback autofocus_cb;
    private long autofocus_time_ms = -1; // time we set autofocus_cb to non-null
    private static final long autofocus_timeout_c = 1000; // timeout for calling autofocus_cb (applies for both auto and continuous focus)
    private static final long lumia_flash_autofocus_timeout_c = 7000;
    /* Lumia: AF scan run with the flash AE mode removed (see autoFocus); restored by runPrecapture. */
    private boolean lumia_af_flash_suppressed = false;
    /** R20 "Ostrość — oświetlenie" (Windows: Use flash settings / Auto / Always off): "flash", "auto" or "off". */
    public static volatile String lumiaFocusLight = "flash";
    private boolean lumia_af_torch_only = false;
    private final boolean lumia_face3a = net.sourceforge.opencamera.LumiaWindowsArc.flag("persist.debug.lumia.face3a");
    private final net.sourceforge.opencamera.LumiaFaceWeights lumia_face_weights = new net.sourceforge.opencamera.LumiaFaceWeights();
    private MeteringRectangle lumia_face_region;
    private long lumia_face_region_time; // LED lit only for the AF scan (focus light "auto", no flash photo)
    private boolean capture_follows_autofocus_hint;
    // shutter wait (persist.debug.lumia.shutterwait)
    private volatile long lumiaShutterWaitNs; // time of the press while a photo waits for AF, else 0
    private volatile Integer lumiaAfState; // AF state of the latest result
    private volatile long lumiaAfStateNs;
    private boolean ready_for_capture;
    private FaceDetectionListener face_detection_listener;
    private int last_faces_detected = -1;
    private final Object open_camera_lock = new Object(); // lock to wait for camera to be opened from CameraDevice.StateCallback
    private final Object background_camera_lock = new Object(); // lock to synchronize between UI thread and the background "CameraBackground" thread/handler

    private ImageReader imageReader;

    private BurstType burst_type = BurstType.BURSTTYPE_NONE;
    private boolean lumia_auto_hdr_capture; // Windows Rich Capture decided HDR for the current still
    private BurstType lumia_saved_burst_type = BurstType.BURSTTYPE_NONE;
    private int lumia_saved_expo_n = 3;
    // for BURSTTYPE_EXPO:
    private final static int max_expo_bracketing_n_images = 5; // could be more, but limit to 5 for now
    private int expo_bracketing_n_images = 3;
    private double expo_bracketing_stops = 2.0;
    private boolean use_expo_fast_burst = true;
    // for BURSTTYPE_FOCUS:
    private boolean focus_bracketing_in_progress; // whether focus bracketing in progress; set back to false to cancel
    private int focus_bracketing_n_images = 3;
    private float focus_bracketing_source_distance = 0.0f;
    private float focus_bracketing_target_distance = 0.0f;
    private boolean focus_bracketing_add_infinity = false;
    // for BURSTTYPE_NORMAL:
    // Optional live device movement observer from Preview, not camera state.
    private volatile LumiaNrMotion lumiaNrMotion;

    public void setLumiaNrMotion(LumiaNrMotion motion) {
        this.lumiaNrMotion = motion;
    }

    private boolean burst_for_noise_reduction; // chooses number of burst images and other settings for Open Camera's noise reduction (NR) photo mode
    private boolean noise_reduction_low_light; // if burst_for_noise_reduction==true, whether to optimise for low light scenes
    private int burst_requested_n_images; // if burst_for_noise_reduction==false, this gives the number of images for the burst
    //for BURSTTYPE_CONTINUOUS:
    private boolean continuous_burst_in_progress; // whether we're currently taking a continuous burst
    private boolean continuous_burst_requested_last_capture; // whether we've requested the last capture

    // Whether to enable a workaround hack for some Galaxy devices - take an additional dummy photo
    // when taking an expo/HDR burst, to avoid problem where manual exposure is ignored for the
    // first image.
    private boolean dummy_capture_hack = false;
    //private boolean dummy_capture_hack = true; // test

    private boolean want_jpeg_r;
    private boolean want_raw;
    private volatile boolean onceAdvertised, onceSession;
    private boolean jpegOnlyStandard;
    public void setJpegOnlyStandard(boolean standard) { jpegOnlyStandard=standard; }
    public boolean singleHalJpeg() { return onceSession; }
    private static final int LUMIA_SESSION_DEFAULT = 0;
    private static final int LUMIA_SESSION_VIEWFINDER = 1;
    private static final int LUMIA_SESSION_STILL = 2;
    private int lumiaSession = LUMIA_SESSION_DEFAULT;
    private boolean lumiaViewfinderPaused;
    private boolean lumiaSplitFailed;

    private boolean lumiaSplitSession() {
        return !lumiaSplitFailed && "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                && sessionType == SessionType.SESSIONTYPE_NORMAL
                && !windowsFastStill
                && LumiaWindowsArc.flag("persist.debug.lumia.winmodes_stream");
    }
    //private boolean want_raw = true;
    private int max_raw_images;
    private android.util.Size raw_size;
    private net.sourceforge.opencamera.LumiaPrimaryArcIdentity primaryIdentity; // background_camera_lock, one ordinary still
    private LumiaWindowsArc.ExactBracket exactBracket; // background_camera_lock, one already requested fast bracket

    private boolean currentExactBracketOwner(LumiaWindowsArc.ExactBracket exact) {
        return exact != null && exactBracket == exact
                && exact.owner(this, captureSession, imageReader, imageReaderRaw, picture_cb);
    }

    private void cancelPrimaryIdentity() {
        synchronized (background_camera_lock) {
            LumiaWindowsArc.cancelExact(primaryIdentity);
            if (exactBracket != null) {
                // Selected partial RAWs still belong to the controller. A full batch was detached
                // (and this list cleared) before its external callback/saver handoff.
                for (RawImage raw : pending_burst_images_raw) raw.close();
                pending_burst_images_raw.clear();
                LumiaWindowsArc.retireExactBracket(exactBracket);
                exactBracket = null;
            }
        }
    }

    // Caller holds background_camera_lock. ARC cancellation alone does not revoke native still ownership.
    private boolean currentPrimaryOwner(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
        return exact != null && primaryIdentity == exact
                && exact.owner(this, captureSession, imageReader, imageReaderRaw, picture_cb);
    }

    // Configuration epochs are invalidated by every close/stop; only opted-in async normal setup consumes them.
    private Object primarySetupEpoch = new Object(); // background_camera_lock

    // Readers eligible for isolation. A completed still on them requests a refresh, which stays
    // requested until createPictureImageReader() really replaces them.
    private ImageReader isolationJpeg, isolationRaw;
    private boolean isolationNeedsRefresh;
    // Only an untouched reader generation can arm the selected still timeout.
    private boolean isolationFresh, isolationFreshReserved;
    private net.sourceforge.opencamera.LumiaPrimaryArcIdentity freshIsolationCapture;
    private net.sourceforge.opencamera.LumiaPrimaryArcIdentity strictFreshRawOwner; // independent of watchdog lifetime
    // RAWs of non-exact stills from those readers: never refresh while one is still open.
    private final List<RawImage> isolationHeldRaws = new ArrayList<>(); // background_camera_lock
    private PrimaryRefresh pendingPrimaryRefresh; // background_camera_lock
    private boolean isolationSessionFenced; // once an actual refresh was requested, old session callbacks stay fenced
    private final net.sourceforge.opencamera.LumiaRawLeaseRegistry exactRawLeases =
            new net.sourceforge.opencamera.LumiaRawLeaseRegistry(); // background_camera_lock
    private PrimaryRawRecovery waitingPrimaryRawLease; // background_camera_lock
    private PrimaryTimeout armedPrimaryTimeout, pendingPrimaryTimeout; // background_camera_lock
    private Handler primaryTimeoutUi;
    private Runnable primaryTimeoutWatchdog;
    private static final long PRIMARY_TIMEOUT_MS = 15000L;

    private static final class PrimaryTimeout {
        final net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact;
        final CameraDevice camera;
        final CameraCaptureSession session;
        final ImageReader jpeg, raw;
        final PictureCallback picture;
        final ErrorCallback error;
        final net.sourceforge.opencamera.LumiaPrimaryTimeoutGate deadlineGate;
        boolean handled;
        PrimaryTimeout(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact, CameraDevice camera,
                       CameraCaptureSession session, ImageReader jpeg, ImageReader raw,
                       PictureCallback picture, ErrorCallback error, long deadline) {
            this.exact = exact; this.camera = camera; this.session = session;
            this.jpeg = jpeg; this.raw = raw; this.picture = picture; this.error = error;
            this.deadlineGate = new net.sourceforge.opencamera.LumiaPrimaryTimeoutGate(exact, deadline);
        }
    }


    private static final class PrimaryRawRecovery {
        final Object epoch;
        final CameraDevice camera;
        final ImageReader reader;
        Runnable resume;
        boolean posted;
        PrimaryRawRecovery(Object epoch, CameraDevice camera, ImageReader reader) {
            this.epoch = epoch; this.camera = camera; this.reader = reader;
        }
    }

    private boolean outstandingExactRaw(ImageReader reader) {
        return exactRawLeases.hasReader(reader);
    }

    private void exactRawLeaseClosed(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
        synchronized (background_camera_lock) { exactRawLeases.remove(exact); }
        maybeResumePrimaryRawRecovery();
    }

    private void maybeResumePrimaryRawRecovery() {
        final PrimaryRawRecovery recovery;
        synchronized (background_camera_lock) {
            recovery = waitingPrimaryRawLease;
            if (recovery == null || recovery.resume == null || recovery.posted
                    || outstandingExactRaw(recovery.reader)) return;
            recovery.posted = true;
        }
        ((Activity)context).runOnUiThread(() -> {
            final Runnable resume;
            synchronized (background_camera_lock) {
                if (waitingPrimaryRawLease != recovery || primarySetupEpoch != recovery.epoch
                        || camera != recovery.camera || captureSession != null || app_is_paused) return;
                if (outstandingExactRaw(recovery.reader)) { recovery.posted = false; return; }
                waitingPrimaryRawLease = null;
                resume = recovery.resume;
            }
            resume.run();
        });
    }

    private static final class PrimaryRefresh {
        final CameraDevice camera;
        final CameraCaptureSession oldSession;
        final ImageReader oldJpeg, oldRaw;
        final PrimaryRefreshCallback callback;
        CameraCaptureSession configuredSession;
        boolean previewReady, readyPosted;
        PrimaryRefresh(CameraDevice camera, CameraCaptureSession session, ImageReader jpeg, ImageReader raw,
                       PrimaryRefreshCallback callback) {
            this.camera = camera; oldSession = session; oldJpeg = jpeg; oldRaw = raw;
            this.callback = callback;
        }
    }

    /** UI-owned continuation before autofocus, never invoked from CameraBackground. */
    public interface PrimaryRefreshCallback {
        boolean isCurrent();
        void onReady();
        void onFailed();
    }

    /** Caller holds background_camera_lock. */
    private void clearPrimaryTimeoutWatchdog() {
        if (armedPrimaryTimeout != null) armedPrimaryTimeout.deadlineGate.cancel();
        if (primaryTimeoutUi != null && primaryTimeoutWatchdog != null)
            primaryTimeoutUi.removeCallbacks(primaryTimeoutWatchdog);
        primaryTimeoutUi = null;
        primaryTimeoutWatchdog = null;
        armedPrimaryTimeout = null;
    }

    /** Only the actual submitted exact still on an untouched isolation generation can arm this. */
    private void armPrimaryTimeout(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
        clearPrimaryTimeoutWatchdog();
        final PrimaryTimeout timeout = new PrimaryTimeout(exact, camera, captureSession, imageReader, imageReaderRaw,
                picture_cb, take_picture_error_cb, SystemClock.elapsedRealtime() + PRIMARY_TIMEOUT_MS);
        armedPrimaryTimeout = timeout;
        strictFreshRawOwner = exact;
        primaryTimeoutUi = new Handler(Looper.getMainLooper());
        primaryTimeoutWatchdog = () -> primaryTimeoutReached(timeout);
        primaryTimeoutUi.postDelayed(primaryTimeoutWatchdog, PRIMARY_TIMEOUT_MS);
    }

    // Caller holds background_camera_lock. A cancelled watchdog is not permission to reuse FIFO.
    private void disarmFreshTimeoutWithoutTerminal(PrimaryTimeout timeout) {
        clearPrimaryTimeoutWatchdog();
        if (strictFreshRawOwner == timeout.exact && onRawImageAvailableListener != null
                && onRawImageAvailableListener.sourceReader == timeout.raw)
            onRawImageAvailableListener.rejectFreshOwned(timeout.exact);
    }

    private void primaryTimeoutReached(PrimaryTimeout timeout) {
        if (!timeout.picture.isPrimaryCapturePending(timeout.exact)) {
            synchronized (background_camera_lock) {
                if (armedPrimaryTimeout == timeout) disarmFreshTimeoutWithoutTerminal(timeout);
            }
            return;
        }
        final RawImage controllerRaw;
        synchronized (background_camera_lock) {
            if (armedPrimaryTimeout != timeout) return;
            if (freshIsolationCapture != timeout.exact || !currentPrimaryOwner(timeout.exact)
                    || camera != timeout.camera || captureSession != timeout.session
                    || imageReader != timeout.jpeg || imageReaderRaw != timeout.raw || app_is_paused) {
                disarmFreshTimeoutWithoutTerminal(timeout);
                return;
            }
            long now = SystemClock.elapsedRealtime();
            long remaining = timeout.deadlineGate.remainingMs(now);
            if (remaining > 0) {
                primaryTimeoutUi.postDelayed(primaryTimeoutWatchdog, remaining);
                return;
            }
            if (!timeout.deadlineGate.claim(primaryIdentity, now)) {
                disarmFreshTimeoutWithoutTerminal(timeout);
                return;
            }
            clearPrimaryTimeoutWatchdog();
            pendingPrimaryTimeout = timeout;
            isolationSessionFenced = true;
            // No new app/saver transfer after this claim. Already detached RAW is tracked separately.
            controllerRaw = pending_raw_image;
            pending_raw_image = null;
            picture_cb = null;
            take_picture_error_cb = null;
            jpeg_todo = raw_todo = done_all_captures = false;
            if (onRawImageAvailableListener != null) onRawImageAvailableListener.clear();
            cancelPrimaryIdentity();
            primaryIdentity = null;
            isolationFresh = isolationFreshReserved = false;
            freshIsolationCapture = null; strictFreshRawOwner = null;
            requestIsolationRefresh();
        }
        if (controllerRaw != null) controllerRaw.close();
        timeout.handled = timeout.picture.onPrimaryCaptureTimedOut(timeout.exact);
        // UI terminal is bounded independently of the camera handler. Do not retire readers while
        // a result callback already executing on CameraBackground may still own the old session.
        final Handler background = handler;
        if (background == null || !background.post(() -> new Handler(Looper.getMainLooper()).post(
                () -> finishPrimaryTimeout(timeout)))) {
            Log.w(TAG, "exact primary timeout: camera callback drain unavailable; recovery quarantined");
        }
    }

    private void finishPrimaryTimeout(PrimaryTimeout timeout) {
        if (!timeout.picture.isPrimaryTerminalOwner(timeout.exact)) {
            synchronized (background_camera_lock) {
                if (pendingPrimaryTimeout == timeout) pendingPrimaryTimeout = null;
            }
            return;
        }
        final PrimaryRawRecovery recovery;
        synchronized (background_camera_lock) {
            if (pendingPrimaryTimeout != timeout) return;
            if (camera != timeout.camera || captureSession != timeout.session
                    || imageReader != timeout.jpeg || imageReaderRaw != timeout.raw || app_is_paused) {
                pendingPrimaryTimeout = null;
                return;
            }
            Object closedEpoch = closeCaptureSession();
            // The W13 hyperfocal helper can have altered preview-builder focus settings.
            // Restore its saved state after old session close, before fresh preview starts.
            if (lumiaHyperfocalTarget != null) {
                lumiaRestoreFocus();
                if (previewBuilder != null) {
                    camera_settings.setFocusMode(previewBuilder);
                    camera_settings.setFocusDistance(previewBuilder);
                }
            }
            recovery = outstandingExactRaw(timeout.raw)
                    ? new PrimaryRawRecovery(closedEpoch, camera, timeout.raw) : null;
            waitingPrimaryRawLease = recovery;
            if (recovery != null) recovery.resume = () -> {
                if (timeout.handled) timeout.picture.onPrimaryTimeoutRecovered(timeout.exact);
                else if (timeout.error != null) timeout.error.onError();
            };
        }
        if (recovery != null) maybeResumePrimaryRawRecovery();
        else if (timeout.picture.isPrimaryTerminalOwner(timeout.exact)) {
            if (timeout.handled) timeout.picture.onPrimaryTimeoutRecovered(timeout.exact);
            else if (timeout.error != null) timeout.error.onError();
        }
    }

    // Caller holds background_camera_lock.
    private void requestIsolationRefresh() {
        if (imageReader != null && isolationJpeg == imageReader && isolationRaw == imageReaderRaw)
            isolationNeedsRefresh = true;
    }

    // Caller holds background_camera_lock.
    private boolean isolationRawHeld() {
        for (java.util.Iterator<RawImage> it = isolationHeldRaws.iterator(); it.hasNext();)
            if (it.next().isClosed()) it.remove();
        return !isolationHeldRaws.isEmpty() || outstandingExactRaw(imageReaderRaw);
    }

    private boolean exactPrimaryEligible() {
        return "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                && LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_primary")
                && LumiaWindowsArc.enabled(context) && jpegOnlyStandard && !previewIsVideoMode
                && sessionType == SessionType.SESSIONTYPE_NORMAL && lumiaSession == LUMIA_SESSION_DEFAULT
                && !zslStandard && !onceSession && burst_type == BurstType.BURSTTYPE_NONE
                && !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive
                && lumia_fnf_request == null && !net.sourceforge.opencamera.LumiaLivingImage.wanted
                && !camera_settings.has_iso && "flash_off".equals(camera_settings.flash_value)
                && imageReader != null && imageReaderRaw != null && raw_todo && picture_cb != null;
    }

    private ImageReader imageReaderRaw;
    private OnImageAvailableListener onImageAvailableListener;
    private OnRawImageAvailableListener onRawImageAvailableListener;
    private PictureCallback picture_cb;
    private boolean jpeg_todo; // whether we are still waiting for JPEG images
    private boolean raw_todo; // whether we are still waiting for RAW images
    private boolean done_all_captures; // whether we've received the capture for the image (or all images if a burst)
    //private CaptureRequest pending_request_when_ready;
    // Optional bounded trace. Access under background_camera_lock, except the image
    // listener's volatile generation snapshot before Image.close().
    private volatile LumiaNrExposureTrace lumiaNrExposureTrace;
    private static final class LumiaNrExposureTrace {
        final CameraCaptureSession session;
        final ImageReader reader;
        final CaptureRequest request, lastRequest;
        int sequence = -1; // assigned only after successful captureBurst, under lock
        final LumiaNrExposure pairs;
        LumiaNrExposureTrace(CameraCaptureSession session, ImageReader reader,
                             CaptureRequest request, CaptureRequest lastRequest,
                             int expected) {
            this.session = session;
            this.reader = reader;
            this.request = request;
            this.lastRequest = lastRequest;
            this.pairs = new LumiaNrExposure(expected);
        }
    }

    private void logNrExposure(LumiaNrExposureTrace trace) {
        final String report = trace.pairs.summary();
        if (report != null) {
            Log.i(TAG, "stock NR applied exposure " + report);
            lumiaNrExposureTrace = null;
        }
    }

    private int n_burst; // number of expected (remaining) burst JPEG images in this capture
    private int n_burst_taken; // number of burst JPEG images taken so far in this capture
    private int n_burst_total; // total number of expected burst images in this capture (if known) (same for JPEG and RAW)
    private int n_burst_raw; // number of expected (remaining) burst RAW images in this capture
    private boolean burst_single_request; // if true then the burst images are returned in a single call to onBurstPictureTaken(), if false, then multiple calls to onPictureTaken() are made as soon as the image is available
    private final List<byte []> pending_burst_images = new ArrayList<>(); // burst images that have been captured so far, but not yet sent to the application
    private final List<RawImage> pending_burst_images_raw = new ArrayList<>();
    private List<CaptureRequest> slow_burst_capture_requests; // the set of burst capture requests - used when not using captureBurst() (e.g., when use_expo_fast_burst==false, or for focus bracketing)
    private long slow_burst_start_ms = 0; // time when burst started (used for measuring performance of captures when not using captureBurst())
    private RawImage pending_raw_image; // used to ensure that when taking JPEG+RAW, the JPEG picture callback is called first (only used for non-burst cases)
    private ErrorCallback take_picture_error_cb;
    private boolean want_video_high_speed;
    private boolean is_video_high_speed; // whether we're actually recording in high speed
    private List<int[]> ae_fps_ranges;
    private List<int[]> hs_fps_ranges;
    //private ImageReader previewImageReader;
    private SurfaceTexture texture;
    private Surface surface_texture;
    private HandlerThread thread;
    private Handler handler;
    private Executor executor;
    private Surface video_recorder_surface;

    private int preview_width;
    private int preview_height;
    
    private int picture_width;
    private int picture_height;
    
    private static final int STATE_NORMAL = 0;
    private static final int STATE_WAITING_AUTOFOCUS = 1;
    private static final int STATE_WAITING_PRECAPTURE_START = 2;
    private static final int STATE_WAITING_PRECAPTURE_DONE = 3;
    private static final int STATE_WAITING_FAKE_PRECAPTURE_START = 4;
    private static final int STATE_WAITING_FAKE_PRECAPTURE_DONE = 5;
    private int state = STATE_NORMAL;
    private long precapture_state_change_time_ms = -1; // time we changed state for precapture modes
    private static final long precapture_start_timeout_c = 2000;
    private static final long precapture_done_timeout_c = 3000;
    /* Lumia: the AIS AEC runs the pre-flash only after the LED-assisted AF scan
     * ends (AEC waits on DO_LED_EST_FOR_AF). In a dark room the scan runs at 15 fps
     * and takes 4-5 s; giving up after 3 s fired the main flash at the ambient
     * exposure (overexposed photos). Wait for the real end of precapture. */
    private static final long lumia_precapture_done_timeout_c = 10000;
    private int lumia_precapture_out_frames = 0;
    private long lumia_precapture_last_frame = -1;
    private LumiaPrecapture lumiaPrecapture;
    private final LumiaFlashSettle lumiaFlashSettle = new LumiaFlashSettle();
    private volatile LumiaSettleWait lumiaSettleWait; // non-null while a flash photo waits for AE, before its precapture

    private static final class LumiaSettleWait {
        final boolean ambientDone; // the no-flash frame has been taken, only the precapture is left
        LumiaSettleWait(boolean ambientDone) { this.ambientDone = ambientDone; }
    }
    private CaptureRequest lumiaPrecaptureStart;
    private boolean lumiaFreshFlashStill;
    private boolean lumiaFlashTrace;
    private boolean lumiaNativeStillFallback;
    private boolean lumiaLongAf;
    private volatile boolean lumia_order_fnf;
    private volatile long lumia_fnf_capture = -1;
    private boolean lumia_skip_auto_flash;
    private LumiaWindowsArc.BracketFrame[] lumia_capture_plan;

    private volatile boolean windowsFlashSchedule;
    private volatile boolean windowsFastStill;
    private volatile boolean windowsFastVideo;
    private volatile boolean windowsStillLsc;
    private volatile boolean windowsRearStill;
    // Access under background_camera_lock, tied to the current Camera2 session.
    private long fastAutoConvergedMs = -1;

    public boolean windowsFastStill() {
        return windowsFastStill;
    }

    private boolean recentFastAutoConvergence() {
        return fastAutoConvergedMs >= 0
                && SystemClock.elapsedRealtime() - fastAutoConvergedMs <= 250;
    }

    public boolean windowsFastVideo() {
        return windowsFastVideo;
    }

    private boolean guardLumiaFlash() {
        return "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                && !previewIsVideoMode && burst_type == BurstType.BURSTTYPE_NONE
                && (LumiaWindowsArc.flag("persist.debug.lumia.flash_guard") || windowsFlashSchedule);
    }


    private boolean use_fake_precapture; // see CameraController.setUseCamera2FakeFlash() for details - this is the user/application setting, see use_fake_precapture_mode for whether fake precapture is enabled (as we may do this for other purposes, e.g., front screen flash)
    private boolean use_fake_precapture_mode; // true if either use_fake_precapture is true, or we're temporarily using fake precapture mode (e.g., for front screen flash or exposure bracketing)
    private boolean fake_precapture_torch_performed; // whether we turned on torch to do a fake precapture
    private boolean fake_precapture_torch_focus_performed; // whether we turned on torch to do an autofocus, in fake precapture mode
    private boolean fake_precapture_use_flash; // whether we decide to use flash in auto mode (if fake_precapture_use_autoflash_time_ms != -1)
    private long fake_precapture_use_flash_time_ms = -1; // when we last checked to use flash in auto mode

    private ContinuousFocusMoveCallback continuous_focus_move_callback;
    
    private final MediaActionSound media_action_sound = new MediaActionSound();
    private final int shutter_click_sound; // which sound to use for shutter click
    private boolean sounds_enabled = true;

    private boolean has_received_frame;
    private boolean capture_result_is_ae_scanning;
    private CaptureRequest lumia_fnf_request; // Lumia Dynamic Flash no-flash request of the current still, or null
    private long lumia_ambient_exposure = -1, lumia_ambient_frame = -1; // preview AE before pre-flash
    private int lumia_ambient_iso = -1;
    private Integer capture_result_ae; // latest ae_state, null if not available
    private boolean is_flash_required; // whether capture_result_ae suggests FLASH_REQUIRED? Or in neither FLASH_REQUIRED nor CONVERGED, this stores the last known result
    private boolean modified_from_camera_settings;
        // if modified_from_camera_settings set to true, then we've temporarily requested captures with settings such as
        // exposure modified from the normal ones in camera_settings
    private boolean capture_result_has_white_balance_rggb;
    private RggbChannelVector capture_result_white_balance_rggb;
    private boolean capture_result_has_iso;
    private int capture_result_iso;
    private boolean capture_result_has_exposure_time;
    private long capture_result_exposure_time;
    private boolean capture_result_has_frame_duration;
    private long capture_result_frame_duration;
    private boolean capture_result_has_focus_distance;
    private float capture_result_focus_distance;
    private boolean capture_result_has_aperture;
    private float capture_result_aperture;
    /*private boolean capture_result_has_focus_distance;
    private float capture_result_focus_distance_min;
    private float capture_result_focus_distance_max;*/
    /** Even if using long exposure, we want to set a maximum for the preview to avoid very low
     *  frame rates.
     *  Originally this was 1/12s, but I think we can get away with 1/5s - for this range, having
     *  a WYSIWYG preview is probably still better than the reduced framerate. Also as a side-benefit,
     *  it reduces the impact of the Samsung Galaxy Android 11 bug where manual exposure is ignored if
     *  different to the preview.
     */
    final static long max_preview_exposure_time_c = 1000000000L/5;

    private void resetCaptureResultInfo() {
        capture_result_is_ae_scanning = false;
        capture_result_ae = null;
        is_flash_required = false;
        capture_result_has_white_balance_rggb = false;
        capture_result_has_iso = false;
        capture_result_has_exposure_time = false;
        capture_result_has_frame_duration = false;
        capture_result_has_focus_distance = false;
        capture_result_has_aperture = false;
    }

    /* Callback to be called when we receive a capture with tag RUN_POST_CAPTURE.
     */
    private abstract static class PostCapture {
        public abstract void call() throws CameraAccessException;
    }
    private PostCapture run_post_capture;

    private enum RequestTagType {
        RUN_POST_CAPTURE, // calls run_post_capture.call(), , if run_post_capture!=null
        CAPTURE, // request is either for a regular non-burst capture, or the last of a burst capture sequence
        CAPTURE_BURST_IN_PROGRESS // request is for a burst capture, but isn't the last of the burst capture sequence
        //NONE // should be treated the same as if no tag had been set on the request - but allows the request tag type to be changed later
    }

    /* The class that we use for setTag() and getTag() for capture requests.
       We use this class instead of assigning the RequestTagType directly, so we can modify it
       (even though CaptureRequest only has a getTag() method).
     */
    private static class RequestTagObject {
        private RequestTagType type;
        private boolean managedPrimary; // permanently marks the submitted ordinary request, under background_camera_lock

        private RequestTagObject(RequestTagType type) {
            this.type = type;
        }

        private RequestTagType getType() {
            return type;
        }

        private void setType(RequestTagType type) {
            this.type = type;
        }
    }

    private final static int min_white_balance_temperature_c = 1000;
    private final static int max_white_balance_temperature_c = 15000;

    private boolean hasCaptureSession() {
        if( camera == null ) // capture session shouldn't be started if camera not opened, but check just in case
            return false;
        if( sessionType == SessionType.SESSIONTYPE_EXTENSION )
            return extensionSession != null;
        return captureSession != null;
    }

    private void BLOCK_FOR_EXTENSIONS() {
        if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
            throw new RuntimeException("not supported for extension session");
        }
    }

    /** Returns whether the current session type is for extension session.
     */
    boolean isExtensionSession() {
        return ( sessionType == SessionType.SESSIONTYPE_EXTENSION );
    }

    static RggbChannelVector convertTemperatureToRggbVector(int temperature_kelvin) {
        float [] rggb = convertTemperatureToRggb(temperature_kelvin);
        return new RggbChannelVector(rggb[0], rggb[1], rggb[2], rggb[3]);
    }

    /** Converts a white balance temperature to red, green even, green odd and blue components.
     */
    public static float [] convertTemperatureToRggb(int temperature_kelvin) {
        float temperature = temperature_kelvin / 100.0f;
        float red;
        float green;
        float blue;

        if( temperature <= 66 ) {
            red = 255;
        }
        else {
            red = temperature - 60;
            red = (float)(329.698727446 * (Math.pow(red, -0.1332047592)));
            if( red < 0 )
                red = 0;
            if( red > 255 )
                red = 255;
        }

        if( temperature <= 66 ) {
            green = temperature;
            green = (float)(99.4708025861 * Math.log(green) - 161.1195681661);
            if( green < 0 )
                green = 0;
            if( green > 255 )
                green = 255;
        }
        else {
            green = temperature - 60;
            green = (float)(288.1221695283 * (Math.pow(green, -0.0755148492)));
            if (green < 0)
                green = 0;
            if (green > 255)
                green = 255;
        }

        if( temperature >= 66 )
            blue = 255;
        else if( temperature <= 19 )
            blue = 0;
        else {
            blue = temperature - 10;
            blue = (float)(138.5177312231 * Math.log(blue) - 305.0447927307);
            if( blue < 0 )
                blue = 0;
            if( blue > 255 )
                blue = 255;
        }

        if( MyDebug.LOG ) {
            Log.d(TAG, "red: " + red);
            Log.d(TAG, "green: " + green);
            Log.d(TAG, "blue: " + blue);
        }

        red = (red/255.0f);
        green = (green/255.0f);
        blue = (blue/255.0f);

        red = RGBtoGain(red);
        green = RGBtoGain(green);
        blue = RGBtoGain(blue);
        if( MyDebug.LOG ) {
            Log.d(TAG, "red gain: " + red);
            Log.d(TAG, "green gain: " + green);
            Log.d(TAG, "blue gain: " + blue);
        }

        return new float[]{red,green/2,green/2,blue};
    }

    private static float RGBtoGain(float value) {
        final float max_gain_c = 10.0f;
        if( value < 1.0e-5f ) {
            return max_gain_c;
        }
        value = 1.0f/value;
        value = Math.min(max_gain_c, value);
        return value;
    }

    public static int convertRggbVectorToTemperature(RggbChannelVector rggbChannelVector) {
        return convertRggbToTemperature(new float[]{rggbChannelVector.getRed(), rggbChannelVector.getGreenEven(), rggbChannelVector.getGreenOdd(), rggbChannelVector.getBlue()});
    }

    /** Converts a red, green even, green odd and blue components to a white balance temperature.
     *  Note that this is not necessarily an inverse of convertTemperatureToRggb, since many rggb
     *  values can map to the same temperature.
     */
    public static int convertRggbToTemperature(float [] rggb) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "temperature:");
            Log.d(TAG, "    red: " + rggb[0]);
            Log.d(TAG, "    green even: " + rggb[1]);
            Log.d(TAG, "    green odd: " + rggb[2]);
            Log.d(TAG, "    blue: " + rggb[3]);
        }
        float red = rggb[0];
        float green_even = rggb[1];
        float green_odd = rggb[2];
        float blue = rggb[3];
        float green = (green_even + green_odd);

        red = GaintoRGB(red);
        green = GaintoRGB(green);
        blue = GaintoRGB(blue);

        red *= 255.0f;
        green *= 255.0f;
        blue *= 255.0f;

        int red_i = (int)(red+0.5f);
        int green_i = (int)(green+0.5f);
        int blue_i = (int)(blue+0.5f);
        int temperature;
        if( red_i == blue_i ) {
            temperature = 6600;
        }
        else if( red_i > blue_i ) {
            // temperature <= 6600
            float t_g = (float)( 100 * Math.exp((green + 161.1195681661) / 99.4708025861) );
            if( blue_i == 0 ) {
                temperature = (int)(t_g+0.5f);
            }
            else {
                float t_b = (float)( 100 * (Math.exp((blue + 305.0447927307) / 138.5177312231) + 10) );
                temperature = (int)((t_g + t_b)/2+0.5f);
            }
        }
        else {
            // temperature >= 6600
            if( red_i <= 1 || green_i <= 1 ) {
                temperature = max_white_balance_temperature_c;
            }
            else {
                float t_r = (float)(100 * (Math.pow(red / 329.698727446, 1.0 / -0.1332047592) + 60.0));
                float t_g = (float)(100 * (Math.pow(green / 288.1221695283, 1.0 / -0.0755148492) + 60.0));
                temperature = (int)((t_r + t_g)/2+0.5f);
            }
        }
        temperature = Math.max(temperature, min_white_balance_temperature_c);
        temperature = Math.min(temperature, max_white_balance_temperature_c);
        if( MyDebug.LOG ) {
            Log.d(TAG, "    temperature: " + temperature);
        }
        return temperature;
    }

    private static float GaintoRGB(float value) {
        if( value <= 1.0f ) {
            return 1.0f;
        }
        value = 1.0f/value;
        return value;
    }

    /** Issues the next slow burst capture, on a post delayed on the handler.
     */
    private void postNextSlowBurst() {
        if( MyDebug.LOG )
            Log.d(TAG, "postNextSlowBurst");
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if( MyDebug.LOG )
                    Log.d(TAG, "take picture after delay for next slow burst");
                if( hasCaptureSession() ) { // make sure camera wasn't released in the meantime
                    // check for imageQueueWouldBlock needed for focus bracketing
                    if( picture_cb.imageQueueWouldBlock(imageReaderRaw != null ? 1 : 0, 1) ) {
                        if( MyDebug.LOG ) {
                            Log.d(TAG, "...but wait for next bracket, as image queue would block");
                        }
                        handler.postDelayed(this, 100);
                        //throw new RuntimeException(); // test
                    }
                    else {
                        if( burst_type == BurstType.BURSTTYPE_FOCUS ) {
                            // For focus bracketing mode, we play the shutter sound per shot (so the user can tell when the sequence is complete).
                            // From a user mode, the gap between shots in focus bracketing mode makes this more analogous to the auto-repeat mode
                            // (at the Preview level), which makes the shutter sound per shot.

                            playSound(shutter_click_sound);
                        }
                        try {
                            captureSession.capture(slow_burst_capture_requests.get(n_burst_taken), previewCaptureCallback, handler);
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to take next focus bracket", e);
                            jpeg_todo = false;
                            raw_todo = false;
                            picture_cb = null;
                            if( take_picture_error_cb != null ) {
                                take_picture_error_cb.onError();
                                take_picture_error_cb = null;
                            }
                        }
                    }
                }
            }
        }, 500);
    }

    private class OnImageAvailableListener implements ImageReader.OnImageAvailableListener {
        private boolean skip_next_image = false; // whether to ignore the next image (used for dummy_capture_hack)

        @Override
        public void onImageAvailable(ImageReader reader) {
            final net.sourceforge.opencamera.LumiaPrimaryArcIdentity entryExact;
            final LumiaWindowsArc.ExactBracket entryBracket;
            final PictureCallback entryCallback;
            synchronized (background_camera_lock) {
                if ((isolationSessionFenced || freshIsolationCapture != null) && reader != imageReader) return;
                entryExact = primaryIdentity;
                entryBracket = exactBracket;
                entryCallback = picture_cb;
            }
            if( MyDebug.LOG )
                Log.d(TAG, "new still image available");
            if( picture_cb == null || !jpeg_todo ) {
                // in theory this shouldn't happen - but if this happens, still free the image to avoid risk of memory leak,
                // or strange behaviour where an old image appears when the user next takes a photo
                Log.e(TAG, "no picture callback available");
                Image image = reader.acquireNextImage();
                if( image != null )
                    image.close();
                return;
            }
            if( skip_next_image ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "skipping image");
                skip_next_image = false;
                Image image = reader.acquireNextImage();
                if( image != null )
                    image.close();
                return;
            }

            List<byte []> single_burst_complete_images = null;
            boolean call_takePhotoPartial = false;
            boolean call_takePhotoCompleted = false;

            Image image = reader.acquireNextImage();
            if( image == null ) {
                // can happen if camera closed whilst taking photo - this happens in testTakePhotoAutoFocusReleaseDuringPhoto() on Pixel 6 Pro
                Log.e(TAG, "onImageAvailable: image is null");
                return;
            }
            if( MyDebug.LOG )
                Log.d(TAG, "image timestamp: " + image.getTimestamp());
            final long exactImageNs = image.getTimestamp();
            final LumiaNrExposureTrace nrTrace = lumiaNrExposureTrace;
            final long nrImageNs = nrTrace != null && nrTrace.reader == reader
                    ? image.getTimestamp() : 0L;
            ByteBuffer buffer = image.getPlanes()[0].getBuffer();
            byte [] bytes = new byte[buffer.remaining()];
            if( MyDebug.LOG )
                Log.d(TAG, "read " + bytes.length + " bytes");
            buffer.get(bytes);
            image.close();

            net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact = null;
            PictureCallback exactCallback = null;
            LumiaWindowsArc.ExactBracket dispatchBracket = null;
            PictureCallback dispatchBracketCallback = null;
            boolean detached = false;
            synchronized( background_camera_lock ) {
                if (entryExact != null) {
                    if (currentPrimaryOwner(entryExact)) {
                        exact = entryExact;
                        exactCallback = picture_cb;
                        exact.jpeg(CameraController2.this, captureSession, reader, imageReaderRaw,
                                exactCallback, bytes, exactImageNs);
                        if (exact.cancelled()) LumiaWindowsArc.cancelExact(exact);
                    } else if (primaryIdentity == entryExact && jpeg_todo && picture_cb != null
                            && picture_cb == entryCallback && reader == imageReader) {
                        // The session closed with this JPEG in flight: ARC loses the still, the
                        // user does not. Finish it as an unmarked, JPEG-only capture.
                        exact = entryExact;
                        exactCallback = picture_cb;
                        LumiaWindowsArc.cancelExact(exact);
                        clearPrimaryTimeoutWatchdog();
                        freshIsolationCapture = null; strictFreshRawOwner = null;
                        primaryIdentity = null;
                        detached = true;
                        raw_todo = false;
                        done_all_captures = true;
                        if (pending_raw_image != null) pending_raw_image.close();
                        pending_raw_image = null;
                        if (onRawImageAvailableListener != null) onRawImageAvailableListener.clear();
                    } else return;
                } else if (primaryIdentity != null) return; // callback started before this exact still
                if (entryBracket != null && exactBracket != entryBracket) return;
                if (exactBracket != null) {
                    dispatchBracket = exactBracket;
                    dispatchBracketCallback = picture_cb;
                    if (entryBracket != dispatchBracket || !currentExactBracketOwner(dispatchBracket)
                            || reader != imageReader || entryCallback != picture_cb)
                        LumiaWindowsArc.rejectExactBracket(dispatchBracket);
                    else dispatchBracket.jpeg(bytes, exactImageNs);
                }
                n_burst_taken++;
                if( MyDebug.LOG ) {
                    Log.d(TAG, "n_burst_taken is now: " + n_burst_taken);
                    Log.d(TAG, "n_burst: " + n_burst);
                    Log.d(TAG, "burst_single_request: " + burst_single_request);
                }
                // Stock NR uses one onPictureTaken callback per JPEG, not
                // the bracketing path's single onBurstPictureTaken callback.
                if (!burst_single_request && nrTrace != null && nrTrace == lumiaNrExposureTrace &&
                        nrTrace.reader == reader && nrTrace.session == captureSession) {
                    if (nrTrace.pairs.image(nrImageNs)) logNrExposure(nrTrace);
                    else lumiaNrExposureTrace = null;
                }
                if( burst_single_request ) {
                    pending_burst_images.add(bytes);
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "pending_burst_images size is now: " + pending_burst_images.size());
                    }
                    if( pending_burst_images.size() >= n_burst ) { // shouldn't ever be greater, but just in case
                        if( MyDebug.LOG )
                            Log.d(TAG, "all burst images available");
                        if( pending_burst_images.size() > n_burst ) {
                            Log.e(TAG, "pending_burst_images size " + pending_burst_images.size() + " is greater than n_burst " + n_burst);
                        }
                        // take a copy, so that we can clear pending_burst_images
                        single_burst_complete_images = new ArrayList<>(pending_burst_images);
                        // continued below after lock...
                    }
                    else {
                        if( MyDebug.LOG )
                            Log.d(TAG, "number of burst images is now: " + pending_burst_images.size());
                        call_takePhotoPartial = true;
                    }
                }
                // case for burst_single_request==false handled below
            }

            // need to call without a lock
            if( single_burst_complete_images != null ) {
                if (dispatchBracket != null) {
                    if (dispatchBracketCallback != null)
                        dispatchBracketCallback.onBurstPictureTaken(single_burst_complete_images, dispatchBracket);
                } else picture_cb.onBurstPictureTaken(single_burst_complete_images);
            }
            else if( !burst_single_request ) {
                if (exact != null) {
                    if (exactCallback != null) exactCallback.onPictureTaken(bytes, exact);
                } else picture_cb.onPictureTaken(bytes);
            }

            synchronized( background_camera_lock ) {
                if (exact != null && !detached && !currentPrimaryOwner(exact)) return;
                if (dispatchBracket != null && !currentExactBracketOwner(dispatchBracket)) return;
                if( single_burst_complete_images != null ) {
                    pending_burst_images.clear();

                    call_takePhotoCompleted = true;
                }
                else if( !burst_single_request ) {
                    n_burst--;
                    if( MyDebug.LOG )
                        Log.d(TAG, "n_burst is now " + n_burst);
                    if( burst_type == BurstType.BURSTTYPE_CONTINUOUS && !continuous_burst_requested_last_capture ) {
                        // even if n_burst is 0, we don't want to give up if we're still in continuous burst mode
                        // also note if we do have continuous_burst_requested_last_capture==true, we still check for
                        // n_burst==0 below (as there may have been more than one image still to be received)
                        if( MyDebug.LOG )
                            Log.d(TAG, "continuous burst mode still in progress");
                        call_takePhotoPartial = true;
                    }
                    else if( n_burst == 0 ) {
                        call_takePhotoCompleted = true;
                    }
                    else {
                        call_takePhotoPartial = true;
                    }
                }
            }

            // need to call outside of lock (because they can lead to calls to external callbacks)
            if( call_takePhotoPartial ) {
                takePhotoPartial();
            }
            else if( call_takePhotoCompleted ) {
                takePhotoCompleted();
            }

            if( MyDebug.LOG )
                Log.d(TAG, "done onImageAvailable");
        }

        /** Called when an image has been received, but we're in a burst mode, and not all images have
         *  been received.
         */
        private void takePhotoPartial() {
            if( MyDebug.LOG )
                Log.d(TAG, "takePhotoPartial");
            BLOCK_FOR_EXTENSIONS(); // not supported for extension sessions

            ErrorCallback push_take_picture_error_cb = null;

            synchronized( background_camera_lock ) {
                if( slow_burst_capture_requests != null ) {
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "need to execute the next capture");
                        Log.d(TAG, "time since start: " + (System.currentTimeMillis() - slow_burst_start_ms));
                    }
                    if( burst_type != BurstType.BURSTTYPE_FOCUS ) {
                        /*try {
                            if( hasCaptureSession() ) { // make sure camera wasn't released in the meantime
                                captureSession.capture(slow_burst_capture_requests.get(n_burst_taken), previewCaptureCallback, handler);
                            }
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to take next burst", e);
                            jpeg_todo = false;
                            raw_todo = false;
                            picture_cb = null;
                            push_take_picture_error_cb = take_picture_error_cb;
                        }*/
                        // see note in takePictureBurstBracketing() for why we also set preview for slow burst with expo bracketing -
                        // helps Samsung Galaxy devices
                        if( previewBuilder != null ) { // make sure camera wasn't released in the meantime
                            try {
                                long exposure_time = slow_burst_capture_requests.get(n_burst_taken).get(CaptureRequest.SENSOR_EXPOSURE_TIME);
                                if( MyDebug.LOG ) {
                                    Log.d(TAG, "prepare preview for next exposure: " + exposure_time);
                                }
                                previewBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure_time);

                                setRepeatingRequest(previewBuilder.build());
                            }
                            catch(CameraAccessException e) {
                                MyDebug.logStackTrace(TAG, "failed to take set exposure for next expo bracketing burst", e);
                                jpeg_todo = false;
                                raw_todo = false;
                                picture_cb = null;
                                push_take_picture_error_cb = take_picture_error_cb;
                            }
                            postNextSlowBurst();
                        }
                    }
                    else if( previewBuilder != null ) { // make sure camera wasn't released in the meantime
                        if( MyDebug.LOG )
                            Log.d(TAG, "focus bracketing");

                        if( !focus_bracketing_in_progress ) {
                            if( MyDebug.LOG )
                                Log.d(TAG, "focus bracketing was cancelled");
                            // ideally we'd stop altogether, but instead we take one last shot, so that we can mark it with the
                            // RequestTagType.CAPTURE tag, so onCaptureCompleted() is called knowing it's for the last image
                            if( MyDebug.LOG ) {
                                Log.d(TAG, "slow_burst_capture_requests size was: " + slow_burst_capture_requests.size());
                                Log.d(TAG, "n_burst size was: " + n_burst);
                                Log.d(TAG, "n_burst_taken: " + n_burst_taken);
                            }
                            slow_burst_capture_requests.subList(n_burst_taken+1, slow_burst_capture_requests.size()).clear(); // resize to n_burst_taken
                            // if burst_single_request==true, n_burst is constant and we stop when pending_burst_images.size() >= n_burst
                            // if burst_single_request==false, n_burst counts down and we stop when n_burst==0
                            if( burst_single_request ) {
                                n_burst = slow_burst_capture_requests.size();
                                if( n_burst_raw > 0 ) {
                                    n_burst_raw = slow_burst_capture_requests.size();
                                }
                            }
                            else {
                                n_burst = 1;
                                if( n_burst_raw > 0 ) {
                                    n_burst_raw = 1;
                                }
                            }
                            if( MyDebug.LOG ) {
                                Log.d(TAG, "size is now: " + slow_burst_capture_requests.size());
                                Log.d(TAG, "n_burst is now: " + n_burst);
                                Log.d(TAG, "n_burst_raw is now: " + n_burst_raw);
                            }
                            RequestTagObject requestTag = (RequestTagObject)slow_burst_capture_requests.get(slow_burst_capture_requests.size()-1).getTag();
                            requestTag.setType(RequestTagType.CAPTURE);
                        }

                        // code for focus bracketing
                        try {
                            float focus_distance = slow_burst_capture_requests.get(n_burst_taken).get(CaptureRequest.LENS_FOCUS_DISTANCE);
                            if( MyDebug.LOG ) {
                                Log.d(TAG, "prepare preview for next focus_distance: " + focus_distance);
                            }
                            previewBuilder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF);
                            previewBuilder.set(CaptureRequest.LENS_FOCUS_DISTANCE, focus_distance);

                            setRepeatingRequest(previewBuilder.build());
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to take set focus distance for next focus bracketing burst", e);
                            jpeg_todo = false;
                            raw_todo = false;
                            picture_cb = null;
                            push_take_picture_error_cb = take_picture_error_cb;
                        }
                        postNextSlowBurst();
                    }
                }
            }

            // need to call callbacks without a lock
            if( push_take_picture_error_cb != null ) {
                push_take_picture_error_cb.onError();
            }
        }

        /** Called when an image has been received, but either we're not in a burst mode, or we are
         *  but all images have been received.
         */
        private void takePhotoCompleted() {
            if( MyDebug.LOG )
                Log.d(TAG, "takePhotoCompleted");
            // need to set jpeg_todo to false before calling onCompleted, as that may reenter CameraController to take another photo (if in auto-repeat burst mode) - see testTakePhotoRepeat()
            synchronized( background_camera_lock ) {
                jpeg_todo = false;
            }
            checkImagesCompleted();
        }
    }

    // A single, recent result, never AF and AE from different frames.
    private volatile long fastFocusedNs;
    static boolean stableForStill(Integer af, Integer ae, Integer mode, Integer flash, Integer aeMode) {
        return af != null && ae != null && mode != null && flash != null && aeMode != null
                && mode == CaptureResult.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                && flash == CaptureResult.FLASH_MODE_OFF && aeMode == CaptureResult.CONTROL_AE_MODE_ON
                && (af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED)
                && (ae == CaptureResult.CONTROL_AE_STATE_CONVERGED || ae == CaptureResult.CONTROL_AE_STATE_LOCKED);
    }

    // W13: focus state for the Windows-like assure-focus before a still.
    public static final int LUMIA_FOCUS_FOCUSED = 0, LUMIA_FOCUS_SEARCHING = 1, LUMIA_FOCUS_FAILED = 2;
    private volatile Integer lumiaLastAfState;
    private long lumiaAfTimeoutMs; // 0: the ordinary autofocus timeouts

    static int lumiaFocusStateOf(Integer af) {
        if( af == null ) return LUMIA_FOCUS_FOCUSED; // no AF: Windows treats unsupported as focused
        if( af == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || af == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED )
            return LUMIA_FOCUS_FOCUSED;
        if( af == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN || af == CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN )
            return LUMIA_FOCUS_SEARCHING;
        return LUMIA_FOCUS_FAILED;
    }

    public int lumiaFocusState() {
        return lumiaFocusStateOf(lumiaLastAfState);
    }

    /** autoFocus() with its own time limit. */
    public void lumiaAutoFocus(AutoFocusCallback cb, long timeoutMs) {
        synchronized( background_camera_lock ) {
            autoFocus(cb, true);
            lumiaAfTimeoutMs = timeoutMs;
        }
    }

    public boolean skipStableAf() {
        long age = System.nanoTime()-fastFocusedNs;
        return age >= 0 && age <= 250000000L && fastFocusedNs != 0
                && "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                && !previewIsVideoMode && sessionType == SessionType.SESSIONTYPE_NORMAL
                && state == STATE_NORMAL && !camera_settings.has_iso && !fake_precapture_torch_performed
                && burst_type == BurstType.BURSTTYPE_NONE && !lumia_auto_hdr_capture
                && "flash_off".equals(camera_settings.flash_value)
                && (LumiaWindowsArc.fastShot() || android.preference.PreferenceManager
                    .getDefaultSharedPreferences(context).getBoolean("lumia_fastshot", false));
    }

    private boolean lumiaFlashAf() {
        String flash = camera_settings.flash_value;
        return flash != null && !flash.equals("flash_off") && !flash.contains("torch") && !flash.contains("frontscreen");
    }

    /** Takes the pending autofocus callback, so that it can only be called once. Call it without the lock. */
    private AutoFocusCallback takeAutofocusCallback(Integer af_state, boolean cancelled) {
        synchronized( background_camera_lock ) {
            AutoFocusCallback cb = autofocus_cb;
            autofocus_cb = null;
            autofocus_time_ms = -1;
            capture_follows_autofocus_hint = false;
            if( cb != null && lumiaShutterWaitNs != 0 ) {
                Log.i(TAG, "LUMIA_SHUTTER_WAIT waitedMs=" + (System.nanoTime()-lumiaShutterWaitNs)/1000000 + " af=" + af_state
                        + " reason=" + (cancelled ? "cancelled" : LumiaShutterWait.stable(af_state) ? "focused" : "timeout"));
            }
            lumiaShutterWaitNs = 0;
            return cb;
        }
    }

    /** Call before autoFocus(cb, true) for a still photo in continuous focus mode. If true, the AF is not
     *  stable: the next autoFocus() waits for it (see LumiaShutterWait).
     */
    public boolean lumiaShutterWaitStart() {
        synchronized( background_camera_lock ) {
            lumiaShutterWaitNs = 0;
            if( !"talkman".equals(Build.DEVICE) || !"0".equals(cameraIdS) || previewIsVideoMode
                    || sessionType != SessionType.SESSIONTYPE_NORMAL || burst_type == BurstType.BURSTTYPE_CONTINUOUS
                    || !hasCaptureSession() )
                return false;
            Integer focus_mode = previewBuilder.get(CaptureRequest.CONTROL_AF_MODE);
            if( focus_mode == null || focus_mode != CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                    || !LumiaWindowsArc.flag("persist.debug.lumia.shutterwait") )
                return false;
            long now = System.nanoTime();
            if( LumiaShutterWait.stable(lumiaAfState) && now - lumiaAfStateNs <= 250000000L )
                return false;
            if( zslHistory != null ) {
                lumiaDropZslFrame();
            }
            lumiaShutterWaitNs = now;
            return true;
        }
    }

    /** A photo waits for focus: the frame selected at the press may be blurred, take a fresh one. */
    public void lumiaDropZslFrame() {
        synchronized( background_camera_lock ) {
            if( zslHistory == null )
                return;
            if( zslTime == 0 )
                zslPress(0); // reserve now, so takePicture() doesn't select an old frame later
            if( zslSelected != null )
                zslSelected.raw.close();
            zslSelected = null;
        }
    }

    // re16.cafwait: lens at the hyperfocal distance for one still, see LumiaAssureFocus.
    private Float lumiaHyperfocalTarget; // non-null: lumiaRestoreFocus() has something to undo
    private boolean lumiaSavedHasAfMode;
    private int lumiaSavedAfMode;
    private float lumiaSavedFocusDistance;
    private int lumiaAtRestFrames;

    /** LENS_FOCUS_DISTANCE for the hyperfocal distance, or null if the camera can't be set to it. */
    public Float lumiaHyperfocalDistance() {
        if( !permitsFocusDistanceRequest() )
            return null;
        int[] modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES);
        boolean off = false;
        if( modes != null ) {
            for(int mode : modes)
                off |= mode == CameraMetadata.CONTROL_AF_MODE_OFF;
        }
        return LumiaAssureFocus.usableHyperfocal(characteristics.get(CameraCharacteristics.LENS_INFO_HYPERFOCAL_DISTANCE),
                characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE), off);
    }

    /** AF off and the lens at the hyperfocal distance, for preview and still, until
     *  lumiaRestoreFocus(). False: nothing was changed. */
    public boolean lumiaSetHyperfocal() {
        synchronized( background_camera_lock ) {
            Float target = lumiaHyperfocalDistance();
            if( target == null || !hasCaptureSession() || lumiaHyperfocalTarget != null )
                return false;
            lumiaSavedHasAfMode = camera_settings.has_af_mode;
            lumiaSavedAfMode = camera_settings.af_mode;
            lumiaSavedFocusDistance = camera_settings.focus_distance;
            camera_settings.has_af_mode = true;
            camera_settings.af_mode = CameraMetadata.CONTROL_AF_MODE_OFF;
            camera_settings.focus_distance = target; // focus_distance_manual stays the user's
            camera_settings.setFocusMode(previewBuilder);
            camera_settings.setFocusDistance(previewBuilder);
            lumiaAtRestFrames = 0;
            lumiaHyperfocalTarget = target;
            try {
                setRepeatingRequest();
            }
            catch(CameraAccessException | IllegalStateException e) {
                MyDebug.logStackTrace(TAG, "failed to set the hyperfocal distance", e);
                lumiaRestoreFocus();
                return false;
            }
            return true;
        }
    }

    public boolean lumiaHyperfocalSettled() {
        synchronized( background_camera_lock ) {
            return lumiaHyperfocalTarget != null && lumiaAtRestFrames >= LumiaAssureFocus.SETTLED_FRAMES;
        }
    }

    /** Undoes lumiaSetHyperfocal(). Does nothing if it was not called, or the focus mode was since
     *  changed by someone else. */
    public void lumiaRestoreFocus() {
        synchronized( background_camera_lock ) {
            Float target = lumiaHyperfocalTarget;
            lumiaHyperfocalTarget = null;
            if( target == null || camera_settings.af_mode != CameraMetadata.CONTROL_AF_MODE_OFF
                    || camera_settings.focus_distance != target )
                return;
            camera_settings.has_af_mode = lumiaSavedHasAfMode;
            camera_settings.af_mode = lumiaSavedAfMode;
            camera_settings.focus_distance = lumiaSavedFocusDistance;
            if( !hasCaptureSession() )
                return;
            camera_settings.setFocusMode(previewBuilder);
            camera_settings.setFocusDistance(previewBuilder);
            try {
                setRepeatingRequest();
            }
            catch(CameraAccessException | IllegalStateException e) {
                MyDebug.logStackTrace(TAG, "failed to restore focus", e);
            }
        }
    }

    private void lumiaCheckHyperfocal(CaptureRequest request, CaptureResult result) {
        synchronized( background_camera_lock ) {
            Float target = lumiaHyperfocalTarget;
            if( target == null )
                return;
            Integer lens = result.get(CaptureResult.LENS_STATE);
            boolean matches = Integer.valueOf(CameraMetadata.CONTROL_AF_MODE_OFF).equals(request.get(CaptureRequest.CONTROL_AF_MODE))
                    && target.equals(request.get(CaptureRequest.LENS_FOCUS_DISTANCE));
            lumiaAtRestFrames = LumiaAssureFocus.atRest(matches,
                    lens == null ? null : lens == CameraMetadata.LENS_STATE_MOVING,
                    result.get(CaptureResult.LENS_FOCUS_DISTANCE), target) ? lumiaAtRestFrames + 1 : 0;
        }
    }

    /** The longest time the current autoFocus() waits for a result before calling the callback. */
    public long autoFocusLimitMs() {
        synchronized( background_camera_lock ) {
            long limit = lumiaFlashAf() || lumiaLongAf ? lumia_flash_autofocus_timeout_c : autofocus_timeout_c;
            return lumiaShutterWaitNs != 0 ? Math.max(limit, LumiaShutterWait.SCAN_LIMIT_MS) : limit;
        }
    }

    // W10. Keep the framework's still RAW/JPEG pair intact for fallback.
    private CaptureRequest.Key<Long> zslTrigger;
    private CaptureResult.Key<int[]> zslState;
    private ZslHistory<Image,CaptureResult> zslHistory;
    private ZslHistory.Frame<Image,CaptureResult> zslSelected;
    private ZslSample zslPending;
    private long zslNext, zslTime, zslDiscardNs;
    private int zslLag = -1;
    private boolean zslStandard;
    private Object zslStillTag;

    public boolean zslOptIn() {
        return zslTrigger != null && LumiaWindowsArc.enabled(context)
                && android.preference.PreferenceManager.getDefaultSharedPreferences(context)
                    .getBoolean(LumiaWindowsArc.PREF_ZSL, false);
    }

    public void configureZsl(boolean standard) {
        zslStandard = standard;
    }

    private String zslVeto() {
        return ZslHistory.reject(previewIsVideoMode, !zslStandard,
                burst_type != BurstType.BURSTTYPE_NONE || lumia_auto_hdr_capture,
                !"flash_off".equals(camera_settings.flash_value) || fake_precapture_torch_performed,
                camera_settings.has_iso || camera_settings.white_balance == CameraMetadata.CONTROL_AWB_MODE_OFF
                    || (camera_settings.has_af_mode && camera_settings.af_mode == CameraMetadata.CONTROL_AF_MODE_OFF),
                camera_settings.ae_lock,
                current_zoom_value != zoom_value_1x || (camera_settings.has_control_zoom_ratio
                    && camera_settings.control_zoom_ratio != 1f), zslLag < 0);
    }

    private int[] zslInfo(CaptureResult result) {
        int[] info = result.get(zslState);
        return info != null && info.length == 3 && info[0] > 0 ? info : null;
    }

    private boolean zslValid(CaptureResult result) {
        int[] info = zslInfo(result);
        CaptureRequest request = result.getRequest();
        Integer flash = result.get(CaptureResult.FLASH_STATE);
        Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
        Long et = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
        return info != null && info[1] >= 0 && info[2] == 1 && iso != null && iso > 0 && et != null && et > 0
                && (flash != null || "1".equals(cameraIdS))
                && !Integer.valueOf(CameraMetadata.FLASH_STATE_FIRED).equals(flash)
                && !Integer.valueOf(CameraMetadata.FLASH_STATE_PARTIAL).equals(flash)
                && Integer.valueOf(CameraMetadata.CONTROL_AE_MODE_ON).equals(request.get(CaptureRequest.CONTROL_AE_MODE))
                && Integer.valueOf(CameraMetadata.FLASH_MODE_OFF).equals(request.get(CaptureRequest.FLASH_MODE))
                && !Boolean.TRUE.equals(request.get(CaptureRequest.CONTROL_AE_LOCK))
                && !Integer.valueOf(CameraMetadata.CONTROL_MODE_OFF).equals(request.get(CaptureRequest.CONTROL_MODE))
                && !Boolean.FALSE.equals(request.get(CaptureRequest.CONTROL_ENABLE_ZSL));
    }

    private void resetZsl() {
        if (zslHistory != null) zslHistory.clear();
        if (zslSelected != null) zslSelected.raw.close();
        zslSelected = null;
        zslStillTag = null;
        zslTime = 0;
    }

    // One preview + RAW request at a time. Never attach RAW to the repeating
    // request: the full sensor must be unpacked even if the image is discarded.
    // NIE 1:1 z Windows. Camera2 sampling interval 100 ms, timeout 1.5 s,
    // reservation lifetime 10 s. These limits belong to this reader only.
    private void sampleZsl(CameraCaptureSession session, CaptureResult preview) {
        synchronized (background_camera_lock) {
            if (session != captureSession || app_is_paused || lumiaViewfinderPaused || zslHistory == null || lumiaSession != LUMIA_SESSION_DEFAULT
                    || sessionType != SessionType.SESSIONTYPE_NORMAL) return;
            int[] info = zslInfo(preview);
            zslLag = info == null ? -1 : info[1];
            if (zslLag < 0) {
                if (zslSelected != null)
                    Log.i(TAG, "RE16_ZSL_APP frame=0 delta_ns=0 reason=low-memory-or-disabled");
                resetZsl();
                return;
            }
            if (picture_cb != null || zslTime != 0 || zslPending != null) return;
            if (zslVeto() != null || info[2] != 1) { zslHistory.clear(); return; }
            long now = System.nanoTime();
            if (now < zslNext) return;
            zslNext = now + 100_000_000L;
            try {
                CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                camera_settings.setupBuilder(b, false);
                b.set(CaptureRequest.CONTROL_ENABLE_ZSL, true);
                b.addTarget(surface_texture);
                b.addTarget(imageReaderRaw.getSurface());
                ZslSample sample = new ZslSample();
                zslPending = sample;
                session.capture(b.build(), sample, handler);
                handler.postDelayed(sample, 1500);
            } catch (CameraAccessException | IllegalStateException | IllegalArgumentException e) {
                zslPending = null;
                zslHistory.clear();
                zslNext = System.nanoTime() + 500_000_000L; // NIE 1:1 z Windows, retry backoff
                Log.w(TAG, "RE16_ZSL_APP frame=0 delta_ns=0 reason=sample-request", e);
            }
        }
    }

    private class ZslSample extends CameraCaptureSession.CaptureCallback implements Runnable {
        long timestamp;
        boolean lost;
        Image image;
        CaptureResult result;

        @Override public void onCaptureStarted(CameraCaptureSession s, CaptureRequest r, long ns, long number) {
            synchronized (background_camera_lock) {
                if (zslPending == this) {
                    timestamp = ns;
                    if (image != null && (zslTime != 0 || picture_cb != null)) run();
                } else if (s == captureSession && lost) {
                    zslDiscardNs = ns;
                }
            }
        }

        @Override public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult meta) {
            synchronized (background_camera_lock) {
                if (zslPending != this) return;
                result = meta;
                finish();
            }
        }

        void finish() {
            if (image == null) return;
            if (zslTime != 0 || picture_cb != null) {
                run(); // release the acquisition slot before the fresh still arrives
                return;
            }
            if (result == null) return;
            Long ns = result.get(CaptureResult.SENSOR_TIMESTAMP);
            if (ns != null && ns == timestamp && !app_is_paused && !lumiaViewfinderPaused
                    && zslVeto() == null && zslValid(result))
                zslHistory.add(image, result, image.getTimestamp(), ns, zslInfo(result)[0]);
            else image.close();
            image = null;
            zslPending = null;
            handler.removeCallbacks(this);
        }

        @Override public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r, CaptureFailure failure) {
            run();
        }

        @Override public void run() {
            synchronized (background_camera_lock) {
                if (zslPending != this) return;
                if (image != null) image.close();
                else {
                    // A timed-out RAW must never enter the still/FnF queue.
                    lost = true;
                    if (timestamp != 0) zslDiscardNs = timestamp;
                    zslNext = System.nanoTime() + 500_000_000L; // NIE 1:1 z Windows, retry backoff
                    Log.w(TAG, "RE16_ZSL_APP frame=0 delta_ns=0 reason=sample-lost");
                }
                image = null;
                zslPending = null;
                zslHistory.clear();
                handler.removeCallbacks(this);
            }
        }
    }

    private boolean zslRealtime() {
        // Only the Talkman private vendor tag enables this path. Its UNKNOWN
        // source is the VFE buf_time (ktime_get_ts). REALTIME includes suspend.
        Integer source = characteristics.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE);
        return Integer.valueOf(CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME).equals(source);
    }

    public void zslPress(long pressNs) {
        synchronized (background_camera_lock) {
            if (zslHistory == null) return;
            if (zslTime != 0) resetZsl();
            String reason = zslVeto();
            long mono = System.nanoTime();
            final long trigger = ZslHistory.sensorPress(pressNs > 0 ? pressNs : mono,
                    mono, android.os.SystemClock.elapsedRealtimeNanos(), zslRealtime());
            zslTime = trigger;
            if (reason == null) {
                zslSelected = zslHistory.take(trigger, zslLag);
                if (zslSelected == null) reason = "no-history";
            } else zslHistory.clear();
            if (zslPending != null && zslPending.image != null) zslPending.run();
            Log.i(TAG, "RE16_ZSL_APP frame=" + (zslSelected == null ? 0 : zslSelected.frame)
                    + " delta_ns=" + (zslSelected == null ? 0 : zslSelected.ns - trigger)
                    + " trigger_ns=" + trigger + " source=" + (pressNs > 0 ? "vendor-tag" : "capture-clock")
                    + " reason=" + (reason == null ? "reserved" : reason));
            handler.postDelayed(() -> {
                synchronized (background_camera_lock) {
                    if (zslTime == trigger) resetZsl();
                }
            }, 10000); // NIE 1:1 z Windows, limit rezerwacji ZSL
        }
    }

    public boolean offerZsl(RawImage live) {
        ZslHistory.Frame<Image,CaptureResult> picked;
        long trigger;
        synchronized (background_camera_lock) {
            if (zslHistory == null) return false;
            if (!zslOptIn()) { resetZsl(); return false; }
            picked = zslSelected;
            trigger = zslTime;
            CaptureResult result = live.captureResult;
            Long time = picked == null ? null : result.getRequest().get(zslTrigger);
            boolean valid = picked != null && zslStillTag != null && result.getRequest().getTag() == zslStillTag
                    && time != null && time == trigger && cameraIdS.equals(live.cameraId)
                    && zslVeto() == null && zslValid(result);
            if (valid) zslSelected = null;
            resetZsl();
            if (!valid) {
                if (picked != null) Log.i(TAG, "RE16_ZSL_APP frame=0 delta_ns=0 reason=still-veto");
                return false;
            }
        }
        try {
            Integer rotation = live.captureResult.getRequest().get(CaptureRequest.JPEG_ORIENTATION);
            return LumiaWindowsArc.offerZsl(picked.raw, picked.meta, cameraIdS, (int)picked.frame,
                    rotation == null ? 0 : rotation, trigger, zslRealtime());
        } finally {
            picked.raw.close();
        }
    }

    private class OnRawImageAvailableListener implements ImageReader.OnImageAvailableListener {
        private final ImageReader sourceReader;
        OnRawImageAvailableListener(ImageReader sourceReader) { this.sourceReader = sourceReader; }
        private final Queue<CaptureResult> capture_results = new LinkedList<>();
        private final Queue<Image> images = new LinkedList<>();
        private boolean skip_next_image = false; // whether to ignore the next image (used for dummy_capture_hack)
        private net.sourceforge.opencamera.LumiaPrimaryArcIdentity freshPairOwner;
        private net.sourceforge.opencamera.LumiaPrimaryRawPair<Image,CaptureResult> freshPair;
        private RawImage freshPendingWrapper; // controller-owned only while pending_raw_image is this wrapper

        // Caller holds background_camera_lock; only the actual fresh isolated watchdog still uses the slot.
        private boolean usesFreshPair(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            return exact != null && strictFreshRawOwner == exact && sourceReader == imageReaderRaw
                    && currentPrimaryOwner(exact);
        }

        private net.sourceforge.opencamera.LumiaPrimaryRawPair<Image,CaptureResult> freshPairFor(
                net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            if (freshPair == null) {
                freshPairOwner = exact;
                freshPair = new net.sourceforge.opencamera.LumiaPrimaryRawPair<>(exact, Image::close);
            }
            return freshPairOwner == exact ? freshPair : null;
        }

        private boolean isFreshPending(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact, RawImage wrapper) {
            return freshPairOwner == exact && freshPendingWrapper != null && freshPendingWrapper == wrapper;
        }

        // Watchdog disarm without a terminal: keep the strict owner and a rejected slot.
        private void rejectFreshOwned(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            net.sourceforge.opencamera.LumiaPrimaryRawPair<Image,CaptureResult> pair = freshPairFor(exact);
            if (pair != null) pair.reject();
            if (freshPairOwner == exact && freshPendingWrapper != null && pending_raw_image == freshPendingWrapper) {
                pending_raw_image = null;
                freshPendingWrapper.close();
            }
            if (freshPairOwner == exact) freshPendingWrapper = null;
        }

        // Never close a wrapper already detached to the application/saver.
        private void clearFreshOwned() {
            if (freshPair != null) freshPair.reject();
            freshPair = null;
            freshPairOwner = null;
            if (freshPendingWrapper != null && pending_raw_image == freshPendingWrapper) {
                pending_raw_image = null;
                freshPendingWrapper.close();
            }
            freshPendingWrapper = null;
        }

        private void processFreshPair(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            synchronized (background_camera_lock) {
                if (!usesFreshPair(exact) || freshPairOwner != exact || freshPair == null) return;
                net.sourceforge.opencamera.LumiaPrimaryRawPair.Match<Image,CaptureResult> match = freshPair.take(exact);
                if (match == null) return;
                if (pending_raw_image != null) {
                    match.image.close();
                    freshPair.reject();
                    return;
                }
                DngCreator creator = null;
                try {
                    // Only the exact timestamp-matched RAW/result reaches DngCreator.
                    creator = new DngCreator(characteristics, match.result);
                    creator.setOrientation(camera_settings.getExifOrientation());
                    if (camera_settings.location != null) creator.setLocation(camera_settings.location);
                    freshPendingWrapper = new RawImage(creator, match.image, match.result, cameraIdS, sourceReader);
                    pending_raw_image = freshPendingWrapper;
                } catch (IllegalArgumentException | IllegalStateException e) {
                    if (creator != null) creator.close();
                    match.image.close();
                    freshPair.reject();
                    Log.w(TAG, "exact primary RAW wrapper unavailable", e);
                    return;
                }
            }
            checkImagesCompleted(exact);
        }

        void setCaptureResult(CaptureResult capture_result) { setCaptureResult(capture_result, null); }

        void setCaptureResult(CaptureResult capture_result,
                              net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            if( MyDebug.LOG )
                Log.d(TAG, "setCaptureResult()");
            synchronized( background_camera_lock ) {
                /* synchronize, as we don't want to set the capture_result, at the same time that onImageAvailable() is called, as
                 * we'll end up calling processImage() both in onImageAvailable() and here.
                 */
                if (strictFreshRawOwner != null && strictFreshRawOwner == primaryIdentity) {
                    if (!usesFreshPair(primaryIdentity) || exact != primaryIdentity) return; // unrelated result cannot enter this slot or its FIFO
                    net.sourceforge.opencamera.LumiaPrimaryRawPair<Image,CaptureResult> pair = freshPairFor(exact);
                    if (pair == null) return;
                    Long timestamp = capture_result.get(CaptureResult.SENSOR_TIMESTAMP);
                    if (!exact.request(captureSession, capture_result.getRequest())
                            || !exact.sequence(captureSession, capture_result.getSequenceId())) pair.reject();
                    else pair.offerResult(exact, capture_result, timestamp == null ? 0L : timestamp);
                    ((Activity)context).runOnUiThread(() -> processFreshPair(exact));
                    return;
                }
                this.capture_results.add(capture_result);
                // NIE 1:1 z Windows. Expire this specific still on the UI thread.
                if (zslStandard) new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    synchronized (background_camera_lock) {
                        if (!capture_results.remove(capture_result)) return;
                        Log.w(TAG, "RE16_ZSL_APP reason=orphan-result");
                    }
                    processImage();
                }, 1500);
                if( !images.isEmpty() ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "can now process the image");
                    // should call processImage() on UI thread, to be consistent with onImageAvailable()->processImage()
                    // important to avoid crash when pause preview is option, tested in testTakePhotoRawWaitCaptureResult()
                    final Activity activity = (Activity)context;
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if( MyDebug.LOG )
                                Log.d(TAG, "setCaptureResult UI thread call processImage()");
                            // n.b., intentionally don't set the lock again
                            processImage();
                        }
                    });
                }
            }
        }
        
        void clear() {
            if( MyDebug.LOG )
                Log.d(TAG, "clear()");
            synchronized( background_camera_lock ) {
                // synchronize just to be safe?
                clearFreshOwned();
                capture_results.clear();
                for (Image pending : images) pending.close();
                images.clear();
            }
        }

        private void processImage() {
            if( MyDebug.LOG )
                Log.d(TAG, "processImage()");

            List<RawImage> single_burst_complete_images = null;
            LumiaWindowsArc.ExactBracket dispatchBracket = null;
            PictureCallback dispatchBracketCallback = null;
            boolean call_takePhotoCompleted = false;
            boolean queuedSingle = false;
            net.sourceforge.opencamera.LumiaPrimaryArcIdentity queuedExact = null;
            DngCreator dngCreator;
            CaptureResult capture_result;
            Image image;

            synchronized( background_camera_lock ) {
                if (isolationSessionFenced && sourceReader != imageReaderRaw) return;
                if (strictFreshRawOwner != null && strictFreshRawOwner == primaryIdentity) return; // no legacy FIFO dispatch for this still
                if( capture_results.isEmpty() ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "don't yet have still_capture_result");
                    return;
                }
                if( images.isEmpty() ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "don't have image?!");
                    return;
                }
                // A failed sample may never receive onCaptureStarted. In
                // particular there is no timestamp blacklist for that case.
                // Keep the result until the matching ordinary RAW arrives.
                if (zslStandard) {
                    Long expected = capture_results.element().get(CaptureResult.SENSOR_TIMESTAMP);
                    while (!images.isEmpty() && !ZslHistory.sameRaw(images.element().getTimestamp(), expected)) {
                        // A newer still may already be buffered behind an orphan.
                        if (expected != null && images.element().getTimestamp() > expected) return;
                        images.remove().close();
                        Log.w(TAG, "RE16_ZSL_APP reason=unmatched-raw");
                    }
                    if (images.isEmpty()) return;
                }
                capture_result = capture_results.remove();
                image = images.remove();
                if( MyDebug.LOG ) {
                    Log.d(TAG, "now have all info to process raw image");
                    Log.d(TAG, "image timestamp: " + image.getTimestamp());
                }
                dngCreator = new DngCreator(characteristics, capture_result);
                // set fields
                dngCreator.setOrientation(camera_settings.getExifOrientation());
                if( camera_settings.location != null ) {
                    dngCreator.setLocation(camera_settings.location);
                }

                if( n_burst_total == 1 && burst_type != BurstType.BURSTTYPE_CONTINUOUS ) {
                    // Rather than call onRawPictureTaken straight away, we set pending_raw_image so that
                    // it's called in checkImagesCompleted, to ensure the RAW callback is taken after the JPEG callback.
                    // This isn't required, but can give an appearance of better performance to the user, as the thumbnail
                    // animation for a photo having been taken comes from the JPEG.
                    // We don't do this for burst mode, as it would get too complicated trying to enforce an ordering...
                    queuedSingle = true;
                    queuedExact = primaryIdentity;
                    pending_raw_image = queuedExact != null
                            ? new RawImage(dngCreator, image, capture_result, cameraIdS, sourceReader)
                            : new RawImage(dngCreator, image, capture_result, cameraIdS);
                }
                else if( burst_single_request ) {
                    pending_burst_images_raw.add(new RawImage(dngCreator, image, capture_result, cameraIdS));
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "pending_burst_images_raw size is now: " + pending_burst_images_raw.size());
                    }
                    if( pending_burst_images_raw.size() >= n_burst_raw ) { // shouldn't ever be greater, but just in case
                        if( MyDebug.LOG )
                            Log.d(TAG, "all raw burst images available");
                        if( pending_burst_images_raw.size() > n_burst_raw ) {
                            Log.e(TAG, "pending_burst_images_raw size " + pending_burst_images_raw.size() + " is greater than n_burst_raw " + n_burst_raw);
                        }
                        // take a copy, so that we can clear pending_burst_images_raw
                        single_burst_complete_images = new ArrayList<>(pending_burst_images_raw);
                        if (exactBracket != null) {
                            dispatchBracket = exactBracket;
                            dispatchBracketCallback = picture_cb;
                            // Copy the same existing packets while reader ownership is still locked.
                            // The application receives its ordinary RAW wrappers after this copy.
                            if (currentExactBracketOwner(dispatchBracket) && sourceReader == imageReaderRaw)
                                LumiaWindowsArc.offerExactBracket(single_burst_complete_images, dispatchBracket);
                            else LumiaWindowsArc.rejectExactBracket(dispatchBracket);
                            pending_burst_images_raw.clear();
                        }
                        // continued below after lock...
                    }
                    else {
                        if( MyDebug.LOG )
                            Log.d(TAG, "number of raw burst images is now: " + pending_burst_images_raw.size());
                    }
                }
                // case for burst_single_request==false handled below
            }

            if (queuedSingle) {
                // A concurrent session terminal may close the pending wrapper; never enter burst dispatch.
                checkImagesCompleted(queuedExact);
            }
            else {
                // burst-only code
                // need to call without a lock
                if( single_burst_complete_images != null ) {
                    if (dispatchBracket != null) {
                        if (dispatchBracketCallback != null)
                            dispatchBracketCallback.onRawBurstPictureTaken(single_burst_complete_images, dispatchBracket);
                        else for (RawImage raw : single_burst_complete_images) raw.close();
                    } else picture_cb.onRawBurstPictureTaken(single_burst_complete_images);
                }
                else if( !burst_single_request ) {
                    picture_cb.onRawPictureTaken(new RawImage(dngCreator, image, capture_result, cameraIdS));
                }

                synchronized( background_camera_lock ) {
                    if (dispatchBracket != null && !currentExactBracketOwner(dispatchBracket)) return;
                    if( single_burst_complete_images != null ) {
                        pending_burst_images_raw.clear();

                        call_takePhotoCompleted = true;
                    }
                    else if( !burst_single_request ) {
                        n_burst_raw--;
                        if( MyDebug.LOG )
                            Log.d(TAG, "n_burst_raw is now " + n_burst_raw);
                        if( burst_type == BurstType.BURSTTYPE_CONTINUOUS && !continuous_burst_requested_last_capture ) {
                            // even if n_burst_raw is 0, we don't want to give up if we're still in continuous burst mode
                            // also note if we do have continuous_burst_requested_last_capture==true, we still check for
                            // n_burst_raw==0 below (as there may have been more than one image still to be received)
                            if( MyDebug.LOG )
                                Log.d(TAG, "continuous burst mode still in progress");
                        }
                        else if( n_burst_raw == 0 ) {
                            call_takePhotoCompleted = true;
                        }
                    }
                }

                // need to call outside of lock (because they can lead to calls to external callbacks)
                if( call_takePhotoCompleted ) {
                    synchronized( background_camera_lock ) {
                        raw_todo = false;
                    }
                    checkImagesCompleted();
                }
            }

            if( MyDebug.LOG )
                Log.d(TAG, "done processImage");
        }

        @Override
        public void onImageAvailable(ImageReader reader) {
            final net.sourceforge.opencamera.LumiaPrimaryArcIdentity entryExact;
            synchronized (background_camera_lock) {
                if (isolationSessionFenced && reader != imageReaderRaw) return;
                entryExact = primaryIdentity;
            }
            if( MyDebug.LOG )
                Log.d(TAG, "new still raw image available");
            if (entryExact != null) {
                final boolean fresh;
                synchronized (background_camera_lock) {
                    if (reader != imageReaderRaw || camera == null) return;
                    final Image image;
                    try { image = reader.acquireNextImage(); }
                    catch (IllegalStateException closed) {
                        if (reader != imageReaderRaw || camera == null || captureSession == null) return;
                        throw closed;
                    }
                    if (image == null) return;
                    if (!currentPrimaryOwner(entryExact) || !raw_todo || skip_next_image) {
                        if (currentPrimaryOwner(entryExact)) skip_next_image = false;
                        image.close();
                        return;
                    }
                    // Ordinary exact still excludes ZSL/FnF; never enqueue after its terminal.
                    fresh = strictFreshRawOwner == entryExact;
                    if (fresh) {
                        if (!usesFreshPair(entryExact)) { image.close(); return; }
                        net.sourceforge.opencamera.LumiaPrimaryRawPair<Image,CaptureResult> pair = freshPairFor(entryExact);
                        if (pair == null) { image.close(); return; }
                        pair.offerImage(entryExact, image, image.getTimestamp());
                    } else images.add(image);
                }
                if (fresh) processFreshPair(entryExact);
                else processImage();
                return;
            }
            Image acquired = null;
            if (zslStandard) {
                synchronized (background_camera_lock) {
                    if (reader != imageReaderRaw) return;
                    if (zslDiscardNs != 0 || (zslPending != null && zslPending.image == null)) {
                        acquired = reader.acquireNextImage();
                        if (acquired == null) return;
                        if (zslDiscardNs != 0 && zslDiscardNs == acquired.getTimestamp()) {
                            acquired.close();
                            zslDiscardNs = 0;
                            return;
                        }
                        if (zslPending != null && zslPending.image == null &&
                                ((zslPending.timestamp == 0 && picture_cb == null) ||
                                 zslPending.timestamp == acquired.getTimestamp())) {
                            zslPending.image = acquired;
                            zslPending.finish();
                            return;
                        }
                    }
                }
            }
            if( picture_cb == null || !raw_todo ) {
                // in theory this shouldn't happen - but if this happens, still free the image to avoid risk of memory leak,
                // or strange behaviour where an old image appears when the user next takes a photo
                Log.e(TAG, "no picture callback available");
                Image this_image = acquired != null ? acquired : reader.acquireNextImage();
                if( this_image != null )
                    this_image.close();
                return;
            }
            if( skip_next_image ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "skipping image");
                skip_next_image = false;
                Image image = acquired != null ? acquired : reader.acquireNextImage();
                if( image != null )
                    image.close();
                return;
            }
            synchronized( background_camera_lock ) {
                // see comment above in setCaptureResult() for why we synchronize
                Image image = acquired != null ? acquired : reader.acquireNextImage();
                if( image == null ) {
                    Log.e(TAG, "RAW onImageAvailable: image is null");
                    return;
                }
                if (primaryIdentity != null || isolationSessionFenced && reader != imageReaderRaw) {
                    image.close();
                    return;
                }
                if( lumiaFnfTakeImage(image) )
                    return; // Lumia Dynamic Flash: RAW frame without flash, not a picture of its own
                images.add(image);
            }
            processImage();
            if( MyDebug.LOG )
                Log.d(TAG, "done (RAW) onImageAvailable");
        }
    }
    
    private final Camera2Settings camera_settings = new Camera2Settings(this);

    /* Lumia Dynamic Flash (Windows Nips3A.Bracketing FnF, FlashFrameIndex 1): a RAW-only
     * request without flash is submitted right before the flash still; its RAW goes to
     * LumiaWindowsArc and never reaches the picture callbacks. Matched by sensor timestamp. */
    private final Object lumia_fnf_lock = new Object();
    private boolean lumia_fnf_pending;
    private long lumia_fnf_ts = -1;
    private Image lumia_fnf_image;
    private CaptureResult lumia_fnf_result;

    private void lumiaFnfResetLocked() {
        if( lumia_fnf_image != null )
            lumia_fnf_image.close();
        lumia_fnf_image = null;
        lumia_fnf_result = null;
        lumia_fnf_ts = -1;
        lumia_fnf_pending = false;
    }

    /** Hands the no-flash RAW over once both its image and its result arrived. */
    private void lumiaFnfDeliver() {
        Image image;
        CaptureResult result;
        boolean ordered;
        synchronized( lumia_fnf_lock ) {
            if( lumia_fnf_image == null || lumia_fnf_result == null )
                return;
            image = lumia_fnf_image;
            result = lumia_fnf_result;
            ordered = lumia_order_fnf;
            if (ordered) lumia_fnf_request = null;
            lumia_fnf_image = null;
            lumia_fnf_result = null;
            lumia_fnf_ts = -1;
            lumia_fnf_pending = false;
        }
        boolean matched = !ordered || image.getTimestamp() == fnfResultTimestamp(result);
        try {
            if (matched) {
                long capture = LumiaWindowsArc.offerRawNoFlash(image, result, cameraIdS,
                        ordered, ordered || windowsFlashSchedule);
                if (ordered) lumia_fnf_capture = capture;
            }
        }
        finally {
            image.close();
        }
        if (ordered && !matched) {
            Log.w(TAG, "FNF_AMBIENT_TIMESTAMP_MISMATCH frame=" + result.getFrameNumber());
            abortLumiaPrecapture();
        } else if (ordered) {
            Log.i(TAG, "FNF_AMBIENT_COMPLETE frame=" + result.getFrameNumber()
                    + " flash=" + result.get(CaptureResult.FLASH_STATE));
            startLumiaPrecapture(true); // the manual exposure of this frame can unsettle AE
        }
    }

    private long fnfResultTimestamp(CaptureResult result) {
        Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
        return timestamp == null ? -1 : timestamp;
    }

    private boolean queueAmbientBeforePrecapture() {
        synchronized (background_camera_lock) {
            if (!hasCaptureSession() || !lumia_order_fnf || !LumiaWindowsArc.fnfActive
                    || !raw_todo || imageReaderRaw == null || !supports_exposure_time
                    || camera_settings.has_iso || lumia_ambient_exposure <= 0 || lumia_ambient_iso <= 0
                    || burst_type != BurstType.BURSTTYPE_NONE || sessionType != SessionType.SESSIONTYPE_NORMAL)
                return false;
            try {
                clearPending();
                CaptureRequest.Builder ambient = camera.createCaptureRequest(CameraDevice.TEMPLATE_MANUAL);
                camera_settings.setupBuilder(ambient, true);
                ambient.addTarget(imageReaderRaw.getSurface());
                ambient.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
                ambient.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
                ambient.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
                ambient.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
                ambient.set(CaptureRequest.CONTROL_ENABLE_ZSL, false);
                long et = Math.min(max_exposure_time, Math.max(min_exposure_time, lumia_ambient_exposure));
                ambient.set(CaptureRequest.SENSOR_EXPOSURE_TIME, et);
                ambient.set(CaptureRequest.SENSOR_SENSITIVITY, lumia_ambient_iso);
                ambient.set(CaptureRequest.SENSOR_FRAME_DURATION, Math.max(et, lumia_ambient_frame));
                CaptureRequest request = ambient.build();
                synchronized (lumia_fnf_lock) {
                    lumiaFnfResetLocked();
                    lumia_fnf_request = request;
                    lumia_fnf_pending = true;
                }
                captureSession.capture(request, lumiaFnfCallback, handler);
                handler.postDelayed(() -> failOrderedFnf(request), 4000);
                Log.i(TAG, "FNF_AMBIENT_REQUEST exposureNs=" + et + " iso=" + lumia_ambient_iso);
                return true;
            } catch (CameraAccessException | IllegalStateException e) {
                synchronized (lumia_fnf_lock) {
                    lumiaFnfResetLocked();
                    lumia_fnf_request = null;
                }
                Log.w(TAG, "FNF_AMBIENT_SUBMIT_FAILED", e);
                return false;
            }
        }
    }

    private void failOrderedFnf(CaptureRequest request) {
        synchronized (lumia_fnf_lock) {
            if (!lumia_order_fnf || !lumia_fnf_pending || lumia_fnf_request != request) return;
            lumiaFnfResetLocked();
            lumia_fnf_request = null;
        }
        Log.w(TAG, "FNF_AMBIENT_INCOMPLETE");
        abortLumiaPrecapture();
    }

    /** Returns true when this RAW image is the Dynamic Flash frame without flash. */
    private boolean lumiaFnfTakeImage(Image image) {
        synchronized( lumia_fnf_lock ) {
            if( !lumia_fnf_pending || lumia_fnf_image != null
                    || (lumia_fnf_ts != -1 && image.getTimestamp() != lumia_fnf_ts)
                    || (!lumia_order_fnf && lumia_fnf_ts == -1) )
                return false;
            lumia_fnf_image = image;
        }
        final Handler h = handler;
        if( h != null )
            h.post(this::lumiaFnfDeliver); // copying the RAW is not done on the UI thread
        else
            lumiaFnfDeliver();
        return true;
    }

    private final CameraCaptureSession.CaptureCallback lumiaFnfCallback = new CameraCaptureSession.CaptureCallback() {
        @Override
        public void onCaptureStarted(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, long timestamp, long frameNumber) {
            synchronized( lumia_fnf_lock ) {
                if( lumia_fnf_pending && (!lumia_order_fnf || request == lumia_fnf_request) )
                    lumia_fnf_ts = timestamp;
            }
        }

        @Override
        public void onCaptureCompleted(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, @NonNull TotalCaptureResult result) {
            synchronized( lumia_fnf_lock ) {
                if( !lumia_fnf_pending || (lumia_order_fnf && request != lumia_fnf_request) )
                    return;
                lumia_fnf_result = result;
            }
            lumiaFnfDeliver();
        }

        @Override
        public void onCaptureFailed(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, @NonNull CaptureFailure failure) {
            if (lumia_order_fnf) {
                failOrderedFnf(request);
                return;
            }
            Log.w(TAG, "Lumia Dynamic Flash: no-flash frame failed, reason " + failure.getReason());
            synchronized( lumia_fnf_lock ) {
                lumiaFnfResetLocked();
            }
        }
    };
    private boolean push_repeating_request_when_torch_off = false;
    private CaptureRequest push_repeating_request_when_torch_off_id = null;
    /*private boolean push_set_ae_lock = false;
    private CaptureRequest push_set_ae_lock_id = null;*/

    private CaptureRequest fake_precapture_turn_on_torch_id = null; // the CaptureRequest used to turn on torch when starting the "fake" precapture

    @Override
    public void onError() {
        Log.e(TAG, "onError");
        if( camera != null ) {
            onError(camera);
        }
    }

    private void onError(@NonNull CameraDevice cam) {
        Log.e(TAG, "onError");
        boolean camera_already_opened = this.camera != null;
        // need to set the camera to null first, as closing the camera may take some time, and we don't want any other operations to continue (if called from main thread)
        this.camera = null;
        if( MyDebug.LOG )
            Log.d(TAG, "onError: camera is now set to null");
        cam.close();
        if( MyDebug.LOG )
            Log.d(TAG, "onError: camera is now closed");

        if( camera_already_opened ) {
            // need to communicate the problem to the application
            // n.b., as this is potentially serious error, we always log even if MyDebug.LOG is false
            Log.e(TAG, "error occurred after camera was opened");
            // important to run on UI thread to avoid synchronisation issues in the Preview
            final Activity activity = (Activity)context;
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if( MyDebug.LOG )
                        Log.d(TAG, "onError: call camera_error_cb.onError() on UI thread");
                    camera_error_cb.onError();
                }
            });
        }
    }

    /** Opens the camera device.
     * @param context Application context.
     * @param cameraId Which camera to open (must be between 0 and CameraControllerManager2.getNumberOfCameras()-1).
     * @param cameraIdSPhysical If non-null, specifies a physical camera to use (must be a member of CameraFeatures.physical_camera_ids for this camera or the corresponding logical camera)
     * @param camera_features_caches This should be supplied as an initially empty map, which CameraController2 can use to improve performance on subsequent creations of CameraController2.
     *                               The same camera_features_caches should be supplied to future new CameraController2 objects in order to benefit.
     * @param preview_error_cb onError() will be called if the preview stops due to error.
     * @param camera_error_cb onError() will be called if the camera closes due to serious error. No more calls to the CameraController2 object should be made (though a new one can be created, to try reopening the camera).
     * @throws CameraControllerException if the camera device fails to open.
     */
    public CameraController2(Context context, int cameraId, String cameraIdSPhysical, Map<String, CameraFeaturesCache> camera_features_caches, final ErrorCallback preview_error_cb, final ErrorCallback camera_error_cb) throws CameraControllerException {
        super(cameraId);
        if( MyDebug.LOG ) {
            Log.d(TAG, "create new CameraController2: " + cameraId + " / " + cameraIdSPhysical);
            Log.d(TAG, "this: " + this);
        }

        net.sourceforge.opencamera.LumiaControls.noteCamera2Open(cameraId);
        this.camera_features_caches = camera_features_caches;
        this.cameraIdSPhysical = cameraIdSPhysical;

        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
            this.previewExtensionCaptureCallback = new MyExtensionCaptureCallback();
        }
        else {
            this.previewExtensionCaptureCallback = null;
        }

        this.context = context;
        this.coherentExposureDisplay = "talkman".equals(Build.DEVICE) &&
                LumiaWindowsArc.flag("persist.debug.lumia.coherent_preview_exposure");
        this.manualExposureSeed = "talkman".equals(Build.DEVICE) &&
                LumiaWindowsArc.flag("persist.debug.lumia.manual_preview_seed");
        this.coherentExposureOverlay = coherentExposureDisplay || manualExposureSeed;
        this.strictOrdinaryVideoFpsListing = "talkman".equals(Build.DEVICE) &&
                LumiaWindowsArc.flag("persist.debug.lumia.strict_video_fps_listing");
        // A per-controller snapshot; preferences apply when the camera is reopened.
        this.strict_manual_focus_metadata = android.preference.PreferenceManager
                .getDefaultSharedPreferences(context)
                .getBoolean(PreferenceKeys.StrictManualFocusMetadataPreferenceKey, false);
        this.preview_error_cb = preview_error_cb;
        this.camera_error_cb = camera_error_cb;

        //this.is_oneplus = Build.MANUFACTURER.toLowerCase(Locale.US).contains("oneplus");
        this.is_samsung = Build.MANUFACTURER.toLowerCase(Locale.US).contains("samsung");
        String build_model = Build.MODEL.toLowerCase(Locale.US);
        this.is_samsung_galaxy_s = is_samsung && ( build_model.contains("sm-g") || build_model.contains("sm-s") );
        this.is_samsung_galaxy_f = is_samsung && build_model.contains("sm-f");
        this.block_vendor_extensions = build_model.contains("nokia g42 5g") ||
                build_model.contains("hmd fusion") ||
                build_model.contains("hmd skyline") ||
                build_model.contains("pixel 5a");
        if( MyDebug.LOG ) {
            Log.d(TAG, "is_samsung: " + is_samsung);
            Log.d(TAG, "is_samsung_galaxy_s: " + is_samsung_galaxy_s);
            Log.d(TAG, "is_samsung_galaxy_f: " + is_samsung_galaxy_f);
        }

        thread = new HandlerThread("CameraBackground"); 
        thread.start(); 
        handler = new Handler(thread.getLooper());
        executor = new Executor() {
            @Override
            public void execute(Runnable command) {
                handler.post(command);
            }
        };

        final CameraManager manager = (CameraManager)context.getSystemService(Context.CAMERA_SERVICE);

        class MyStateCallback extends CameraDevice.StateCallback {
            boolean callback_done; // must synchronize on this and notifyAll when setting to true
            boolean first_callback = true; // Google Camera says we may get multiple callbacks, but only the first indicates the status of the camera opening operation
            @Override
            public void onOpened(@NonNull CameraDevice cam) {
                if( MyDebug.LOG )
                    Log.d(TAG, "camera opened, first_callback? " + first_callback);
                /*if( true ) // uncomment to test timeout code
                    return;*/
                if( first_callback ) {
                    first_callback = false;

                    try {
                        // we should be able to get characteristics at any time, but Google Camera only does so when camera opened - so do so similarly to be safe
                        if( MyDebug.LOG )
                            Log.d(TAG, "try to get camera characteristics");
                        characteristics = manager.getCameraCharacteristics(cameraIdSPhysical != null ? cameraIdSPhysical : cameraIdS);
                        if( strict_manual_focus_metadata ) {
                            List<CaptureRequest.Key<?>> request_keys = characteristics.getAvailableCaptureRequestKeys();
                            focus_distance_request_permitted = ManualFocusRequestPolicy.permitsDistanceRequest(
                                    true, request_keys != null && request_keys.contains(CaptureRequest.LENS_FOCUS_DISTANCE));
                            if( !focus_distance_request_permitted )
                                Log.i(TAG, "Strict manual focus: focus-distance request key not advertised; adjustable focus, including adjustable infinity, unavailable");
                        }
                        if( MyDebug.LOG )
                            Log.d(TAG, "successfully obtained camera characteristics");
                        // now read cached values
                        characteristics_sensor_orientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION);

                        switch( characteristics.get(CameraCharacteristics.LENS_FACING) ) {
                            case CameraMetadata.LENS_FACING_FRONT:
                                characteristics_facing = Facing.FACING_FRONT;
                                break;
                            case CameraMetadata.LENS_FACING_BACK:
                                characteristics_facing = Facing.FACING_BACK;
                                break;
                            case CameraMetadata.LENS_FACING_EXTERNAL:
                                characteristics_facing = Facing.FACING_EXTERNAL;
                                break;
                            default:
                                Log.e(TAG, "unknown camera_facing: " + characteristics.get(CameraCharacteristics.LENS_FACING));
                                characteristics_facing = Facing.FACING_UNKNOWN;
                                break;
                        }

                        if( MyDebug.LOG ) {
                            Log.d(TAG, "characteristics_sensor_orientation: " + characteristics_sensor_orientation);
                            Log.d(TAG, "characteristics_facing: " + characteristics_facing);
                        }

                        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !block_vendor_extensions && cameraIdSPhysical == null ) {
                            // n.b., getCameraExtensionCharacteristics is documented as saying this must be the standalone cameraID that can be directly opened with openCamera()
                            // however on Pixel 6 Pro at least, night mode extension only ever uses the wide camera, even if telephoto or ultrawide is set as a physical camera,
                            // so don't support for now
                            extension_characteristics = manager.getCameraExtensionCharacteristics(cameraIdS);
                            if( MyDebug.LOG )
                                Log.d(TAG, "successfully obtained camera characteristics");

                            // if we update the key used for camera_features_caches, remember to also update the code
                            // for adding to the camera_features_caches
                            camera_features_cache = camera_features_caches.get(cameraIdS);
                        }

                        CameraController2.this.camera = cam;

                        // note, this won't start the preview yet, but we create the previewBuilder in order to start setting camera parameters
                        createPreviewRequest();
                    }
                    catch(CameraAccessException e) {
                        MyDebug.logStackTrace(TAG, "failed to get camera characteristics", e);
                        // don't throw CameraControllerException here - instead error is handled by setting callback_done to callback_done, and the fact that camera will still be null
                    }

                    if( MyDebug.LOG )
                        Log.d(TAG, "about to synchronize to say callback done");
                    synchronized( open_camera_lock ) {
                        callback_done = true;
                        if( MyDebug.LOG )
                            Log.d(TAG, "callback done, about to notify");
                        open_camera_lock.notifyAll();
                        if( MyDebug.LOG )
                            Log.d(TAG, "callback done, notify done");
                    }
                }
            }

            @Override
            public void onClosed(@NonNull CameraDevice cam) {
                if( MyDebug.LOG )
                    Log.d(TAG, "camera closed, first_callback? " + first_callback);
                // caller should ensure camera variables are set to null
                if( first_callback ) {
                    first_callback = false;
                }
            }

            @Override
            public void onDisconnected(@NonNull CameraDevice cam) {
                if( MyDebug.LOG )
                    Log.d(TAG, "camera disconnected, first_callback? " + first_callback);
                if( first_callback ) {
                    first_callback = false;
                    // must call close() if disconnected before camera was opened
                    // need to set the camera to null first, as closing the camera may take some time, and we don't want any other operations to continue (if called from main thread)
                    CameraController2.this.camera = null;
                    if( MyDebug.LOG )
                        Log.d(TAG, "onDisconnected: camera is now set to null");
                    cam.close();
                    if( MyDebug.LOG )
                        Log.d(TAG, "onDisconnected: camera is now closed");
                    if( MyDebug.LOG )
                        Log.d(TAG, "about to synchronize to say callback done");
                    synchronized( open_camera_lock ) {
                        callback_done = true;
                        if( MyDebug.LOG )
                            Log.d(TAG, "callback done, about to notify");
                        open_camera_lock.notifyAll();
                        if( MyDebug.LOG )
                            Log.d(TAG, "callback done, notify done");
                    }
                }
            }

            @Override
            public void onError(@NonNull CameraDevice cam, int error) {
                // n.b., as this is potentially serious error, we always log even if MyDebug.LOG is false
                Log.e(TAG, "camera error: " + error);
                if( MyDebug.LOG ) {
                    Log.d(TAG, "received camera: " + cam);
                    Log.d(TAG, "actual camera: " + CameraController2.this.camera);
                    Log.d(TAG, "first_callback? " + first_callback);
                }
                if( first_callback ) {
                    first_callback = false;
                }
                CameraController2.this.onError(cam);
                if( MyDebug.LOG )
                    Log.d(TAG, "about to synchronize to say callback done");
                synchronized( open_camera_lock ) {
                    callback_done = true;
                    if( MyDebug.LOG )
                        Log.d(TAG, "callback done, about to notify");
                    open_camera_lock.notifyAll();
                    if( MyDebug.LOG )
                        Log.d(TAG, "callback done, notify done");
                }
            }
        }
        final MyStateCallback myStateCallback = new MyStateCallback();

        try {
            if( MyDebug.LOG )
                Log.d(TAG, "get camera id list");
            this.cameraIdS = manager.getCameraIdList()[cameraId];
            if( MyDebug.LOG )
                Log.d(TAG, "about to open camera: " + cameraIdS);
            if ("talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)) {
                LumiaWindowsArc.queryWindowsFeaturesAsync(features -> {
                    onceAdvertised = (features & (1<<14))!=0;
                    windowsFlashSchedule = (features & 1) != 0;
                    windowsFastStill = (features & 2) != 0;
                    windowsFastVideo = (features & 4) != 0;
                    windowsStillLsc = (features & 8) != 0;
                    windowsRearStill = (features & 16) != 0;
                });
            } else if ("talkman".equals(Build.DEVICE) && "1".equals(cameraIdS)) {
                LumiaWindowsArc.queryFrontStrictMatchAsync();
            }
            manager.openCamera(cameraIdS, myStateCallback, handler);
            if( MyDebug.LOG )
                Log.d(TAG, "open camera request complete");
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to open camera: CameraAccessException", e);
            throw new CameraControllerException();
        }
        catch(UnsupportedOperationException e) {
            // Google Camera catches UnsupportedOperationException
            MyDebug.logStackTrace(TAG, "failed to open camera: UnsupportedOperationException", e);
            throw new CameraControllerException();
        }
        catch(SecurityException e) {
            // Google Camera catches SecurityException
            MyDebug.logStackTrace(TAG, "failed to open camera: SecurityException", e);
            throw new CameraControllerException();
        }
        catch(IllegalArgumentException e) {
            // have seen this from Google Play
            MyDebug.logStackTrace(TAG, "failed to open camera: IllegalArgumentException", e);
            throw new CameraControllerException();
        }
        catch(ArrayIndexOutOfBoundsException e) {
            // Have seen this from Google Play - even though the Preview should have checked the
            // cameraId is within the valid range! Although potentially this could happen if
            // getCameraIdList() returns an empty list.
            MyDebug.logStackTrace(TAG, "failed to open camera: ArrayIndexOutOfBoundsException", e);
            throw new CameraControllerException();
        }

        // set up a timeout - sometimes if the camera has got in a state where it can't be opened until after a reboot, we'll never even get a myStateCallback callback called
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if( MyDebug.LOG )
                    Log.d(TAG, "check if camera has opened in reasonable time: " + this);
                synchronized( open_camera_lock ) {
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "synchronized on open_camera_lock");
                        Log.d(TAG, "callback_done: " + myStateCallback.callback_done);
                    }
                    if( !myStateCallback.callback_done ) {
                        // n.b., as this is potentially serious error, we always log even if MyDebug.LOG is false
                        Log.e(TAG, "timeout waiting for camera callback");
                        myStateCallback.first_callback = true;
                        myStateCallback.callback_done = true;
                        open_camera_lock.notifyAll();
                    }
                }
            }
        }, 10000);

        if( MyDebug.LOG )
            Log.d(TAG, "wait until camera opened...");
        // need to wait until camera is opened
        // whilst this blocks, this should be running on a background thread anyway (see Preview.openCamera()) - due to maintaining
        // compatibility with the way the old camera API works, it's easier to handle running on a background thread at a higher level,
        // rather than exiting here
        synchronized( open_camera_lock ) {
            while( !myStateCallback.callback_done ) {
                try {
                    // release the lock, and wait until myStateCallback calls notifyAll()
                    open_camera_lock.wait();
                }
                catch(InterruptedException e) {
                    MyDebug.logStackTrace(TAG, "interrupted while waiting until camera opened", e);
                }
            }
        }
        if( camera == null ) {
            // n.b., as this is potentially serious error, we always log even if MyDebug.LOG is false
            Log.e(TAG, "camera failed to open");
            throw new CameraControllerException();
        }
        if( MyDebug.LOG )
            Log.d(TAG, "camera now opened: " + camera);

        /*{
            // test error handling on background thread
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if( MyDebug.LOG )
                        Log.d(TAG, "test camera error");
                    myStateCallback.onError(camera, CameraDevice.StateCallback.ERROR_CAMERA_DEVICE);
                }
            }, 5000);
        }*/

        /*CameraCharacteristics characteristics = manager.getCameraCharacteristics(cameraIdSPhysical != null ? cameraIdSPhysical : cameraIdS);
        StreamConfigurationMap configs = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        android.util.Size [] camera_picture_sizes = configs.getOutputSizes(ImageFormat.JPEG);
        imageReader = ImageReader.newInstance(camera_picture_sizes[0].getWidth(), , ImageFormat.JPEG, 2);*/
        
        // preload sounds to reduce latency - important so that START_VIDEO_RECORDING sound doesn't play after video has started (which means it'll be heard in the resultant video)
        media_action_sound.load(MediaActionSound.START_VIDEO_RECORDING);
        media_action_sound.load(MediaActionSound.STOP_VIDEO_RECORDING);
        media_action_sound.load(MediaActionSound.SHUTTER_CLICK);
        // Samsung Galaxy devices have bug where MediaActionSound always plays at 100% volume - the SHUTTER_CLICK sounds
        // really harsh/loud, so the video recording beep reduces this problem
        shutter_click_sound = is_samsung ? MediaActionSound.START_VIDEO_RECORDING : MediaActionSound.SHUTTER_CLICK;

        // expand tonemap curves
        jtvideo_values = enforceMinTonemapCurvePoints(jtvideo_values_base);
        jtlog_values = enforceMinTonemapCurvePoints(jtlog_values_base);
        jtlog2_values = enforceMinTonemapCurvePoints(jtlog2_values_base);
    }

    /** Closes the captureSession, if it exists.
     */
    private Object closeCaptureSession() { return closeCaptureSession(null); }

    private Object closeCaptureSession(PrimaryRefresh preserve) {
        synchronized( background_camera_lock ) {
            if (preserve != null && (pendingPrimaryRefresh != preserve || camera != preserve.camera
                    || captureSession != preserve.oldSession || imageReader != preserve.oldJpeg
                    || imageReaderRaw != preserve.oldRaw || app_is_paused
                    || sessionType != SessionType.SESSIONTYPE_NORMAL || lumiaSession != LUMIA_SESSION_DEFAULT
                    || previewIsVideoMode)) return null;
            primarySetupEpoch = new Object();
            if (pendingPrimaryRefresh != preserve) pendingPrimaryRefresh = null;
            waitingPrimaryRawLease = null; // explicit close invalidates deferred UI recovery
            if (onRawImageAvailableListener != null) onRawImageAvailableListener.clearFreshOwned();
            clearPrimaryTimeoutWatchdog();
            pendingPrimaryTimeout = null;
            isolationFresh = isolationFreshReserved = false;
            freshIsolationCapture = null; strictFreshRawOwner = null;
            cancelPrimaryIdentity();
            lumiaNrExposureTrace = null;
            if( captureSession != null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "close capture session");
                captureSession.close();
                clearCoherentPreviewExposure();
                captureSession = null;
            }
            if( extensionSession != null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "close extension session");
                if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
                    try {
                        extensionSession.close();
                    }
                    catch(CameraAccessException e) {
                        MyDebug.logStackTrace(TAG, "failed to close extensionSession", e);
                    }
                }
                extensionSession = null;
            }
            return primarySetupEpoch;
        }
    }

    @Override
    public void release() {
        LumiaWindowsArc.releaseCapturePlan(this);
        net.sourceforge.opencamera.LumiaLivingImage.stop();
        if( MyDebug.LOG )
            Log.d(TAG, "release: " + this);
        closeCaptureSession();
        CameraDevice camera_to_close = this.camera;
        synchronized( background_camera_lock ) {
            // set all to null straight away, as this can be called on background thread, but also
            // don't want to be in an incomplete state for other threads where camera is non-null but
            // previewBuilder is null
            previewBuilder = null;
            previewIsVideoMode = false;
            camera = null;
        }
        if( camera_to_close != null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "close camera: " + camera_to_close);
            camera_to_close.close();
            if( MyDebug.LOG )
                Log.d(TAG, "close camera complete: " + camera_to_close);
        }
        closePictureImageReader();
        /*if( previewImageReader != null ) {
            previewImageReader.close();
            previewImageReader = null;
        }*/
        if( thread != null ) {
            // should only close thread after closing the camera, otherwise we get messages "sending message to a Handler on a dead thread"
            // see https://sourceforge.net/p/opencamera/discussion/general/thread/32c2b01b/?limit=25
            thread.quitSafely();
            try {
                thread.join();
                thread = null;
                handler = null;
                executor = null;
            }
            catch(InterruptedException e) {
                MyDebug.logStackTrace(TAG, "InterruptedException", e);
            }
        }
        if( MyDebug.LOG )
            Log.d(TAG, "release exit: " + this);
    }

    @Override
    public void appIsPaused() {
        synchronized( background_camera_lock ) {
            this.app_is_paused = true;
            if (zslHistory != null) resetZsl();
        }
    }

    /** Enforce a minimum number of points in tonemap curves - needed due to Galaxy S10e having wrong behaviour if fewer
     *  than 16 or in some cases 32 points?! OnePlus 3T meanwhile has more gradual behaviour where it gets better at 64 points.
     */
    private float [] enforceMinTonemapCurvePoints(float[] in_values) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "enforceMinTonemapCurvePoints: " + Arrays.toString(in_values));
            Log.d(TAG, "length: " + in_values.length/2);
        }
        int min_points_c = 64;
        if( is_samsung ) {
            // Unfortunately odd bug on Samsung devices (at least S7 and S10e) where if more than 32 control points,
            // the maximum brightness value is reduced (can best be seen with 64 points, and using gamma==1.0).
            // Also note that Samsung devices also need at least 16 control points, or in some cases 32, due to problem
            // where things come out almost all black with some white. So choose 32!
            //min_points_c = 16;
            min_points_c = 32;
        }
        if( MyDebug.LOG )
            Log.d(TAG, "min_points_c: " + min_points_c);
        if( in_values.length >= 2*min_points_c ) {
            if( MyDebug.LOG )
                Log.d(TAG, "already enough points");
            return in_values; // fine
        }
        List<Pair<Float, Float>> points = new ArrayList<>();
        for(int i=0;i<in_values.length/2;i++) {
            Pair<Float, Float> point = new Pair<>(in_values[2*i], in_values[2*i+1]);
            points.add(point);
        }
        if( points.size() < 2 ) {
            Log.e(TAG, "less than 2 points?!");
            return in_values;
        }

        while( points.size() < min_points_c ) {
            // find largest interval, and subdivide
            int largest_indx = 0;
            float largest_dist = 0.0f;
            for(int i=0;i<points.size()-1;i++) {
                Pair<Float, Float> p0 = points.get(i);
                Pair<Float, Float> p1 = points.get(i+1);
                float dist = p1.first - p0.first;
                if( dist > largest_dist ) {
                    largest_indx = i;
                    largest_dist = dist;
                }
            }
            /*if( MyDebug.LOG )
                Log.d(TAG, "largest indx " + largest_indx + " dist: " + largest_dist);*/
            Pair<Float, Float> p0 = points.get(largest_indx);
            Pair<Float, Float> p1 = points.get(largest_indx+1);
            float mid_x = 0.5f*(p0.first + p1.first);
            float mid_y = 0.5f*(p0.second + p1.second);
            /*if( MyDebug.LOG )
                Log.d(TAG, "    insert: " + mid_x + " , " + mid_y);*/
            points.add(largest_indx+1, new Pair<>(mid_x, mid_y));
        }

        float [] out_values = new float[2*points.size()];
        for(int i=0;i<points.size();i++) {
            Pair<Float, Float> point = points.get(i);
            out_values[2*i] = point.first;
            out_values[2*i+1] = point.second;
            /*if( MyDebug.LOG )
                Log.d(TAG, "out point[" + i + "]: " + point.first + " , " + point.second);*/
        }
        return out_values;
    }

    private void closePictureImageReader() {
        synchronized (background_camera_lock) {
            waitingPrimaryRawLease = null; // explicit reader lifecycle cancels deferred UI recovery
            if (onRawImageAvailableListener != null) onRawImageAvailableListener.clearFreshOwned();
            clearPrimaryTimeoutWatchdog();
            pendingPrimaryTimeout = null;
            isolationFresh = isolationFreshReserved = false;
            freshIsolationCapture = null; strictFreshRawOwner = null;
            cancelPrimaryIdentity();
            if (zslPending != null) {
                handler.removeCallbacks(zslPending);
                if (zslPending.image != null) zslPending.image.close();
                zslPending = null;
            }
            resetZsl();
            zslHistory = null;
            if (lumia_capture_plan != null) resetLumiaBracket();
            if (lumia_order_fnf && lumiaPrecaptureStart != null)
                LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
            lumiaPrecapture = null;
            lumiaPrecaptureStart = null;
            dropLumiaSettleWait();
            lumiaFlashSettle.reset();
        }
        synchronized (lumia_fnf_lock) {
            if (lumia_order_fnf) {
                lumiaFnfResetLocked();
                lumia_fnf_request = null;
            }
        }
        if( MyDebug.LOG )
            Log.d(TAG, "closePictureImageReader()");
        if( imageReader != null ) {
            imageReader.close();
            imageReader = null;
            onImageAvailableListener = null;
        }
        if( imageReaderRaw != null ) {
            ImageReader closedReader = imageReaderRaw;
            closedReader.close();
            imageReaderRaw = null;
            onRawImageAvailableListener = null;
            // Existing explicit reader close owns this boundary; forget only that already-closed generation.
            synchronized (background_camera_lock) {
                exactRawLeases.forgetReader(closedReader);
            }
        }
    }

    private List<String> convertFocusModesToValues(int [] supported_focus_modes_arr) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "convertFocusModesToValues()");
            Log.d(TAG, "supported_focus_modes_arr: " + Arrays.toString(supported_focus_modes_arr));
        }
        if( supported_focus_modes_arr.length == 0 ) {
            if( MyDebug.LOG )
                Log.d(TAG, "no supported focus modes");
            return null;
        }
        List<Integer> supported_focus_modes = new ArrayList<>();
        for(Integer supported_focus_mode : supported_focus_modes_arr)
            supported_focus_modes.add(supported_focus_mode);
        List<String> output_modes = new ArrayList<>();
        // also resort as well as converting
        if( supported_focus_modes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) ) {
            output_modes.add("focus_mode_auto");
            if( MyDebug.LOG ) {
                Log.d(TAG, " supports focus_mode_auto");
            }
        }
        if( supported_focus_modes.contains(CaptureRequest.CONTROL_AF_MODE_MACRO) ) {
            output_modes.add("focus_mode_macro");
            if( MyDebug.LOG )
                Log.d(TAG, " supports focus_mode_macro");
        }
        if( supported_focus_modes.contains(CaptureRequest.CONTROL_AF_MODE_AUTO) ) {
            output_modes.add("focus_mode_locked");
            if( MyDebug.LOG ) {
                Log.d(TAG, " supports focus_mode_locked");
            }
        }
        if( supported_focus_modes.contains(CaptureRequest.CONTROL_AF_MODE_OFF) ) {
            if( ManualFocusRequestPolicy.offersInfinity(minimum_focus_distance, permitsFocusDistanceRequest()) ) {
                output_modes.add("focus_mode_infinity");
                if( MyDebug.LOG ) {
                    Log.d(TAG, " supports focus_mode_infinity");
                }
            }
            if( ManualFocusRequestPolicy.offersManualFocus(minimum_focus_distance, permitsFocusDistanceRequest()) ) {
                output_modes.add("focus_mode_manual2");
                if( MyDebug.LOG ) {
                    Log.d(TAG, " supports focus_mode_manual2");
                }
            }
        }
        if( supported_focus_modes.contains(CaptureRequest.CONTROL_AF_MODE_EDOF) ) {
            output_modes.add("focus_mode_edof");
            if( MyDebug.LOG )
                Log.d(TAG, " supports focus_mode_edof");
        }
        if( supported_focus_modes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) ) {
            output_modes.add("focus_mode_continuous_picture");
            if( MyDebug.LOG )
                Log.d(TAG, " supports focus_mode_continuous_picture");
        }
        if( supported_focus_modes.contains(CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO) ) {
            output_modes.add("focus_mode_continuous_video");
            if( MyDebug.LOG )
                Log.d(TAG, " supports focus_mode_continuous_video");
        }
        // An adjustable lens with only AF_OFF and no advertised key may now
        // have no selectable focus mode; do not make getCameraFeatures index it.
        if( !permitsFocusDistanceRequest() && output_modes.isEmpty() )
            return null;
        return output_modes;
    }

    public String getAPI() {
        return "Camera2 (Android L)";
    }

    /** Computes the zoom ratios to use, for devices that support zoom.
     * @param ratios   List to be filled with zoom ratios.
     * @param min_zoom Minimum zoom supported.
     * @param max_zoom Maximum zoom supported.
     * @return         Index of ratios list that is for 1x zoom.
     */
    public static int computeZoomRatios(List<Integer> ratios, float min_zoom, float max_zoom) {
        int zoom_value_1x;

        // prepare zoom rations > 1x
        // set 40 steps per 2x factor
        final double scale_factor_c = 1.0174796921026863936352862847966;
        List<Integer> zoom_ratios_above_one = new ArrayList<>();
        double zoom = scale_factor_c;
        while( zoom < max_zoom - 1.0e-5f ) {
            int zoom_ratio = (int)(zoom*100+1.0e-5);
            zoom_ratios_above_one.add(zoom_ratio);
            zoom *= scale_factor_c;
        }
        int max_zoom_ratio = (int)(max_zoom*100);
        if( zoom_ratios_above_one.isEmpty() || zoom_ratios_above_one.get(zoom_ratios_above_one.size()-1) != max_zoom_ratio ) {
            zoom_ratios_above_one.add(max_zoom_ratio);
        }
        int n_steps_above_one = zoom_ratios_above_one.size();
        if( MyDebug.LOG ) {
            Log.d(TAG, "n_steps_above_one: " + n_steps_above_one);
        }

        // now populate full zoom ratios

        // add minimum zoom
        ratios.add((int)(min_zoom*100));
        if( ratios.get(0)/100.0f < min_zoom ) {
            // fix for rounding down to less than the min_zoom
            // e.g. if min_zoom = 0.666, we'd have stored a zoom ratio of 66 which then would
            // convert back to 0.66
            ratios.set(0, ratios.get(0) + 1);
        }

        if( ratios.get(0) < 100 ) {
            int n_steps_below_one = Math.max(1, n_steps_above_one/5);
            // if the min zoom is < 1.0, we add multiple entries for 1x zoom, when using the zoom
            // seekbar it's easy for the user to zoom to exactly 1x
            int n_steps_one = Math.max(1, n_steps_above_one/10);
            if( MyDebug.LOG ) {
                Log.d(TAG, "n_steps_below_one: " + n_steps_below_one);
                Log.d(TAG, "n_steps_one: " + n_steps_one);
            }

            // add rest of zoom values < 1.0f
            zoom = min_zoom;
            final double scale_factor = Math.pow(1.0f / min_zoom, 1.0/(double)n_steps_below_one);
            if( MyDebug.LOG ) {
                Log.d(TAG, "scale_factor for below 1.0x: " + scale_factor);
            }
            for(int i=0;i<n_steps_below_one-1;i++) {
                zoom *= scale_factor;
                int zoom_ratio = (int)(zoom*100);
                if( zoom_ratio > ratios.get(0) ) {
                    // on some devices (e.g., Pixel 6 Pro), the second entry would equal the first entry, due to the rounding fix above
                    ratios.add(zoom_ratio);
                }
            }

            // add values for 1.0f (we add repeated values so for cameras with min_zoom < 1x, the zoom seekbar will snap to 1x)
            zoom_value_1x = ratios.size();
            for(int i=0;i<n_steps_one;i++)
                ratios.add(100);
        }
        else {
            zoom_value_1x = 0;
        }

        // add zoom values > 1.0f
        int n_steps_power_two = Math.max(1, (int)(0.5f+n_steps_above_one/15.0f));
        if( MyDebug.LOG ) {
            Log.d(TAG, "n_steps_power_two: " + n_steps_power_two);
        }
        for(int zoom_ratio : zoom_ratios_above_one) {
            ratios.add(zoom_ratio);

            if( zoom_ratio != zoom_ratios_above_one.get(zoom_ratios_above_one.size()-1) && zoom_ratio % 100 == 0 ) {
                int zoom_ratio_int = zoom_ratio/100;
                if( zoom_ratio_int != 0 && (zoom_ratio_int & (zoom_ratio_int-1)) == 0 ) {
                    // is power of 2 that isn't the max zoom
                    for(int i=0;i<n_steps_power_two-1;i++)
                        ratios.add(zoom_ratio);
                }
            }
        }

        return zoom_value_1x;
    }

    @Override
    public CameraFeatures getCameraFeatures() throws CameraControllerException {
        if( MyDebug.LOG )
            Log.d(TAG, "getCameraFeatures()");
        CameraFeatures camera_features = new CameraFeatures();
        /*if( true )
            throw new CameraControllerException();*/
        if( MyDebug.LOG ) {
            int hardware_level = characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
            switch (hardware_level) {
                case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY:
                    Log.d(TAG, "Hardware Level: LEGACY");
                    break;
                case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED:
                    Log.d(TAG, "Hardware Level: LIMITED");
                    break;
                case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL:
                    Log.d(TAG, "Hardware Level: FULL");
                    break;
                case CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3:
                    Log.d(TAG, "Hardware Level: Level 3");
                    break;
                default:
                    Log.e(TAG, "Unknown Hardware Level: " + hardware_level);
                    break;
            }

            int [] nr_modes = characteristics.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
            Log.d(TAG, "nr_modes:");
            if( nr_modes == null ) {
                Log.d(TAG, "    none");
            }
            else {
                for(int i=0;i<nr_modes.length;i++) {
                    Log.d(TAG, "    " + i + ": " + nr_modes[i]);
                }

            }

            if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ) {
                Capability [] capabilities = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_EXTENDED_SCENE_MODE_CAPABILITIES);
                Log.d(TAG, "extended scene mode capabilities:");
                if( capabilities == null ) {
                    Log.d(TAG, "    none");
                }
                else {
                    for(int i=0;i<capabilities.length;i++) {
                        Log.d(TAG, "    " + i + ": " + capabilities[i].getMode());
                    }
                }
            }
        }

        float min_zoom = 0.0f;
        float max_zoom = 0.0f;
        if( cameraIdSPhysical != null ) {
            // don't support zoom for physical lenses - problem on Galaxy S24+ that zooming on physical lense gives random colours!
            // but in general, the exposed zoom ranges don't seem correct for physical lenses
            // both the above are true for CONTROL_ZOOM_RATIO_RANGE and SCALER_AVAILABLE_MAX_DIGITAL_ZOOM
        }
        else if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ) {
            // use CONTROL_ZOOM_RATIO_RANGE on Android 11+, to support multiple cameras with zoom ratios
            // less than 1
            try {
                Range<Float> zoom_ratio_range = characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE);
                if( zoom_ratio_range != null ) {
                    min_zoom = zoom_ratio_range.getLower();
                    max_zoom = zoom_ratio_range.getUpper();
                }
                else {
                    if( MyDebug.LOG )
                        Log.d(TAG, "zoom_ratio_range not supported");
                }
            }
            catch(AssertionError e) {
                // have had this crash from characteristics.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) on Google Play for some older Samsung Galaxy A* and Nokia devices
                MyDebug.logStackTrace(TAG, "failed to CONTROL_ZOOM_RATIO_RANGE", e);
            }
        }
        else {
            min_zoom = 1.0f;
            max_zoom = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM);
        }
        camera_features.is_zoom_supported = max_zoom > 0.0f && min_zoom > 0.0f;
        if( MyDebug.LOG ) {
            Log.d(TAG, "min_zoom: " + min_zoom);
            Log.d(TAG, "max_zoom: " + max_zoom);
        }
        if( camera_features.is_zoom_supported ) {

            List<Integer> ratios = new ArrayList<>();
            this.zoom_value_1x = computeZoomRatios(ratios, min_zoom, max_zoom);

            camera_features.zoom_ratios = ratios;
            camera_features.max_zoom = camera_features.zoom_ratios.size()-1;
            this.zoom_ratios = camera_features.zoom_ratios;
            this.full_zoom_ratios = this.zoom_ratios;
            if( MyDebug.LOG ) {
                Log.d(TAG, "zoom_ratios: " + zoom_ratios);
            }
        }
        else {
            this.zoom_ratios = null;
            this.full_zoom_ratios = null;
        }

        int [] face_modes = characteristics.get(CameraCharacteristics.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES);
        camera_features.supports_face_detection = false;
        supports_face_detect_mode_simple = false;
        supports_face_detect_mode_full = false;
        for(int face_mode : face_modes) {
            if( MyDebug.LOG )
                Log.d(TAG, "face detection mode: " + face_mode);
            // we currently only make use of the "SIMPLE" features, documented as:
            // "Return face rectangle and confidence values only."
            // note that devices that support STATISTICS_FACE_DETECT_MODE_FULL (e.g., Nexus 6) don't return
            // STATISTICS_FACE_DETECT_MODE_SIMPLE in the list, so we have check for either
            if( face_mode == CameraCharacteristics.STATISTICS_FACE_DETECT_MODE_SIMPLE ) {
                camera_features.supports_face_detection = true;
                supports_face_detect_mode_simple = true;
                if( MyDebug.LOG )
                    Log.d(TAG, "supports simple face detection mode");
            }
            else if( face_mode == CameraCharacteristics.STATISTICS_FACE_DETECT_MODE_FULL ) {
                camera_features.supports_face_detection = true;
                supports_face_detect_mode_full = true;
                if( MyDebug.LOG )
                    Log.d(TAG, "supports full face detection mode");
            }
        }
        if( camera_features.supports_face_detection ) {
            int face_count = characteristics.get(CameraCharacteristics.STATISTICS_INFO_MAX_FACE_COUNT);
            if( face_count <= 0 ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "can't support face detection, as zero max face count");
                camera_features.supports_face_detection = false;
                supports_face_detect_mode_simple = false;
                supports_face_detect_mode_full = false;
            }
        }
        if( camera_features.supports_face_detection ) {
            // check we have scene mode CONTROL_SCENE_MODE_FACE_PRIORITY
            int [] values2 = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES);
            boolean has_face_priority = false;
            for(int value2 : values2) {
                if( value2 == CameraMetadata.CONTROL_SCENE_MODE_FACE_PRIORITY ) {
                    has_face_priority = true;
                    break;
                }
            }
            if( MyDebug.LOG )
                Log.d(TAG, "has_face_priority: " + has_face_priority);
            if( !has_face_priority ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "can't support face detection, as no CONTROL_SCENE_MODE_FACE_PRIORITY");
                camera_features.supports_face_detection = false;
                supports_face_detect_mode_simple = false;
                supports_face_detect_mode_full = false;
            }
        }

        int [] capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);

        CameraCharacteristics logical_characteristics;
        int [] logical_capabilities;
        if( cameraIdSPhysical != null ) {
            // If we have a physical camera ID, characteristics refer to the physical camera ID. But for some things,
            // we want to query the characteristics of the logical camera.
            CameraManager manager = (CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
            try {
                logical_characteristics = manager.getCameraCharacteristics(cameraIdS);
                logical_capabilities = logical_characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to get logical_characteristics for: " + cameraIdS, e);
                throw new CameraControllerException();
            }
            if( MyDebug.LOG )
                Log.d(TAG, "successfully obtained logical camera characteristics");
        }
        else {
            logical_characteristics = characteristics;
            logical_capabilities = capabilities;
        }

        //boolean capabilities_manual_sensor = false;
        boolean capabilities_manual_post_processing = false;
        boolean capabilities_raw = false;
        boolean capabilities_high_speed_video = false;
        boolean capabilities_10bit = false;
        for(int capability : capabilities) {
            /*if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR ) {
                // At least some Huawei devices (at least, the Huawei device model FIG-LX3, device code-name hi6250) don't
                // have REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR, but I had a user complain that HDR mode and manual ISO
                // had previously worked for them. Note that we still check below for SENSOR_INFO_SENSITIVITY_RANGE and
                // SENSOR_INFO_EXPOSURE_TIME_RANGE, so not checking REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR shouldn't
                // enable manual ISO/exposure on devices that don't support it.
                // Also may affect Samsung Galaxy A8(2018).
                // Instead we just block LEGACY devices (probably don't need to, again because we check
                // SENSOR_INFO_SENSITIVITY_RANGE and SENSOR_INFO_EXPOSURE_TIME_RANGE, but just in case).
                capabilities_manual_sensor = true;
            }
            else*/ if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING ) {
                capabilities_manual_post_processing = true;
            }
            else if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW ) {
                capabilities_raw = true;
            }
            /*else if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE ) {
                // see note below
                camera_features.supports_burst = true;
            }*/
            else if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO /*&& Build.VERSION.SDK_INT >= Build.VERSION_CODES.M*/ ) {
                // we test for at least Android M just to be safe (this is needed for createConstrainedHighSpeedCaptureSession())
                capabilities_high_speed_video = true;
            }
            else if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT ) {
                capabilities_10bit = true;
            }
            else if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "camera supports ultra high resolution");
            }
            else if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_STREAM_USE_CASE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "camera supports stream use cases");
                if( MyDebug.LOG ) {
                    long [] stream_use_cases = characteristics.get(CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES);
                    if( stream_use_cases != null ) {
                        for(long stream_use_case : stream_use_cases) {
                            if( MyDebug.LOG )
                                Log.d(TAG, "stream use case: " + stream_use_case);
                            if( stream_use_case == CameraCharacteristics.SCALER_AVAILABLE_STREAM_USE_CASES_CROPPED_RAW && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ) {
                                if( MyDebug.LOG )
                                    Log.d(TAG, "camera supports SCALER_AVAILABLE_STREAM_USE_CASES_CROPPED_RAW");
                            }
                        }
                    }
                }
            }
        }
        boolean capabilities_logical_multi_camera = false;
        for(int capability : logical_capabilities) {
            // to be safe, we check the REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA from the logical camera
            if( capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ) {
                // we test for at least Android 9 just to be safe (this is needed for getPhysicalCameraIds())
                if( MyDebug.LOG )
                    Log.d(TAG, "camera is a logical multi-camera");
                capabilities_logical_multi_camera = true;
            }
        }
        // At least some Huawei devices (at least, the Huawei device model FIG-LX3, device code-name hi6250) don't have
        // REQUEST_AVAILABLE_CAPABILITIES_BURST_CAPTURE, but I had a user complain that NR mode at least had previously
        // (before 1.45) worked for them. It might be that this can still work, just not at 20fps.
        // So instead set to true for all LIMITED devices. Still keep block for LEGACY devices (which definitely shouldn't
        // support fast burst - and which Open Camera never allowed with Camera2 before 1.45).
        // Also may affect Samsung Galaxy A8(2018).
        camera_features.supports_burst = CameraControllerManager2.isHardwareLevelSupported(characteristics, CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED);

        if( MyDebug.LOG ) {
            //Log.d(TAG, "capabilities_manual_sensor?: " + capabilities_manual_sensor);
            Log.d(TAG, "capabilities_manual_post_processing?: " + capabilities_manual_post_processing);
            Log.d(TAG, "capabilities_raw?: " + capabilities_raw);
            Log.d(TAG, "supports_burst?: " + camera_features.supports_burst);
            Log.d(TAG, "capabilities_high_speed_video?: " + capabilities_high_speed_video);
            Log.d(TAG, "capabilities_10bit?: " + capabilities_10bit);
        }

        /*if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ) {
            boolean supports_autoframing = false;
            Boolean bool = characteristics.get(CameraCharacteristics.CONTROL_AUTOFRAMING_AVAILABLE);
            if( bool != null && bool) {
                supports_autoframing = true;
            }
            if( MyDebug.LOG )
                Log.d(TAG, "supports_autoframing?: " + supports_autoframing);
        }*/

        StreamConfigurationMap configs;
        try {
            configs = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        }
        catch(IllegalArgumentException | NullPointerException e) {
            // have had IllegalArgumentException crashes from Google Play - unclear what the cause is, but at least fail gracefully
            // similarly for NullPointerException - note, these aren't from characteristics being null, but from
            // com.android.internal.util.Preconditions.checkArrayElementsNotNull (Preconditions.java:395) - all are from
            // Nexus 7 (2013)s running Android 8.1, but again better to fail gracefully
            MyDebug.logStackTrace(TAG, "failed to get SCALER_STREAM_CONFIGURATION_MAP", e);
            throw new CameraControllerException();
        }

        android.util.Size [] camera_picture_sizes = configs.getOutputSizes(ImageFormat.JPEG);

        camera_features.supports_jpeg_r = false;
        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && capabilities_10bit ) {
            long debug_time = 0;
            if( MyDebug.LOG ) {
                debug_time = System.currentTimeMillis();
            }

            android.util.Size [] jpeg_r_camera_picture_sizes = configs.getOutputSizes(ImageFormat.JPEG_R);
            if( jpeg_r_camera_picture_sizes != null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "JPEG_R sizes: " + Arrays.toString(jpeg_r_camera_picture_sizes));
                camera_features.supports_jpeg_r = true;
                // For simplicity, we only support JPEG_R if it has the same support as for JPEG.
                // Further checks are done below for getHighResolutionOutputSizes.
                // Note that extensions don't support JPEG_R (extension_characteristics.getExtensionSupportedSizes
                // is documented that it throws IllegalArgumentException if not JPEG or YUV_420_888).
                if( !sizeSubset(camera_picture_sizes, jpeg_r_camera_picture_sizes) ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "don't support JPEG_R: some picture sizes not supported");
                    camera_features.supports_jpeg_r = false;
                }

                if( camera_features.supports_jpeg_r ) {
                    // documentation says HLG10 must be supported by all devices with REQUEST_AVAILABLE_CAPABILITIES_DYNAMIC_RANGE_TEN_BIT,
                    // but check just to be safe
                    DynamicRangeProfiles profiles = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_DYNAMIC_RANGE_PROFILES);
                    if( profiles == null ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "don't support JPEG_R: no DynamicRangeProfiles");
                        camera_features.supports_jpeg_r = false;
                    }
                    else if( !profiles.getSupportedProfiles().contains(DynamicRangeProfiles.HLG10) ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "don't support JPEG_R: no HLG10");
                        camera_features.supports_jpeg_r = false;
                    }
                }
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "JPEG_R not supported");
            }

            if( MyDebug.LOG )
                Log.d(TAG, "time for jpeg_r testing: " + (System.currentTimeMillis() - debug_time));
        }

        camera_features.picture_sizes = new ArrayList<>();
        //if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.M )
        {
            android.util.Size [] camera_picture_sizes_hires = configs.getHighResolutionOutputSizes(ImageFormat.JPEG);
            if( camera_picture_sizes_hires != null ) {
                for(android.util.Size camera_size : camera_picture_sizes_hires) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "high resolution picture size: " + camera_size.getWidth() + " x " + camera_size.getHeight());
                    // Check not already listed? If it's listed in both, we'll add it later on when scanning camera_picture_sizes
                    // (and we don't want to set supports_burst to false for such a resolution).
                    boolean found = false;
                    for(android.util.Size sz : camera_picture_sizes) {
                        if( sz.equals(camera_size) ) {
                            found = true;
                            break;
                        }
                    }
                    if( !found ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "high resolution [non-burst] picture size: " + camera_size.getWidth() + " x " + camera_size.getHeight());
                        CameraController.Size size = new CameraController.Size(camera_size.getWidth(), camera_size.getHeight());
                        size.supports_burst = false;
                        camera_features.picture_sizes.add(size);
                    }
                }

                if( camera_features.supports_jpeg_r && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ) {
                    android.util.Size [] camera_picture_sizes_hires_jpeg_r = configs.getHighResolutionOutputSizes(ImageFormat.JPEG_R);
                    if( !sizeSubset(camera_picture_sizes_hires, camera_picture_sizes_hires_jpeg_r) ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "don't support JPEG_R: some high resolution (non-burst) picture sizes not supported");
                        camera_features.supports_jpeg_r = false;
                    }
                }
            }
        }
        if( camera_picture_sizes == null ) {
            // camera_picture_sizes is null on Samsung Galaxy Note 10+ and S20 for camera ID 4!
            Log.e(TAG, "no picture sizes returned by getOutputSizes");
            throw new CameraControllerException();
        }
        else {
            for(android.util.Size camera_size : camera_picture_sizes) {
                if( MyDebug.LOG )
                    Log.d(TAG, "picture size: " + camera_size.getWidth() + " x " + camera_size.getHeight());
                camera_features.picture_sizes.add(new CameraController.Size(camera_size.getWidth(), camera_size.getHeight()));
            }
        }
        // sizes are usually already sorted from high to low, but sort just in case
        // note some devices do have sizes in a not fully sorted order (e.g., Nokia 8)
        Collections.sort(camera_features.picture_sizes, new CameraController.SizeSorter());
        // test high resolution modes not supporting burst:
        //camera_features.picture_sizes.get(0).supports_burst = false;

        raw_size = null;
        if( capabilities_raw ) {
            android.util.Size [] raw_camera_picture_sizes = configs.getOutputSizes(ImageFormat.RAW_SENSOR);
            // The stock front RAW10 mode is17.42fps: Android lists it as high resolution.
            if(raw_camera_picture_sizes==null||raw_camera_picture_sizes.length==0)
                raw_camera_picture_sizes=configs.getHighResolutionOutputSizes(ImageFormat.RAW_SENSOR);

            if( raw_camera_picture_sizes == null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "RAW not supported, failed to get RAW_SENSOR sizes");
                want_raw = false; // just in case it got set to true somehow
            }
            else {
                for(android.util.Size size : raw_camera_picture_sizes) {
                    if( raw_size == null || size.getWidth()*size.getHeight() > raw_size.getWidth()*raw_size.getHeight() ) {
                        raw_size = size;
                    }
                }
                if( raw_size == null ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "RAW not supported, failed to find a raw size");
                    want_raw = false; // just in case it got set to true somehow
                }
                else {
                    if( MyDebug.LOG )
                        Log.d(TAG, "raw supported, raw size: " + raw_size.getWidth() + " x " + raw_size.getHeight());
                    camera_features.supports_raw = true;                
                }
            }
        }
        else {
            if( MyDebug.LOG )
                Log.d(TAG, "RAW capability not supported");
            want_raw = false; // just in case it got set to true somehow
        }

        if( MyDebug.LOG ) {
            Log.d(TAG, "output_formats: " + Arrays.toString(configs.getOutputFormats()));
        }

        ae_fps_ranges = new ArrayList<>();
        for (Range<Integer> r : characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)) {
            ae_fps_ranges.add(new int[] {r.getLower(), r.getUpper()});
        }
        Collections.sort(ae_fps_ranges, new CameraController.RangeSorter());
        if( MyDebug.LOG ) {
            Log.d(TAG, "Supported AE video fps ranges: ");
            for (int[] f : ae_fps_ranges) {
                Log.d(TAG, "   ae range: [" + f[0] + "-" + f[1] + "]");
            }
        }

        android.util.Size[] camera_video_sizes = configs.getOutputSizes(MediaRecorder.class);
        camera_features.video_sizes = new ArrayList<>();
        int min_fps = 9999;
        for(int[] r : this.ae_fps_ranges) {
            min_fps = Math.min(min_fps, r[0]);
        }
        if( camera_video_sizes == null ) {
            // camera_video_sizes is null on Samsung Galaxy Note 10+ and S20 for camera ID 4!
            Log.e(TAG, "no video sizes returned by getOutputSizes");
            throw new CameraControllerException();
        }
        else {
            for(android.util.Size camera_size : camera_video_sizes) {
                if( camera_size.getWidth() > 4096 || camera_size.getHeight() > 2160 )
                    continue; // Nexus 6 returns these, even though not supported?!
                long mfd = configs.getOutputMinFrameDuration(MediaRecorder.class, camera_size);
                int  max_fps = (int)((1.0 / mfd) * 1000000000L);
                ArrayList<int[]> fr = new ArrayList<>();
                fr.add(new int[] {min_fps, max_fps});
                CameraController.Size normal_video_size = new CameraController.Size(camera_size.getWidth(), camera_size.getHeight(), fr, false);
                camera_features.video_sizes.add(normal_video_size);
                if( MyDebug.LOG ) {
                    Log.d(TAG, "normal video size: " + normal_video_size);
                }
            }
        }
        Collections.sort(camera_features.video_sizes, new CameraController.SizeSorter());

        // don't support high speed if physical camera specified - seems unreliable on Pixel 6 Pro and Galaxy S24+
        if( capabilities_high_speed_video && cameraIdSPhysical == null ) {
            hs_fps_ranges = new ArrayList<>();
            camera_features.video_sizes_high_speed = new ArrayList<>();

            for (Range<Integer> r : configs.getHighSpeedVideoFpsRanges()) {
                // Some devices e.g. Pixel 6 Pro have high-speed fps ranges like [30-120]. We skip these because:
                // Firstly we'd risk choosing this for 60fps, when 60fps shouldn't require high-speed.
                // Secondly captureSessionHighSpeed.createHighSpeedRequestList() documentation says fps range
                // should have min==max, so we don't want to include high speed ranges where this isn't true.
                // Without this fix, Slow motion 0.5x (which uses 60fps) fails to start recording on Pixel 6 Pro.
                if( r.getLower().intValue() != r.getUpper().intValue() ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "skip high speed video fps range: " + r);
                    continue;
                }
                hs_fps_ranges.add(new int[] {r.getLower(), r.getUpper()});
            }
            Collections.sort(hs_fps_ranges, new CameraController.RangeSorter());
            if( MyDebug.LOG ) {
                Log.d(TAG, "Supported high speed video fps ranges: ");
                for (int[] f : hs_fps_ranges) {
                    Log.d(TAG, "   hs range: [" + f[0] + "-" + f[1] + "]");
                }
            }

            android.util.Size[] camera_video_sizes_high_speed = configs.getHighSpeedVideoSizes();
            for(android.util.Size camera_size : camera_video_sizes_high_speed) {
                ArrayList<int[]> fr = new ArrayList<>();
                for (Range<Integer> r : configs.getHighSpeedVideoFpsRangesFor(camera_size)) {
                    // see comment above for why we require min==max
                    if( r.getLower().intValue() != r.getUpper().intValue() ) {
                        continue;
                    }
                    int [] this_fps_range = new int[] { r.getLower(), r.getUpper()};
                    // In theory, all fps ranges returned by getHighSpeedVideoFpsRangesFor() should surely be
                    // a subset of fps ranges returned by getHighSpeedVideoFpsRanges(), but we check just in case
                    // (when deciding whether slow motion or high speed frame rates are supported, this means we
                    // only need to check the frame rates of particular video sizes, as done in
                    // MyApplicationInterface.getSupportedVideoCaptureRates()).
                    boolean found = false;
                    for(int [] hs_fps_range : hs_fps_ranges) {
                        if( Arrays.equals(hs_fps_range, this_fps_range) ) {
                            found = true;
                            break;
                        }
                    }
                    if( !found ) {
                        if( MyDebug.LOG )
                            Log.e(TAG, "video size " + camera_size + " has high speed frame rate " + Arrays.toString(this_fps_range) + " that wasn't returned by configs.getHighSpeedVideoFpsRanges()");
                        continue;
                    }
                    fr.add(this_fps_range);
                }
                if (camera_size.getWidth() > 4096 || camera_size.getHeight() > 2160)
                    continue; // just in case? see above
                CameraController.Size hs_video_size = new CameraController.Size(camera_size.getWidth(), camera_size.getHeight(), fr, true);
                if (MyDebug.LOG) {
                    Log.d(TAG, "high speed video size: " + hs_video_size);
                }
                camera_features.video_sizes_high_speed.add(hs_video_size);
            }
            Collections.sort(camera_features.video_sizes_high_speed, new CameraController.SizeSorter());
        }

        android.util.Size [] camera_preview_sizes = configs.getOutputSizes(SurfaceTexture.class);
        camera_features.preview_sizes = new ArrayList<>();
        Point display_size = new Point();
        Activity activity = (Activity)context;
        if( Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R ) {
            // use non-deprecated equivalent of Display.getRealSize()
            WindowMetrics window_metrics = activity.getWindowManager().getCurrentWindowMetrics();
            final Rect bounds = window_metrics.getBounds();
            display_size.x = bounds.width();
            display_size.y = bounds.height();
        }
        else {
            Display display = activity.getWindowManager().getDefaultDisplay();
            display.getRealSize(display_size);
        }
        // getRealSize() is adjusted based on the current rotation, but we still want
        // display_size.x > display_size.y as preview resolutions also have width > height
        if( display_size.x < display_size.y ) {
            //noinspection SuspiciousNameCombination
            display_size.set(display_size.y, display_size.x);
        }
        if( MyDebug.LOG )
            Log.d(TAG, "display_size: " + display_size.x + " x " + display_size.y);
        if( camera_preview_sizes == null ) {
            // camera_preview_sizes is null on Samsung Galaxy Note 10+ and S20 for camera ID 4!
            Log.e(TAG, "no preview sizes returned by getOutputSizes");
            throw new CameraControllerException();
        }
        else {
            for(android.util.Size camera_size : camera_preview_sizes) {
                if( MyDebug.LOG )
                    Log.d(TAG, "preview size: " + camera_size.getWidth() + " x " + camera_size.getHeight());
                if( camera_size.getWidth() > Math.max(display_size.x, 1280) || camera_size.getHeight() > Math.max(display_size.y, 720) ) {
                    // Nexus 6 returns these, even though not supported?! (get green corruption lines if we allow these)
                    // Google Camera filters anything larger than height 1080, with a todo saying to use device's measurements
                    // But we only considering filtering if also greater than width 1280 or height 720, as these should be fine - also
                    // need to account for running in multi-window mode - we don't want to exclude all preview resolutions just because the
                    // window size was small!
                    continue;
                }
                camera_features.preview_sizes.add(new CameraController.Size(camera_size.getWidth(), camera_size.getHeight()));
            }
        }

        final boolean use_cache = true;
        //final boolean use_cache = false;
        if( extension_characteristics == null ) {
            // no extension characteristics
        }
        else if( use_cache && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && camera_features_cache != null ) {
            // read extensions info from cache for performance
            if( MyDebug.LOG )
                Log.d(TAG, "read vendor extensions info from cache");
            if( camera_features_cache.supported_extensions != null )
                camera_features.supported_extensions = new ArrayList<>(camera_features_cache.supported_extensions);
            if( camera_features_cache.supported_extensions_zoom != null )
                camera_features.supported_extensions_zoom = new ArrayList<>(camera_features_cache.supported_extensions_zoom);

            if( camera_features.supported_extensions != null ) {
                for(int extension : camera_features.supported_extensions) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "vendor extension: " + extension);
                    List<android.util.Size> extension_picture_sizes = camera_features_cache.extension_picture_sizes_map.get(extension);
                    List<android.util.Size> extension_preview_sizes = camera_features_cache.extension_preview_sizes_map.get(extension);
                    boolean has_picture_resolution = updatePictureSizesForExtension(camera_features.picture_sizes, extension_picture_sizes, extension);
                    boolean has_preview_resolution = updatePreviewSizesForExtension(camera_features.preview_sizes, extension_preview_sizes, extension);
                    if( has_picture_resolution && has_preview_resolution ) {
                        // fine
                    }
                    else {
                        if( MyDebug.LOG )
                            Log.e(TAG, "cached extension not actually supported?!: " + extension);
                        camera_features.supported_extensions.remove((Integer)extension);
                        camera_features.supported_extensions_zoom.remove((Integer)extension);
                    }
                }
            }
            if( MyDebug.LOG )
                Log.d(TAG, "done read vendor extensions info from cache");
        }
        else if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
            if( MyDebug.LOG )
                Log.d(TAG, "check for vendor extensions");
            Map<Integer, List<android.util.Size>> extension_picture_sizes_map = new Hashtable<>();
            Map<Integer, List<android.util.Size>> extension_preview_sizes_map = new Hashtable<>();

            List<Integer> extensions = null;
            try {
                extensions = extension_characteristics.getSupportedExtensions();
            }
            catch(Exception e) {
                // have IllegalArgumentException at least from Google Play crashes
                if( MyDebug.LOG )
                    Log.e(TAG, "exception from getSupportedExtensions");
            }
            if( extensions != null ) {
                camera_features.supported_extensions = new ArrayList<>();
                camera_features.supported_extensions_zoom = new ArrayList<>();
                for(int extension : extensions) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "vendor extension: " + extension);

                    try {
                        // we assume that the allowed extension sizes are a subset of the full sizes - makes things easier to manage

                        List<android.util.Size> extension_picture_sizes = extension_characteristics.getExtensionSupportedSizes(extension, ImageFormat.JPEG);
                        if( MyDebug.LOG )
                            Log.d(TAG, "    extension_picture_sizes: " + extension_picture_sizes);
                        boolean has_picture_resolution = updatePictureSizesForExtension(camera_features.picture_sizes, extension_picture_sizes, extension);

                        List<android.util.Size> extension_preview_sizes = extension_characteristics.getExtensionSupportedSizes(extension, SurfaceTexture.class);
                        if( MyDebug.LOG )
                            Log.d(TAG, "    extension_preview_sizes: " + extension_preview_sizes);
                        boolean has_preview_resolution = updatePreviewSizesForExtension(camera_features.preview_sizes, extension_preview_sizes, extension);

                        if( has_picture_resolution && has_preview_resolution ) {
                            if( MyDebug.LOG )
                                Log.d(TAG, "    extension is supported: " + extension);
                            camera_features.supported_extensions.add(extension);
                            extension_picture_sizes_map.put(extension, extension_picture_sizes);
                            extension_preview_sizes_map.put(extension, extension_preview_sizes);

                            if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ) {
                                Set<CaptureRequest.Key> extension_supported_request_keys = extension_characteristics.getAvailableCaptureRequestKeys(extension);
                                for(CaptureRequest.Key<?> key : extension_supported_request_keys) {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "    supported capture request key: " + key.getName());
                                    if( key == CaptureRequest.CONTROL_ZOOM_RATIO ) {
                                        camera_features.supported_extensions_zoom.add(extension);
                                    }
                                }
                                Set<CaptureResult.Key> extension_supported_result_keys = extension_characteristics.getAvailableCaptureResultKeys(extension);
                                for(CaptureResult.Key<?> key : extension_supported_result_keys) {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "    supported capture result key: " + key.getName());
                                }
                            }
                            if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ) {
                                if( MyDebug.LOG ) {
                                    Log.d(TAG, "    isCaptureProcessProgressAvailable: " + extension_characteristics.isCaptureProcessProgressAvailable(extension));
                                }
                            }
                        }
                    }
                    catch(Exception exception) {
                        // have IllegalArgumentException from getExtensionSupportedSizes() and getAvailableCaptureRequestKeys() at least from Google Play crashes
                        if( MyDebug.LOG )
                            Log.e(TAG, "exception trying to query extension: " + extension);
                        camera_features.supported_extensions.remove((Integer)extension);
                        camera_features.supported_extensions_zoom.remove((Integer)extension);
                        extension_picture_sizes_map.remove(extension);
                        extension_preview_sizes_map.remove(extension);
                    }
                }
            }

            // add to cache
            CameraFeaturesCache cache = new CameraFeaturesCache(camera_features, extension_picture_sizes_map, extension_preview_sizes_map);
            camera_features_caches.put(cameraIdS, cache);
            if( MyDebug.LOG )
                Log.d(TAG, "done check for vendor extensions");
        }
        // save to local fields:
        this.supported_extensions_zoom = camera_features.supported_extensions_zoom;

        if( characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ) {
            int [] supported_flash_modes_arr = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES); // Android format
            List<Integer> supported_flash_modes = new ArrayList<>();
            for(Integer supported_flash_mode : supported_flash_modes_arr)
                supported_flash_modes.add(supported_flash_mode);

            camera_features.supported_flash_values = new ArrayList<>();
            // also resort as well as converting

            // documentation for CONTROL_AE_AVAILABLE_MODES says the following modes are always supported:
            camera_features.supported_flash_values.add("flash_off");
            camera_features.supported_flash_values.add("flash_auto");
            camera_features.supported_flash_values.add("flash_on");
            camera_features.supported_flash_values.add("flash_torch");

            if( !use_fake_precapture ) {
                if( supported_flash_modes.contains(CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH_REDEYE) ) {
                    camera_features.supported_flash_values.add("flash_red_eye");
                    if( MyDebug.LOG ) {
                        Log.d(TAG, " supports flash_red_eye");
                    }
                }
            }

            /*if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM && supported_flash_modes.contains(CaptureRequest.CONTROL_AE_MODE_ON_LOW_LIGHT_BOOST_BRIGHTNESS_PRIORITY) ) {
                this.supports_low_light_boost = true;
                if( MyDebug.LOG ) {
                    Log.d(TAG, " supports low light boost");
                }
            }*/
        }
        else if( (getFacing() == Facing.FACING_FRONT) ) {
            camera_features.supported_flash_values = new ArrayList<>();
            camera_features.supported_flash_values.add("flash_off");
            camera_features.supported_flash_values.add("flash_frontscreen_auto");
            camera_features.supported_flash_values.add("flash_frontscreen_on");
            camera_features.supported_flash_values.add("flash_frontscreen_torch");
        }

        Float minimum_focus_distance_f = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE); // may be null on some devices
        if( minimum_focus_distance_f != null ) {
            camera_features.minimum_focus_distance = minimum_focus_distance_f;
            if( MyDebug.LOG )
                Log.d(TAG, "minimum_focus_distance: " + camera_features.minimum_focus_distance);
        }
        else {
            camera_features.minimum_focus_distance = 0.0f;
        }
        // save to local fields:
        this.minimum_focus_distance = camera_features.minimum_focus_distance;

        int [] supported_focus_modes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES); // Android format
        camera_features.supported_focus_values = convertFocusModesToValues(supported_focus_modes); // convert to our format (also resorts)
        if( camera_features.supported_focus_values != null && camera_features.supported_focus_values.contains("focus_mode_manual2") ) {
            camera_features.supports_focus_bracketing = true;
        }
        if( camera_features.supported_focus_values != null ) {
            // prefer continuous focus mode
            if( camera_features.supported_focus_values.contains("focus_mode_continuous_picture") ) {
                initial_focus_mode = "focus_mode_continuous_picture";
            }
            else {
                // just go with the first one
                initial_focus_mode = camera_features.supported_focus_values.get(0);
            }
            if( MyDebug.LOG )
                Log.d(TAG, "initial_focus_mode: " + initial_focus_mode);
        }
        else {
            initial_focus_mode = null;
        }

        camera_features.max_num_focus_areas = characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF);

        camera_features.is_exposure_lock_supported = true;

        camera_features.is_white_balance_lock_supported = true;

        camera_features.is_optical_stabilization_supported = false;
        int [] supported_optical_stabilization_modes = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION);
        if( supported_optical_stabilization_modes != null ) {
            for(int supported_optical_stabilization_mode : supported_optical_stabilization_modes) {
                if( supported_optical_stabilization_mode == CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON ) {
                    camera_features.is_optical_stabilization_supported = true;
                    break;
                }
            }
        }
        if( MyDebug.LOG )
            Log.d(TAG, "is_optical_stabilization_supported: " + camera_features.is_optical_stabilization_supported);
        supports_optical_stabilization = camera_features.is_optical_stabilization_supported;

        camera_features.is_video_stabilization_supported = false;
        int [] supported_video_stabilization_modes = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES);
        if( supported_video_stabilization_modes != null ) {
            for(int supported_video_stabilization_mode : supported_video_stabilization_modes) {
                if( supported_video_stabilization_mode == CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON ) {
                    camera_features.is_video_stabilization_supported = true;
                    break;
                }
            }
        }
        if( MyDebug.LOG )
            Log.d(TAG, "is_video_stabilization_supported: " + camera_features.is_video_stabilization_supported);

        camera_features.is_photo_video_recording_supported = CameraControllerManager2.isHardwareLevelSupported(characteristics, CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED);
        supports_photo_video_recording = camera_features.is_photo_video_recording_supported;

        int [] white_balance_modes = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
        if( white_balance_modes != null ) {
            for(int value : white_balance_modes) {
                // n.b., Galaxy S10e for front and ultra-wide cameras offers CONTROL_AWB_MODE_OFF despite
                // capabilities_manual_post_processing==false; if we don't check for capabilities_manual_post_processing,
                // adjusting white balance temperature seems to work, but seems safest to require
                // capabilities_manual_post_processing anyway
                if( value == CameraMetadata.CONTROL_AWB_MODE_OFF && capabilities_manual_post_processing && allowManualWB() ) {
                    camera_features.supports_white_balance_temperature = true;
                    camera_features.min_temperature = min_white_balance_temperature_c;
                    camera_features.max_temperature = max_white_balance_temperature_c;
                    if( MyDebug.LOG ) {
                        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA ) {
                            int [] color_correction_modes = characteristics.get(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_MODES);
                            if( color_correction_modes != null ) {
                                for(int color_correction_mode : color_correction_modes) {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "color_correction_mode: " + color_correction_mode);
                                }
                            }
                        }
                    }
                }
            }
        }
        for( CaptureRequest.Key<?> key : characteristics.getAvailableCaptureRequestKeys() ) {
            if ("org.lineageos.lumia.camera.zslTriggerTime".equals(key.getName())) {
                zslTrigger = new CaptureRequest.Key<>(key.getName(), Long.class);
                zslState = new CaptureResult.Key<>("org.lineageos.lumia.camera.zslAppState", int[].class);
            }
            if( "org.lineageos.lumia.camera.kelvin".equals(key.getName()) ) {
                camera_settings.lumia_kelvin_key = new CaptureRequest.Key<>(key.getName(), int[].class);
                camera_features.supports_white_balance_temperature = true;
                camera_features.min_temperature = 2300;
                camera_features.max_temperature = 7500;
            }
        }
        supports_white_balance_temperature = camera_features.supports_white_balance_temperature;

        // see note above
        //if( capabilities_manual_sensor )
        if( CameraControllerManager2.isHardwareLevelSupported(characteristics, CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED) )
        {
            Range<Integer> iso_range = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE); // may be null on some devices
            if( iso_range != null ) {
                camera_features.supports_iso_range = true;
                camera_features.min_iso = iso_range.getLower();
                camera_features.max_iso = iso_range.getUpper();
                // we only expose exposure_time if iso_range is supported
                Range<Long> exposure_time_range = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE); // may be null on some devices
                if( exposure_time_range != null ) {
                    camera_features.supports_exposure_time = true;
                    camera_features.supports_expo_bracketing = true;
                    camera_features.max_expo_bracketing_n_images = max_expo_bracketing_n_images;
                    camera_features.min_exposure_time = exposure_time_range.getLower();
                    camera_features.max_exposure_time = exposure_time_range.getUpper();
                    if( ( is_samsung_galaxy_s || is_samsung_galaxy_f ) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ) {
                        // seems we can get away with longer exposure on some devices (e.g., Galaxy S10e claims only max of 0.1s, but works with 1/3s)
                        // but Android 11 on Samsung devices also introduces a bug where manual exposure gets ignored if different to the preview,
                        // and since the max preview rate is limited to 1/5s (see max_preview_exposure_time_c), there's no point
                        // going above this!
                        // update: as of 1.54, we now can go above the max_preview_exposure_time_c, by using RequestTagType.RUN_POST_CAPTURE
                        // (see adjustPreviewToStill())
                        if( MyDebug.LOG )
                            Log.d(TAG, "boost max_exposure_time, was: " + camera_features.max_exposure_time);
                        camera_features.max_exposure_time = Math.max(camera_features.max_exposure_time, 1000000000L/2);
                    }

                    if( MyDebug.LOG ) {
                        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA ) {
                            // check for mixed manual/auto ISO and exposure:
                            int [] priority_modes = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_PRIORITY_MODES);
                            if( priority_modes != null ) {
                                for(int priority_mode : priority_modes) {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "priority_mode: " + priority_mode);
                                }
                            }
                        }
                    }
                }
            }
        }
        // save to local fields:
        this.supports_exposure_time = camera_features.supports_exposure_time;
        this.min_exposure_time = camera_features.min_exposure_time;
        this.max_exposure_time = camera_features.max_exposure_time;

        Range<Integer> exposure_range = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
        camera_features.min_exposure = exposure_range.getLower();
        camera_features.max_exposure = exposure_range.getUpper();
        camera_features.exposure_step = characteristics.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP).floatValue();
        net.sourceforge.opencamera.LumiaWindowsArc.aeStepSixths = camera_features.exposure_step * 6f; // R09: EV to Windows ARC
        net.sourceforge.opencamera.LumiaWindowsArc.activeArray = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE); // R17 zoom of ARC stills

        camera_features.can_disable_shutter_sound = true;

        if( capabilities_manual_post_processing ) {
            Integer tonemap_max_curve_points = characteristics.get(CameraCharacteristics.TONEMAP_MAX_CURVE_POINTS);
            if( tonemap_max_curve_points != null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "tonemap_max_curve_points: " + tonemap_max_curve_points);

                int [] tonemap_modes = characteristics.get(CameraCharacteristics.TONEMAP_AVAILABLE_TONE_MAP_MODES);
                if( tonemap_modes == null ) {
                    // if no tonemap modes, can't support tonemapping
                    if( MyDebug.LOG )
                        Log.d(TAG, "tonemap_modes is null");
                }
                else {
                    boolean supports_tonemap_contrast_curve = false;
                    for(int tonemap_mode : tonemap_modes) {
                        if( tonemap_mode == CaptureRequest.TONEMAP_MODE_PRESET_CURVE ) {
                            supports_tonemap_preset_curve = true;
                        }
                        else if( tonemap_mode == CaptureRequest.TONEMAP_MODE_CONTRAST_CURVE ) {
                            supports_tonemap_contrast_curve = true;
                        }
                    }
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "supports_tonemap_preset_curve: " + supports_tonemap_preset_curve);
                        Log.d(TAG, "supports_tonemap_contrast_curve: " + supports_tonemap_contrast_curve);
                    }

                    // if supports_tonemap_contrast_curve==false, don't bother supporting tonemapping (in theory we could support the preset curves alone, but not supported for simplicity)
                    // if supports_tonemap_contrast_curve==true but supports_tonemap_preset_curve==false, we'll still support tonemapping, but always use contrast curves
                    if( supports_tonemap_contrast_curve ) {
                        camera_features.tonemap_max_curve_points = tonemap_max_curve_points;
                        // for now we only expose supporting of custom tonemap curves if there are enough curve points for all the
                        // profiles we support
                        // remember to divide by 2 if we're comparing against the raw array length!
                        camera_features.supports_tonemap_curve =
                                tonemap_max_curve_points >= tonemap_log_max_curve_points_c &&
                                        tonemap_max_curve_points >= jtvideo_values.length/2 &&
                                        tonemap_max_curve_points >= jtlog_values.length/2 &&
                                        tonemap_max_curve_points >= jtlog2_values.length/2;
                    }
                }
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "tonemap_max_curve_points is null");
            }
        }
        if( MyDebug.LOG )
            Log.d(TAG, "supports_tonemap_curve?: " + camera_features.supports_tonemap_curve);

        float [] apertures = characteristics.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES);
        //float [] apertures = new float[]{1.5f, 1.9f, 2.0f, 2.2f, 2.4f, 4.0f, 8.0f, 16.0f}; // test
        if( MyDebug.LOG )
            Log.d(TAG, "apertures: " + Arrays.toString(apertures));
        // no point supporting if only a single aperture
        if( apertures != null && apertures.length > 1 ) {
            camera_features.apertures = apertures;
        }

        SizeF view_angle = CameraControllerManager2.computeViewAngles(characteristics);
        camera_features.view_angle_x = view_angle.getWidth();
        camera_features.view_angle_y = view_angle.getHeight();

        if( capabilities_logical_multi_camera && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ) {
            // to be safe, read from the logical camera characteristics
            camera_features.physical_camera_ids = logical_characteristics.getPhysicalCameraIds();
            if( MyDebug.LOG )
                Log.d(TAG, "physical_camera_ids: " + camera_features.physical_camera_ids);
            if( camera_features.physical_camera_ids.size() <= 1 ) {
                // no point supporting
                camera_features.physical_camera_ids = null;
            }
        }

        if( !camera_features.supports_jpeg_r ) {
            want_jpeg_r = false; // just in case it got set to true somehow
        }

        return camera_features;
    }

    @Override
    public List<Integer> setZoomSticky(boolean sticky) {
        if( this.zoom_ratios != null ) {
            int current_zoom_ratio = this.zoom_ratios.get(current_zoom_value);

            if( sticky ) {
                // reset
                this.zoom_ratios = this.full_zoom_ratios;
            }
            else {
                List<Integer> new_zoom_ratios = new ArrayList<>();
                int old_ratio = -1;
                for(int ratio : full_zoom_ratios) {
                    if( ratio != old_ratio ) {
                        new_zoom_ratios.add(ratio);
                        old_ratio = ratio;
                    }
                }
                this.zoom_ratios = new_zoom_ratios;
            }

            // adjust current_zoom_value to new value
            current_zoom_value = 0;
            for(int i=0;i<zoom_ratios.size();i++) {
                if( current_zoom_ratio == zoom_ratios.get(i) ) {
                    current_zoom_value = i;
                }
            }
        }

        return this.zoom_ratios;
    }

    /** Returns true iff every entry in camera_sizes is also a member of alt_camera_sizes (order
     *  doesn't matter).
     */
    public static boolean sizeSubset(int [] camera_widths, int [] camera_heights, int [] alt_camera_widths, int [] alt_camera_heights) {
        if( camera_widths == null && camera_heights == null)
            return true;
        if( alt_camera_widths == null && alt_camera_heights == null)
            return false;
        for(int i=0;i<camera_widths.length;i++) {
            boolean found = false;
            for(int j=0;j<alt_camera_widths.length;j++) {
                if( camera_widths[i] == alt_camera_widths[j] && camera_heights[i] == alt_camera_heights[j] ) {
                    found = true;
                    break;
                }
            }
            if( !found )
                return false;
        }
        return true;
    }

    private static boolean sizeSubset(android.util.Size [] camera_sizes, android.util.Size [] alt_camera_sizes) {
        int [] camera_widths = null;
        int [] camera_heights = null;
        int [] alt_camera_widths = null;
        int [] alt_camera_heights = null;
        if( camera_sizes != null ) {
            camera_widths = new int[camera_sizes.length];
            camera_heights = new int[camera_sizes.length];
            for(int i=0;i<camera_sizes.length;i++) {
                camera_widths[i] = camera_sizes[i].getWidth();
                camera_heights[i] = camera_sizes[i].getHeight();
            }
        }
        if( alt_camera_sizes != null ) {
            alt_camera_widths = new int[alt_camera_sizes.length];
            alt_camera_heights = new int[alt_camera_sizes.length];
            for(int i=0;i<alt_camera_sizes.length;i++) {
                alt_camera_widths[i] = alt_camera_sizes[i].getWidth();
                alt_camera_heights[i] = alt_camera_sizes[i].getHeight();
            }
        }
        return sizeSubset(camera_widths, camera_heights, alt_camera_widths, alt_camera_heights);
    }

    /** For each of the picture_sizes, update the CameraController.Size.supported_extensions field to record if that resolution
     *  supports the supplied extension.
     * @param picture_sizes           Picture sizes to update.
     * @param extension_picture_sizes Picture sizes supported by the extension.
     * @param extension               Extension to test.
     * @return                        If false, then none of the picture_sizes are supported by this extension.
     */
    private boolean updatePictureSizesForExtension(List<CameraController.Size> picture_sizes, List<android.util.Size> extension_picture_sizes, int extension) {
        boolean has_picture_resolution = false;
        for(CameraController.Size size : picture_sizes) {
            if( extension_picture_sizes.contains(new android.util.Size(size.width, size.height)) ) {
                if( MyDebug.LOG ) {
                    Log.d(TAG, "    picture size supports extension: " + size.width + " , " + size.height);
                }
                has_picture_resolution = true;
                if( size.supported_extensions == null ) {
                    size.supported_extensions = new ArrayList<>();
                }
                size.supported_extensions.add(extension);
            }
            else {
                if( MyDebug.LOG ) {
                    Log.d(TAG, "    picture size does NOT support extension: " + size.width + " , " + size.height);
                }
            }
        }
        return has_picture_resolution;
    }

    /** For each of the preview_sizes, update the CameraController.Size.supported_extensions field to record if that resolution
     *  supports the supplied extension.
     * @param preview_sizes           Preview sizes to update.
     * @param extension_preview_sizes Preview sizes supported by the extension.
     * @param extension               Extension to test.
     * @return                        If false, then none of the preview_sizes are supported by this extension.
     */
    private boolean updatePreviewSizesForExtension(List<CameraController.Size> preview_sizes, List<android.util.Size> extension_preview_sizes, int extension) {
        boolean has_preview_resolution = false;
        for(CameraController.Size size : preview_sizes) {
            if( extension_preview_sizes.contains(new android.util.Size(size.width, size.height)) ) {
                if( MyDebug.LOG ) {
                    Log.d(TAG, "    preview size supports extension: " + size.width + " , " + size.height);
                }
                has_preview_resolution = true;
                if( size.supported_extensions == null ) {
                    size.supported_extensions = new ArrayList<>();
                }
                size.supported_extensions.add(extension);
            }
            else {
                if( MyDebug.LOG ) {
                    Log.d(TAG, "    preview size does NOT support extension: " + size.width + " , " + size.height);
                }
            }
        }
        return has_preview_resolution;
    }

    public boolean shouldCoverPreview() {
        return !has_received_frame;
    }

    public void resetCoverPreview() {
        this.has_received_frame = false;
    }

    private String convertSceneMode(int value2) {
        String value;
        switch( value2 ) {
        case CameraMetadata.CONTROL_SCENE_MODE_ACTION:
            value = "action";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_BARCODE:
            value = "barcode";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_BEACH:
            value = "beach";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_CANDLELIGHT:
            value = "candlelight";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_DISABLED:
            value = SCENE_MODE_DEFAULT;
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_FIREWORKS:
            value = "fireworks";
            break;
        // "hdr" no longer available in Camera2
        /*case CameraMetadata.CONTROL_SCENE_MODE_HIGH_SPEED_VIDEO:
            // new for Camera2
            value = "high-speed-video";
            break;*/
        case CameraMetadata.CONTROL_SCENE_MODE_LANDSCAPE:
            value = "landscape";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_NIGHT:
            value = "night";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_NIGHT_PORTRAIT:
            value = "night-portrait";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_PARTY:
            value = "party";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_PORTRAIT:
            value = "portrait";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_SNOW:
            value = "snow";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_SPORTS:
            value = "sports";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_STEADYPHOTO:
            value = "steadyphoto";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_SUNSET:
            value = "sunset";
            break;
        case CameraMetadata.CONTROL_SCENE_MODE_THEATRE:
            value = "theatre";
            break;
        default:
            if( MyDebug.LOG )
                Log.d(TAG, "unknown scene mode: " + value2);
            value = null;
            break;
        }
        return value;
    }

    @Override
    public SupportedValues setSceneMode(String value) {
        if( MyDebug.LOG )
            Log.d(TAG, "setSceneMode: " + value);
        // we convert to/from strings to be compatible with original Android Camera API
        int [] values2 = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES);
        boolean has_disabled = false;
        List<String> values = new ArrayList<>();
        if( values2 != null ) {
            // CONTROL_AVAILABLE_SCENE_MODES is supposed to always be available, but have had some (rare) crashes from Google Play due to being null
            for(int value2 : values2) {
                if( value2 == CameraMetadata.CONTROL_SCENE_MODE_DISABLED )
                    has_disabled = true;
                String this_value = convertSceneMode(value2);
                if( this_value != null ) {
                    values.add(this_value);
                }
            }
        }
        if( !has_disabled ) {
            values.add(0, SCENE_MODE_DEFAULT);
        }
        SupportedValues supported_values = checkModeIsSupported(values, value, SCENE_MODE_DEFAULT);
        if( supported_values != null ) {
            int selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_DISABLED;
            switch(supported_values.selected_value) {
                case "action":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_ACTION;
                    break;
                case "barcode":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_BARCODE;
                    break;
                case "beach":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_BEACH;
                    break;
                case "candlelight":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_CANDLELIGHT;
                    break;
                case SCENE_MODE_DEFAULT:
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_DISABLED;
                    break;
                case "fireworks":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_FIREWORKS;
                    break;
                // "hdr" no longer available in Camera2
                case "landscape":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_LANDSCAPE;
                    break;
                case "night":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_NIGHT;
                    break;
                case "night-portrait":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_NIGHT_PORTRAIT;
                    break;
                case "party":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_PARTY;
                    break;
                case "portrait":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_PORTRAIT;
                    break;
                case "snow":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_SNOW;
                    break;
                case "sports":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_SPORTS;
                    break;
                case "steadyphoto":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_STEADYPHOTO;
                    break;
                case "sunset":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_SUNSET;
                    break;
                case "theatre":
                    selected_value2 = CameraMetadata.CONTROL_SCENE_MODE_THEATRE;
                    break;
                default:
                    if (MyDebug.LOG)
                        Log.d(TAG, "unknown selected_value: " + supported_values.selected_value);
                    break;
            }

            camera_settings.scene_mode = selected_value2;
            if( camera_settings.setSceneMode(previewBuilder) ) {
                try {
                    setRepeatingRequest();
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to set scene mode", e);
                }
            }
        }
        return supported_values;
    }
    
    @Override
    public String getSceneMode() {
        if( previewBuilder.get(CaptureRequest.CONTROL_SCENE_MODE) == null )
            return null;
        int value2 = previewBuilder.get(CaptureRequest.CONTROL_SCENE_MODE);
        return convertSceneMode(value2);
    }

    @Override
    public boolean sceneModeAffectsFunctionality() {
        // Camera2 API doesn't seem to have any warnings that changing scene mode can affect available functionality
        return false;
    }

    private String convertColorEffect(int value2) {
        String value;
        switch( value2 ) {
        case CameraMetadata.CONTROL_EFFECT_MODE_AQUA:
            value = "aqua";
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_BLACKBOARD:
            value = "blackboard";
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_MONO:
            value = "mono";
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_NEGATIVE:
            value = "negative";
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_OFF:
            value = COLOR_EFFECT_DEFAULT;
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_POSTERIZE:
            value = "posterize";
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_SEPIA:
            value = "sepia";
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_SOLARIZE:
            value = "solarize";
            break;
        case CameraMetadata.CONTROL_EFFECT_MODE_WHITEBOARD:
            value = "whiteboard";
            break;
        default:
            if( MyDebug.LOG )
                Log.d(TAG, "unknown effect mode: " + value2);
            value = null;
            break;
        }
        return value;
    }

    @Override
    public SupportedValues setColorEffect(String value) {
        if( MyDebug.LOG )
            Log.d(TAG, "setColorEffect: " + value);
        // we convert to/from strings to be compatible with original Android Camera API
        int [] values2 = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_EFFECTS);
        if( values2 == null ) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for(int value2 : values2) {
            String this_value = convertColorEffect(value2);
            if( this_value != null ) {
                values.add(this_value);
            }
        }
        SupportedValues supported_values = checkModeIsSupported(values, value, COLOR_EFFECT_DEFAULT);
        if( supported_values != null ) {
            int selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_OFF;
            switch(supported_values.selected_value) {
                case "aqua":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_AQUA;
                    break;
                case "blackboard":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_BLACKBOARD;
                    break;
                case "mono":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_MONO;
                    break;
                case "negative":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_NEGATIVE;
                    break;
                case COLOR_EFFECT_DEFAULT:
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_OFF;
                    break;
                case "posterize":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_POSTERIZE;
                    break;
                case "sepia":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_SEPIA;
                    break;
                case "solarize":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_SOLARIZE;
                    break;
                case "whiteboard":
                    selected_value2 = CameraMetadata.CONTROL_EFFECT_MODE_WHITEBOARD;
                    break;
                default:
                    if (MyDebug.LOG)
                        Log.d(TAG, "unknown selected_value: " + supported_values.selected_value);
                    break;
            }

            camera_settings.color_effect = selected_value2;
            if( camera_settings.setColorEffect(previewBuilder) ) {
                try {
                    setRepeatingRequest();
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to set color effect", e);
                }
            }
        }
        return supported_values;
    }

    @Override
    public String getColorEffect() {
        if( previewBuilder.get(CaptureRequest.CONTROL_EFFECT_MODE) == null )
            return null;
        int value2 = previewBuilder.get(CaptureRequest.CONTROL_EFFECT_MODE);
        return convertColorEffect(value2);
    }

    private String convertWhiteBalance(int value2) {
        String value;
        switch( value2 ) {
        case CameraMetadata.CONTROL_AWB_MODE_AUTO:
            value = WHITE_BALANCE_DEFAULT;
            break;
        case CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT:
            value = "cloudy-daylight";
            break;
        case CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT:
            value = "daylight";
            break;
        case CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT:
            value = "fluorescent";
            break;
        case CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT:
            value = "incandescent";
            break;
        case CameraMetadata.CONTROL_AWB_MODE_SHADE:
            value = "shade";
            break;
        case CameraMetadata.CONTROL_AWB_MODE_TWILIGHT:
            value = "twilight";
            break;
        case CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT:
            value = "warm-fluorescent";
            break;
        case CameraMetadata.CONTROL_AWB_MODE_OFF:
            value = "manual";
            break;
        default:
            if( MyDebug.LOG )
                Log.d(TAG, "unknown white balance: " + value2);
            value = null;
            break;
        }
        return value;
    }

    /** Whether we should allow manual white balance, even if the device supports CONTROL_AWB_MODE_OFF.
     */
    private boolean allowManualWB() {
        boolean is_nexus6 = Build.MODEL.toLowerCase(Locale.US).contains("nexus 6");
        // manual white balance doesn't seem to work on Nexus 6!
        return !is_nexus6;
    }

    @Override
    public SupportedValues setWhiteBalance(String value) {
        if( MyDebug.LOG )
            Log.d(TAG, "setWhiteBalance: " + value);
        // we convert to/from strings to be compatible with original Android Camera API
        int [] values2 = characteristics.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
        if( values2 == null ) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for(int value2 : values2) {
            String this_value = convertWhiteBalance(value2);
            if( this_value != null ) {
                if( value2 == CameraMetadata.CONTROL_AWB_MODE_OFF && !supports_white_balance_temperature ) {
                    // filter
                }
                else {
                    values.add(this_value);
                }
            }
        }
        {
            // re-order so that auto is first, manual is second
            boolean has_auto = values.remove(WHITE_BALANCE_DEFAULT);
            boolean has_manual = values.remove("manual");
            if( has_manual )
                values.add(0, "manual");
            if( has_auto )
                values.add(0, WHITE_BALANCE_DEFAULT);
        }
        SupportedValues supported_values = checkModeIsSupported(values, value, WHITE_BALANCE_DEFAULT);
        if( supported_values != null ) {
            int selected_value2 = CameraMetadata.CONTROL_AWB_MODE_AUTO;
            switch(supported_values.selected_value) {
                case WHITE_BALANCE_DEFAULT:
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_AUTO;
                    break;
                case "cloudy-daylight":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT;
                    break;
                case "daylight":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT;
                    break;
                case "fluorescent":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_FLUORESCENT;
                    break;
                case "incandescent":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT;
                    break;
                case "shade":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_SHADE;
                    break;
                case "twilight":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_TWILIGHT;
                    break;
                case "warm-fluorescent":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_WARM_FLUORESCENT;
                    break;
                case "manual":
                    selected_value2 = CameraMetadata.CONTROL_AWB_MODE_OFF;
                    break;
                default:
                    if (MyDebug.LOG)
                        Log.d(TAG, "unknown selected_value: " + supported_values.selected_value);
                    break;
            }

            camera_settings.white_balance = selected_value2;
            if( camera_settings.lumia_unity_gains ) {
                camera_settings.lumia_unity_gains = false;
                previewBuilder.set(CaptureRequest.COLOR_CORRECTION_GAINS, null);
                previewBuilder.set(CaptureRequest.CONTROL_AWB_MODE, null); // force the mode to be set again
            }
            if( camera_settings.setWhiteBalance(previewBuilder) ) {
                try {
                    setRepeatingRequest();
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to set white balance", e);
                }
            }
        }
        return supported_values;
    }

    @Override
    public String getWhiteBalance() {
        if( previewBuilder.get(CaptureRequest.CONTROL_AWB_MODE) == null )
            return null;
        int value2 = previewBuilder.get(CaptureRequest.CONTROL_AWB_MODE);
        return convertWhiteBalance(value2);
    }

    @Override
    // Returns whether white balance temperature was modified
    public boolean setWhiteBalanceTemperature(int temperature) {
        if( MyDebug.LOG )
            Log.d(TAG, "setWhiteBalanceTemperature: " + temperature);
        if( camera_settings.white_balance == temperature ) {
            if( MyDebug.LOG )
                Log.d(TAG, "already set");
            return false;
        }
        try {
            temperature = Math.max(temperature, camera_settings.lumia_kelvin_key != null ? 2300 : min_white_balance_temperature_c);
            temperature = Math.min(temperature, camera_settings.lumia_kelvin_key != null ? 7500 : max_white_balance_temperature_c);
            camera_settings.white_balance_temperature = temperature;
            if( camera_settings.setWhiteBalance(previewBuilder) ) {
                setRepeatingRequest();
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set white balance temperature", e);
        }
        return true;
    }

    @Override
    public int getWhiteBalanceTemperature() {
        return camera_settings.white_balance_temperature;
    }

    private String convertAntiBanding(int value2) {
        String value;
        switch( value2 ) {
        case CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO:
            value = ANTIBANDING_DEFAULT;
            break;
        case CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ:
            value = "50hz";
            break;
        case CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ:
            value = "60hz";
            break;
        case CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_OFF:
            value = "off";
            break;
        default:
            if( MyDebug.LOG )
                Log.d(TAG, "unknown antibanding: " + value2);
            value = null;
            break;
        }
        return value;
    }

    @Override
    public SupportedValues setAntiBanding(String value) {
        if( MyDebug.LOG )
            Log.d(TAG, "setAntiBanding: " + value);
        // we convert to/from strings to be compatible with original Android Camera API
        int [] values2 = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_ANTIBANDING_MODES );
        if( values2 == null ) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for(int value2 : values2) {
            String this_value = convertAntiBanding(value2);
            if( this_value != null ) {
                values.add(this_value);
            }
        }
        SupportedValues supported_values = checkModeIsSupported(values, value, ANTIBANDING_DEFAULT);
        if( supported_values != null ) {
            // for antibanding, if the requested value isn't available, we don't modify it at all
            // (so we stick with the device's default setting)
            if( supported_values.selected_value.equals(value) ) {
                int selected_value2 = CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO;
                switch(supported_values.selected_value) {
                    case ANTIBANDING_DEFAULT:
                        selected_value2 = CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_AUTO;
                        break;
                    case "50hz":
                        selected_value2 = CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_50HZ;
                        break;
                    case "60hz":
                        selected_value2 = CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_60HZ;
                        break;
                    case "off":
                        selected_value2 = CameraMetadata.CONTROL_AE_ANTIBANDING_MODE_OFF;
                        break;
                    default:
                        if( MyDebug.LOG )
                            Log.d(TAG, "unknown selected_value: " + supported_values.selected_value);
                        break;
                }

                camera_settings.has_antibanding = true;
                camera_settings.antibanding = selected_value2;
                if( camera_settings.setAntiBanding(previewBuilder) ) {
                    try {
                        setRepeatingRequest();
                    }
                    catch(CameraAccessException e) {
                        MyDebug.logStackTrace(TAG, "failed to set antibanding", e);
                    }
                }
            }
        }
        return supported_values;
    }

    @Override
    public String getAntiBanding() {
        if( previewBuilder.get(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE) == null )
            return null;
        int value2 = previewBuilder.get(CaptureRequest.CONTROL_AE_ANTIBANDING_MODE);
        return convertAntiBanding(value2);
    }

    private String convertEdgeMode(int value2) {
        String value;
        switch( value2 ) {
        case CameraMetadata.EDGE_MODE_FAST:
            value = "fast";
            break;
        case CameraMetadata.EDGE_MODE_HIGH_QUALITY:
            value = "high_quality";
            break;
        case CameraMetadata.EDGE_MODE_OFF:
            value = "off";
            break;
        case CameraMetadata.EDGE_MODE_ZERO_SHUTTER_LAG:
            // we don't make use of zero shutter lag
            value = null;
            break;
        default:
            if( MyDebug.LOG )
                Log.d(TAG, "unknown edge_mode: " + value2);
            value = null;
            break;
        }
        return value;
    }

    @Override
    public SupportedValues setEdgeMode(String value) {
        if( MyDebug.LOG )
            Log.d(TAG, "setEdgeMode: " + value);
        int [] values2 = characteristics.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
        if( values2 == null ) {
            return null;
        }
        List<String> values = new ArrayList<>();
        values.add(EDGE_MODE_DEFAULT);
        for(int value2 : values2) {
            String this_value = convertEdgeMode(value2);
            if( this_value != null ) {
                values.add(this_value);
            }
        }
        SupportedValues supported_values = checkModeIsSupported(values, value, EDGE_MODE_DEFAULT);
        if( supported_values != null ) {
            // for edge mode, if the requested value isn't available, we don't modify it at all
            if( supported_values.selected_value.equals(value) ) {
                boolean has_edge_mode = false;
                int selected_value2 = CameraMetadata.EDGE_MODE_FAST;
                // if EDGE_MODE_DEFAULT, this means to stick with the device default
                if( !value.equals(EDGE_MODE_DEFAULT) ) {
                    switch(supported_values.selected_value) {
                        case "fast":
                            has_edge_mode = true;
                            selected_value2 = CameraMetadata.EDGE_MODE_FAST;
                            break;
                        case "high_quality":
                            has_edge_mode = true;
                            selected_value2 = CameraMetadata.EDGE_MODE_HIGH_QUALITY;
                            break;
                        case "off":
                            has_edge_mode = true;
                            selected_value2 = CameraMetadata.EDGE_MODE_OFF;
                            break;
                        default:
                            if( MyDebug.LOG )
                                Log.d(TAG, "unknown selected_value: " + supported_values.selected_value);
                            break;
                    }
                }

                if( camera_settings.has_edge_mode != has_edge_mode || camera_settings.edge_mode != selected_value2 ) {
                    camera_settings.has_edge_mode = has_edge_mode;
                    camera_settings.edge_mode = selected_value2;
                    if( camera_settings.setEdgeMode(previewBuilder) ) {
                        try {
                            setRepeatingRequest();
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to set edge_mode", e);
                        }
                    }
                }
            }
        }
        return supported_values;
    }

    @Override
    public String getEdgeMode() {
        if( previewBuilder.get(CaptureRequest.EDGE_MODE) == null )
            return null;
        int value2 = previewBuilder.get(CaptureRequest.EDGE_MODE);
        return convertEdgeMode(value2);
    }

    private String convertNoiseReductionMode(int value2) {
        String value;
        switch( value2 ) {
        case CameraMetadata.NOISE_REDUCTION_MODE_FAST:
            value = "fast";
            break;
        case CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY:
            value = "high_quality";
            break;
        case CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL:
            value = "minimal";
            break;
        case CameraMetadata.NOISE_REDUCTION_MODE_OFF:
            value = "off";
            break;
        case CameraMetadata.NOISE_REDUCTION_MODE_ZERO_SHUTTER_LAG:
            // we don't make use of zero shutter lag
            value = null;
            break;
        default:
            if( MyDebug.LOG )
                Log.d(TAG, "unknown noise_reduction_mode: " + value2);
            value = null;
            break;
        }
        return value;
    }

    @Override
    public SupportedValues setNoiseReductionMode(String value) {
        if( MyDebug.LOG )
            Log.d(TAG, "setNoiseReductionMode: " + value);
        int [] values2 = characteristics.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES );
        if( values2 == null ) {
            return null;
        }
        List<String> values = new ArrayList<>();
        values.add(NOISE_REDUCTION_MODE_DEFAULT);
        for(int value2 : values2) {
            String this_value = convertNoiseReductionMode(value2);
            if( this_value != null ) {
                values.add(this_value);
            }
        }
        SupportedValues supported_values = checkModeIsSupported(values, value, NOISE_REDUCTION_MODE_DEFAULT);
        if( supported_values != null ) {
            // for noise reduction, if the requested value isn't available, we don't modify it at all
            if( supported_values.selected_value.equals(value) ) {
                boolean has_noise_reduction_mode = false;
                int selected_value2 = CameraMetadata.NOISE_REDUCTION_MODE_FAST;
                // if NOISE_REDUCTION_MODE_DEFAULT, this means to stick with the device default
                if( !value.equals(NOISE_REDUCTION_MODE_DEFAULT) ) {
                    switch(supported_values.selected_value) {
                        case "fast":
                            has_noise_reduction_mode = true;
                            selected_value2 = CameraMetadata.NOISE_REDUCTION_MODE_FAST;
                            break;
                        case "high_quality":
                            has_noise_reduction_mode = true;
                            selected_value2 = CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY;
                            break;
                        case "minimal":
                            /*if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.M )*/ {
                                has_noise_reduction_mode = true;
                                selected_value2 = CameraMetadata.NOISE_REDUCTION_MODE_MINIMAL;
                            }
                            /*else {
                                // shouldn't ever be here, as NOISE_REDUCTION_MODE_MINIMAL shouldn't be a supported value!
                                // treat as fast instead
                                Log.e(TAG, "noise reduction minimal, but pre-Android M!");
                                has_noise_reduction_mode = true;
                                selected_value2 = CameraMetadata.NOISE_REDUCTION_MODE_FAST;
                            }*/
                            break;
                        case "off":
                            has_noise_reduction_mode = true;
                            selected_value2 = CameraMetadata.NOISE_REDUCTION_MODE_OFF;
                            break;
                        default:
                            if( MyDebug.LOG )
                                Log.d(TAG, "unknown selected_value: " + supported_values.selected_value);
                            break;
                    }
                }

                if( camera_settings.has_noise_reduction_mode != has_noise_reduction_mode || camera_settings.noise_reduction_mode != selected_value2 ) {
                    camera_settings.has_noise_reduction_mode = has_noise_reduction_mode;
                    camera_settings.noise_reduction_mode = selected_value2;
                    if( camera_settings.setNoiseReductionMode(previewBuilder) ) {
                        try {
                            setRepeatingRequest();
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to set noise_reduction_mode", e);
                        }
                    }
                }
            }
        }
        return supported_values;
    }

    @Override
    public String getNoiseReductionMode() {
        if( previewBuilder.get(CaptureRequest.NOISE_REDUCTION_MODE) == null )
            return null;
        int value2 = previewBuilder.get(CaptureRequest.NOISE_REDUCTION_MODE);
        return convertNoiseReductionMode(value2);
    }

    @Override
    public SupportedValues setISO(String value) {
        // not supported for CameraController2 - but Camera2 devices that don't support manual ISO can call this,
        // so assume this is for auto ISO
        this.setManualISO(false, 0);
        return null;
    }

    @Override
    public String getISOKey() {
        return "";
    }

    @Override
    public void setManualISO(boolean manual_iso, int iso) {
        if( MyDebug.LOG )
            Log.d(TAG, "setManualISO: " + manual_iso);
        try {
            if( manual_iso ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "switch to iso: " + iso);
                Range<Integer> iso_range = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE); // may be null on some devices
                if( iso_range == null ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "iso not supported");
                    return;
                }
                if( MyDebug.LOG )
                    Log.d(TAG, "iso range from " + iso_range.getLower() + " to " + iso_range.getUpper());

                camera_settings.has_iso = true;
                iso = Math.max(iso, iso_range.getLower());
                iso = Math.min(iso, iso_range.getUpper());
                camera_settings.iso = iso;
            }
            else {
                camera_settings.has_iso = false;
                camera_settings.iso = 0;
            }
            updateUseFakePrecaptureMode(camera_settings.flash_value);

            if( camera_settings.setAEMode(previewBuilder, false) ) {
                setRepeatingRequest();
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set ISO", e);
        }
    }

    @Override
    public boolean isManualISO() {
        return camera_settings.has_iso;
    }

    @Override
    // Returns whether ISO was modified
    // N.B., use setManualISO() to switch between auto and manual mode
    public boolean setISO(int iso) {
        if( MyDebug.LOG )
            Log.d(TAG, "setISO: " + iso);
        if( camera_settings.iso == iso ) {
            if( MyDebug.LOG )
                Log.d(TAG, "already set");
            return false;
        }
        try {
            camera_settings.iso = iso;
            if( camera_settings.setAEMode(previewBuilder, false) ) {
                setRepeatingRequest();
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set ISO", e);
        }
        return true;
    }

    @Override
    public int getISO() {
        return camera_settings.iso;
    }

    @Override
    public long getExposureTime() {
        return camera_settings.exposure_time;
    }

    @Override
    // Returns whether exposure time was modified
    // N.B., use setISO(String) to switch between auto and manual mode
    public boolean setExposureTime(long exposure_time) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setExposureTime: " + exposure_time);
            Log.d(TAG, "current exposure time: " + camera_settings.exposure_time);
        }
        if( camera_settings.exposure_time == exposure_time ) {
            if( MyDebug.LOG )
                Log.d(TAG, "already set");
            return false;
        }
        try {
            camera_settings.exposure_time = exposure_time;
            if( camera_settings.setAEMode(previewBuilder, false) ) {
                setRepeatingRequest();
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set exposure time", e);
        }
        return true;
    }

    @Override
    public void setAperture(float aperture) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setAperture: " + aperture);
            Log.d(TAG, "current aperture: " + camera_settings.aperture);
        }
        if( camera_settings.has_aperture && camera_settings.aperture == aperture ) {
            if( MyDebug.LOG )
                Log.d(TAG, "already set");
        }
        try {
            camera_settings.has_aperture = true;
            camera_settings.aperture = aperture;
            if( camera_settings.setAperture(previewBuilder) ) {
                setRepeatingRequest();
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set aperture", e);
        }
    }

    @Override
    public Size getPictureSize() {
        return new Size(picture_width, picture_height);
    }

    @Override
    public void setPictureSize(int width, int height) {
        if( MyDebug.LOG )
            Log.d(TAG, "setPictureSize: " + width + " x " + height);
        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }
        if( hasCaptureSession() ) {
            // can only call this when captureSession not created - as the surface of the imageReader we create has to match the surface we pass to the captureSession
            if( MyDebug.LOG )
                Log.e(TAG, "can't set picture size when captureSession running!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        this.picture_width = width;
        this.picture_height = height;
    }

    @Override
    public void setJpegR(boolean want_jpeg_r) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setJpegR: " + want_jpeg_r);
        }
        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }
        if( this.want_jpeg_r == want_jpeg_r ) {
            return;
        }
        if( hasCaptureSession() ) {
            // can only call this when captureSession not created - as it affects how we create the imageReader
            if( MyDebug.LOG )
                Log.e(TAG, "can't set jpeg_r when captureSession running!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        this.want_jpeg_r = want_jpeg_r;
    }

    @Override
    public void setRaw(boolean want_raw, int max_raw_images) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setRaw: " + want_raw);
            Log.d(TAG, "max_raw_images: " + max_raw_images);
        }
        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }
        if( this.want_raw == want_raw && this.max_raw_images == max_raw_images ) {
            return;
        }
        if( want_raw && this.raw_size == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "can't set raw when raw not supported");
            return;
        }
        if( hasCaptureSession() ) {
            // can only call this when captureSession not created - as it affects how we create the imageReader
            if( MyDebug.LOG )
                Log.e(TAG, "can't set raw when captureSession running!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        this.want_raw = want_raw;
        this.max_raw_images = max_raw_images;
    }

    boolean isWantRaw() {
        return this.want_raw;
    }

    @Override
    public void setVideoHighSpeed(boolean want_video_high_speed) {
        if( MyDebug.LOG )
            Log.d(TAG, "setVideoHighSpeed: " + want_video_high_speed);
        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }
        if( this.want_video_high_speed == want_video_high_speed ) {
            return;
        }
        if( hasCaptureSession() ) {
            // can only call this when captureSession not created - as it affects how we create the session
            if( MyDebug.LOG )
                Log.e(TAG, "can't set high speed when captureSession running!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        this.want_video_high_speed = want_video_high_speed;
        this.is_video_high_speed = false; // reset just to be safe
    }

    @Override
    public void setCameraExtension(boolean enabled, int extension) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setCameraExtension?: " + enabled);
            Log.d(TAG, "extension: " + extension);
        }

        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }
        if( sessionType == (enabled ? SessionType.SESSIONTYPE_EXTENSION : SessionType.SESSIONTYPE_NORMAL) && this.camera_extension == (enabled ? extension : 0) ) {
            // quick exit
            if( MyDebug.LOG )
                Log.d(TAG, "    no change");
            return;
        }
        if( hasCaptureSession() ) {
            // can only call this when captureSession not created - as it affects how we create the imageReader
            if( MyDebug.LOG )
                Log.e(TAG, "can't set extension when captureSession running!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }

        if( enabled != (sessionType == SessionType.SESSIONTYPE_EXTENSION) ) {
            if( MyDebug.LOG )
                Log.d(TAG, "turning extension session on or off");
            // Ideally we'd probably only create the previewBuilder when starting the preview (so we
            // start off with a "fresh" one), but for now at least ensure we start off with a fresh
            // previewBuilder when enabling extensions (and might as well do so when disabling
            // extensions too).
            // This saves us having to set capture request parameters back to their defaults, and is
            // also useful for modes like CONTROL_AE_ANTIBANDING_MODE where there isn't an obvious
            // "default" to set (in theory extensions mode should just ignore such keys, but it'd be
            // nicer to never set them).
            previewBuilder = null;
            createPreviewRequest();
        }

        if( enabled ) {
            this.sessionType = SessionType.SESSIONTYPE_EXTENSION;
            this.camera_extension = extension;
        }
        else {
            this.sessionType = SessionType.SESSIONTYPE_NORMAL;
            this.camera_extension = 0;
        }
    }

    @Override
    public boolean isCameraExtension() {
        return this.sessionType == SessionType.SESSIONTYPE_EXTENSION;
    }

    @Override
    public int getCameraExtension() {
        if( isCameraExtension() )
            return camera_extension;
        return -1;
    }

    @Override
    public void setBurstType(BurstType burst_type) {
        if( burst_type == BurstType.BURSTTYPE_FOCUS && !permitsFocusDistanceRequest() )
            return;
        if( MyDebug.LOG )
            Log.d(TAG, "setBurstType: " + burst_type);
        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }
        if( this.burst_type == burst_type ) {
            return;
        }
        /*if( hasCaptureSession() ) {
            // can only call this when captureSession not created - as it affects how we create the imageReader
            if( MyDebug.LOG )
                Log.e(TAG, "can't set burst type when captureSession running!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }*/
        this.burst_type = burst_type;
        updateUseFakePrecaptureMode(camera_settings.flash_value);
        camera_settings.setAEMode(previewBuilder, false); // may need to set the ae mode, as flash is disabled for burst modes
    }

    @Override
    public BurstType getBurstType() {
        return burst_type;
    }

    @Override
    public void setExpoBracketingNImages(int n_images) {
        if( MyDebug.LOG )
            Log.d(TAG, "setExpoBracketingNImages: " + n_images);
        if( n_images <= 1 || (n_images % 2) == 0 ) {
            if( MyDebug.LOG )
                Log.e(TAG, "n_images should be an odd number greater than 1");
            throw new RuntimeException("n_images should be an odd number greater than 1"); // throw as RuntimeException, as this is a programming error
        }
        if( n_images > max_expo_bracketing_n_images ) {
            n_images = max_expo_bracketing_n_images;
            if( MyDebug.LOG )
                Log.e(TAG, "limiting n_images to max of " + n_images);
        }
        this.expo_bracketing_n_images = n_images;
    }

    @Override
    public void setExpoBracketingStops(double stops) {
        if( MyDebug.LOG )
            Log.d(TAG, "setExpoBracketingStops: " + stops);
        if( stops <= 0.0 ) {
            if( MyDebug.LOG )
                Log.e(TAG, "stops should be positive");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        this.expo_bracketing_stops = stops;
    }

    @Override
    public void setDummyCaptureHack(boolean dummy_capture_hack) {
        if( MyDebug.LOG )
            Log.d(TAG, "setDummyCaptureHack: " + dummy_capture_hack);
        this.dummy_capture_hack = dummy_capture_hack;
    }

    /* Lumia: the front sensor (Ducati) ignores an exposure write in the frame after a
     * write, so in a captureBurst() every second bracket frame keeps the previous exposure
     * while its metadata reports the new one (measured: RAW signal of the 66 ms frame equal
     * to the 44 ms frame). Frame-by-frame bracket capture is consistent; use it for the front camera. */
    private boolean lumiaFastBurst() {
        return (use_expo_fast_burst || (lumia_capture_plan != null && LumiaWindowsArc.lowLightFrames != null))
                && !("talkman".equals(Build.DEVICE) && "1".equals(cameraIdS));
    }

    @Override
    public void setUseExpoFastBurst(boolean use_expo_fast_burst) {
        if( MyDebug.LOG )
            Log.d(TAG, "setUseExpoFastBurst: " + use_expo_fast_burst);
        this.use_expo_fast_burst = use_expo_fast_burst;
    }

    @Override
    public boolean isCaptureFastBurst() {
        // BURSTTYPE_FOCUS photos are captured at a slow rate, so fine to return false for that (means
        // devices can still use highest resolutions)
        return this.burst_type != BurstType.BURSTTYPE_NONE && this.burst_type != BurstType.BURSTTYPE_FOCUS;
    }

    @Override
    public boolean isCapturingBurst() {
        if( this.burst_type == BurstType.BURSTTYPE_NONE )
            return false;
        if( burst_type == BurstType.BURSTTYPE_CONTINUOUS )
            return continuous_burst_in_progress || n_burst > 0 || n_burst_raw > 0;
        return getBurstTotal() > 1 && getNBurstTaken() < getBurstTotal();
    }

    @Override
    public int getNBurstTaken() {
        return n_burst_taken;
    }

    @Override
    public int getBurstTotal() {
        if( burst_type == BurstType.BURSTTYPE_CONTINUOUS )
            return 0; // total burst size is unknown
        return n_burst_total;
    }

    @Override
    public void setBurstNImages(int burst_requested_n_images) {
        if( MyDebug.LOG )
            Log.d(TAG, "setBurstNImages: " + burst_requested_n_images);
        this.burst_requested_n_images = burst_requested_n_images;
    }

    @Override
    public void setBurstForNoiseReduction(boolean burst_for_noise_reduction, boolean noise_reduction_low_light) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setBurstForNoiseReduction: " + burst_for_noise_reduction);
            Log.d(TAG, "noise_reduction_low_light: " + noise_reduction_low_light);
        }
        this.burst_for_noise_reduction = burst_for_noise_reduction;
        this.noise_reduction_low_light = noise_reduction_low_light;
    }

    @Override
    public boolean isContinuousBurstInProgress() {
        return continuous_burst_in_progress;
    }

    @Override
    public void stopContinuousBurst() {
        if( MyDebug.LOG )
            Log.d(TAG, "stopContinuousBurst");
        continuous_burst_in_progress = false;
    }

    @Override
    public void stopFocusBracketingBurst() {
        if( MyDebug.LOG )
            Log.d(TAG, "stopFocusBracketingBurst");
        if( burst_type == BurstType.BURSTTYPE_FOCUS ) {
            focus_bracketing_in_progress = false;
        }
        else {
            Log.e(TAG, "stopFocusBracketingBurst burst_type is: " + burst_type);
        }
    }

    @Override
    public void setUseCamera2FakeFlash(boolean use_fake_precapture) {
        if( MyDebug.LOG )
            Log.d(TAG, "setUseCamera2FakeFlash: " + use_fake_precapture);
        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }
        if( this.use_fake_precapture == use_fake_precapture ) {
            return;
        }
        this.use_fake_precapture = use_fake_precapture;
        this.use_fake_precapture_mode = use_fake_precapture;
        // no need to call updateUseFakePrecaptureMode(), as this method should only be called after first creating camera controller
    }
    
    @Override
    public boolean getUseCamera2FakeFlash() {
        return this.use_fake_precapture;
    }

    private void createPictureImageReader() {
        if( MyDebug.LOG )
            Log.d(TAG, "createPictureImageReader");
        if( hasCaptureSession() ) {
            // can only call this when captureSession not created - as the surface of the imageReader we create has to match the surface we pass to the captureSession
            if( MyDebug.LOG )
                Log.e(TAG, "can't create picture image reader when captureSession running!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        closePictureImageReader();
        if( picture_width == 0 || picture_height == 0 ) {
            if( MyDebug.LOG )
                Log.e(TAG, "application needs to call setPictureSize()");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        // maxImages only needs to be 2, as we always read the JPEG data and close the image straight away in the imageReader
        imageReader = ImageReader.newInstance(picture_width, picture_height, Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && want_jpeg_r ? ImageFormat.JPEG_R : ImageFormat.JPEG, 2);
        //imageReader = ImageReader.newInstance(picture_width, picture_height, ImageFormat.YUV_420_888, 2);
        if( MyDebug.LOG ) {
            Log.d(TAG, "created new imageReader: " + imageReader);
            Log.d(TAG, "imageReader surface: " + imageReader.getSurface().toString());
        }
        // It's intentional that we pass a handler on null, so the OnImageAvailableListener runs on the UI thread.
        // If ever we want to change this on future, we should ensure that all image available listeners (JPEG+RAW) are
        // using the same handler/thread.
        imageReader.setOnImageAvailableListener(onImageAvailableListener = new OnImageAvailableListener(), null);
        // Latch for the life of this ImageReader. Never drop an explicit DNG.
        onceSession = onceAdvertised && jpegOnlyStandard && want_raw && raw_size!=null && !previewIsVideoMode
                && "0".equals(cameraIdS) && !zslStandard && !want_jpeg_r
                && sessionType==SessionType.SESSIONTYPE_NORMAL && burst_type==BurstType.BURSTTYPE_NONE
                && !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive
                && !LumiaWindowsArc.hdrSelector() && !LumiaWindowsArc.lowLightFusion()
                && picture_width==4992 && picture_height==3744 && getJpegQuality()==95
                && "flash_off".equals(camera_settings.flash_value) && !camera_settings.has_iso
                && current_zoom_value==zoom_value_1x;
        if (onceSession) Log.i(TAG,"RE16_JPEG_ONCE session=hal");
        if( want_raw && raw_size != null && !previewIsVideoMode && !onceSession ) {
            // unlike the JPEG imageReader, we can't read the data and close the image straight away, so we need to allow a larger
            // value for maxImages
            imageReaderRaw = ImageReader.newInstance(raw_size.getWidth(), raw_size.getHeight(), ImageFormat.RAW_SENSOR, max_raw_images);
            if (zslStandard && max_raw_images >= 2) {
                zslHistory = new ZslHistory<>(max_raw_images);
                zslNext = zslDiscardNs = 0;
                zslLag = -1;
            }
            if( MyDebug.LOG ) {
                Log.d(TAG, "created new imageReaderRaw: " + imageReaderRaw);
                Log.d(TAG, "imageReaderRaw surface: " + imageReaderRaw.getSurface().toString());
            }
            // see note above for imageReader.setOnImageAvailableListener for why we use a null handler
            imageReaderRaw.setOnImageAvailableListener(onRawImageAvailableListener = new OnRawImageAvailableListener(imageReaderRaw), null);
        }
        synchronized (background_camera_lock) {
            isolationJpeg = isolationRaw = null;
            isolationNeedsRefresh = false;
            isolationFresh = isolationFreshReserved = false;
            freshIsolationCapture = null; strictFreshRawOwner = null;
            isolationHeldRaws.clear();
            if ("talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                    && LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_primary_isolate")
                    && LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_primary")
                    && jpegOnlyStandard && !previewIsVideoMode && !zslStandard && !onceSession
                    && sessionType == SessionType.SESSIONTYPE_NORMAL && imageReaderRaw != null
                    && max_raw_images >= 2) {
                isolationJpeg = imageReader;
                isolationRaw = imageReaderRaw;
                isolationFresh = true;
            }
        }
    }
    
    private void clearPending() {
        cancelPrimaryIdentity();
        lumiaNrExposureTrace = null;
        if( MyDebug.LOG )
            Log.d(TAG, "clearPending");
        pending_burst_images.clear();
        pending_burst_images_raw.clear();
        if (onRawImageAvailableListener != null) onRawImageAvailableListener.clearFreshOwned();
        pending_raw_image = null;
        if( onImageAvailableListener != null ) {
            onImageAvailableListener.skip_next_image = false;
        }
        if( onRawImageAvailableListener != null ) {
            onRawImageAvailableListener.clear();
            onRawImageAvailableListener.skip_next_image = false;
        }
        slow_burst_capture_requests = null;
        n_burst = 0;
        n_burst_taken = 0;
        n_burst_total = 0;
        n_burst_raw = 0;
        burst_single_request = false;
        slow_burst_start_ms = 0;
    }
    
    private void takePendingRaw() {
        if( MyDebug.LOG )
            Log.d(TAG, "takePendingRaw");
        // takePendingRaw() always called on UI thread, and pending_raw_image only used on UI thread, so shouldn't need to
        // synchronize for that
        if( pending_raw_image != null ) {
            net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact;
            PictureCallback exactCallback;
            RawImage exactRaw;
            synchronized( background_camera_lock ) {
                raw_todo = false;
                exact = primaryIdentity;
                exactCallback = picture_cb;
                exactRaw = pending_raw_image;
                if (exactRaw == null) return;
                if (exact == null && imageReader == isolationJpeg && imageReaderRaw == isolationRaw)
                    isolationHeldRaws.add(exactRaw);
                if (exact != null) {
                    // Transfer this exact controller lease before any external callback; the session
                    // terminal must never close a wrapper already handed to the app/saver.
                    pending_raw_image = null;
                    exact.deliveredRaw(this, captureSession, imageReader, imageReaderRaw, exactCallback, exactRaw);
                    exactRaw.attachPrimaryLease(exact);
                    if (exact.rawLeaseOutstanding()) {
                        exactRawLeases.add(exact, exactRaw.sourceReader != null ? exactRaw.sourceReader : imageReaderRaw);
                        exact.whenRawClosed(() -> exactRawLeaseClosed(exact));
                    }
                    if (exactRaw.sourceReader != imageReaderRaw) LumiaWindowsArc.cancelExact(exact);
                    else {
                        try {
                            exact.raw(this, captureSession, imageReader, exactRaw.sourceReader, exactCallback,
                                    exactRaw, exactRaw.captureResult, exactRaw.getImage().getTimestamp());
                        } catch (IllegalStateException closed) { LumiaWindowsArc.cancelExact(exact); }
                    }
                    if (exact.cancelled()) LumiaWindowsArc.cancelExact(exact);
                }
            }
            // don't call callback with lock
            if (exact != null) {
                if (exactCallback != null) exactCallback.onRawPictureTaken(exactRaw, exact);
                else exactRaw.close();
            } else picture_cb.onRawPictureTaken(pending_raw_image);
            // pending_raw_image should be closed by the application (we don't do it here, so that applications can keep hold of the data, e.g., in a queue for background processing)
            if (exact != null) {
                synchronized (background_camera_lock) {
                    if (primaryIdentity == exact && onRawImageAvailableListener != null)
                        onRawImageAvailableListener.clear();
                }
            } else {
                pending_raw_image = null;
                if( onRawImageAvailableListener != null ) onRawImageAvailableListener.clear();
            }
        }
    }

    private void checkImagesCompleted() { checkImagesCompleted(null); }

    private void checkImagesCompleted(net.sourceforge.opencamera.LumiaPrimaryArcIdentity expected) {
        if( MyDebug.LOG )
            Log.d(TAG, "checkImagesCompleted");
        boolean completed = false;
        boolean take_pending_raw = false;
        final net.sourceforge.opencamera.LumiaPrimaryArcIdentity completingExact;
        synchronized( background_camera_lock ) {
            if (expected != null && !currentPrimaryOwner(expected)) return;
            completingExact = primaryIdentity;
            if( !done_all_captures  ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "still waiting for captures");
            }
            else if( picture_cb == null ) {
                // just in case?
                if( MyDebug.LOG )
                    Log.d(TAG, "no picture_cb");
            }
            else if( !jpeg_todo && !raw_todo ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "all image callbacks now completed");
                completed = true;
            }
            else if( !jpeg_todo && pending_raw_image != null ) {
                if (completingExact != null && strictFreshRawOwner == completingExact
                        && (onRawImageAvailableListener == null
                            || !onRawImageAvailableListener.usesFreshPair(completingExact)
                            || !onRawImageAvailableListener.isFreshPending(completingExact, pending_raw_image)))
                    return; // no unproved wrapper may escape a fresh primary capture
                if( MyDebug.LOG )
                    Log.d(TAG, "jpeg callback already done, can now call pending raw callback");
                take_pending_raw = true;
                completed = true;
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "need to wait for jpeg and/or raw callback");
            }
        }

        // need to call callbacks without a lock
        if( take_pending_raw ) {
            takePendingRaw();
            if( MyDebug.LOG )
                Log.d(TAG, "all image callbacks now completed");
        }
        if( completed ) {
            final PictureCallback cb;
            final CameraCaptureSession finishedSession;
            if (completingExact != null) {
                synchronized (background_camera_lock) {
                    // Unexpected session terminal may have claimed this still while its RAW callback ran.
                    if (!currentPrimaryOwner(completingExact) || !done_all_captures || jpeg_todo || raw_todo) return;
                    requestIsolationRefresh();
                    clearPrimaryTimeoutWatchdog();
                    freshIsolationCapture = null; strictFreshRawOwner = null;
                    cb = picture_cb;
                    picture_cb = null;
                    resetLumiaBracket();
                    finishedSession = captureSession;
                    cancelPrimaryIdentity();
                    primaryIdentity = null;
                }
            } else {
                // Preserve unmarked completion ordering, including reentrant repeat mode.
                cb = picture_cb;
                picture_cb = null;
                synchronized( background_camera_lock ) { resetLumiaBracket(); requestIsolationRefresh(); }
                finishedSession = captureSession;
                synchronized (background_camera_lock) {
                    cancelPrimaryIdentity();
                    primaryIdentity = null;
                }
            }
            cb.onCompleted();
            if (lumiaSession == LUMIA_SESSION_STILL) {
                new Handler(Looper.getMainLooper()).post(() -> restoreLumiaViewfinder(finishedSession));
            }
            synchronized( background_camera_lock ) {
                if( burst_type == BurstType.BURSTTYPE_FOCUS )
                    focus_bracketing_in_progress = false;
            }
        }
    }

    private void restoreLumiaViewfinder(CameraCaptureSession finishedSession) {
        synchronized (background_camera_lock) {
            if (camera == null || app_is_paused || lumiaViewfinderPaused
                    || lumiaSession != LUMIA_SESSION_STILL || captureSession != finishedSession
                    || picture_cb != null || !lumiaSplitSession())
                return;
        }
        try {
            createCaptureSession(true, null, null, null, false, LUMIA_SESSION_VIEWFINDER, true);
        } catch (CameraControllerException first) {
            lumiaSplitFailed = true;
            Log.w(TAG, "WINMODES_SESSION_FALLBACK preview", first);
            try {
                createCaptureSession(true, null, null, null, false, LUMIA_SESSION_DEFAULT, true);
            } catch (CameraControllerException second) {
                Log.w(TAG, "WINMODES_SESSION_FALLBACK full", second);
                preview_error_cb.onError();
            }
        }
    }

    @Override
    public Size getPreviewSize() {
        return new Size(preview_width, preview_height);
    }

    @Override
    public void setPreviewSize(int width, int height) {
        if( MyDebug.LOG )
            Log.d(TAG, "setPreviewSize: " + width + " , " + height);
        preview_width = width;
        preview_height = height;
        /*if( previewImageReader != null ) {
            previewImageReader.close();
        }
        previewImageReader = ImageReader.newInstance(width, height, ImageFormat.YUV_420_888, 2); 
        */
    }

    @Override
    public void setVideoStabilization(boolean enabled) {
        if( MyDebug.LOG )
            Log.d(TAG, "setVideoStabilization: " + enabled);
        camera_settings.video_stabilization = enabled;
        camera_settings.setStabilization(previewBuilder);
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set video stabilization", e);
        }
    }

    boolean supportsOpticalStabilization() {
        return this.supports_optical_stabilization;
    }

    @Override
    public boolean getOpticalStabilization() {
        Integer ois_mode = previewBuilder.get(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE);
        if( ois_mode == null )
            return false;
        return( ois_mode == CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON );
    }

    @Override
    public boolean getVideoStabilization() {
        return camera_settings.video_stabilization;
    }

    @Override
    public void setTonemapProfile(TonemapProfile tonemap_profile, float log_profile_strength, float gamma) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setTonemapProfile: " + tonemap_profile);
            Log.d(TAG, "log_profile_strength: " + log_profile_strength);
            Log.d(TAG, "gamma: " + gamma);
        }
        if( camera_settings.tonemap_profile == tonemap_profile &&
                camera_settings.log_profile_strength == log_profile_strength &&
                camera_settings.gamma_profile == gamma )
            return; // no change

        camera_settings.tonemap_profile = tonemap_profile;

        if( tonemap_profile == TonemapProfile.TONEMAPPROFILE_LOG )
            camera_settings.log_profile_strength = log_profile_strength;
        else
            camera_settings.log_profile_strength = 0.0f;

        if( tonemap_profile == TonemapProfile.TONEMAPPROFILE_GAMMA )
            camera_settings.gamma_profile = gamma;
        else
            camera_settings.gamma_profile = 0.0f;

        camera_settings.setTonemapProfile(previewBuilder);
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set log profile", e);
        }
    }

    boolean supportsTonemapPresetCurve() {
        return this.supports_tonemap_preset_curve;
    }

    @Override
    public TonemapProfile getTonemapProfile() {
        return camera_settings.tonemap_profile;
    }

    /** For testing.
     */
    public CaptureRequest.Builder testGetPreviewBuilder() {
        return previewBuilder;
    }

    public TonemapCurve testGetTonemapCurve() {
        return previewBuilder.get(CaptureRequest.TONEMAP_CURVE);
    }

    @Override
    public int getJpegQuality() {
        return this.camera_settings.jpeg_quality;
    }

    @Override
    public void setJpegQuality(int quality) {
        if( quality < 0 || quality > 100 ) {
            if( MyDebug.LOG )
                Log.e(TAG, "invalid jpeg quality" + quality);
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        this.camera_settings.jpeg_quality = (byte)quality;
    }

    @Override
    public int getZoom() {
        return this.current_zoom_value;
    }

    @Override
    public void setZoom(int value) {
        setZoom(value, -1.0f);
    }

    @Override
    public void setZoom(int value, float smooth_zoom) {
        if( zoom_ratios == null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "zoom not supported");
            return;
        }
        if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
            if( this.supported_extensions_zoom != null && this.supported_extensions_zoom.contains(camera_extension) ) {
                // fine, camera extension supports zoom
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "zoom not supported for camera extension");
                return;
            }
        }
        if( value < 0 || value > zoom_ratios.size() ) {
            if( MyDebug.LOG )
                Log.e(TAG, "invalid zoom value" + value);
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        if( smooth_zoom > 0.0f ) {
            if( smooth_zoom < zoom_ratios.get(0)/100.0f ) {
                if( MyDebug.LOG )
                    Log.e(TAG, "invalid smooth_zoom: " + smooth_zoom);
                throw new RuntimeException("smooth_zoom too small");
            }
            else if( smooth_zoom > zoom_ratios.get(zoom_ratios.size()-1)/100.0f ) {
                if( MyDebug.LOG )
                    Log.e(TAG, "invalid smooth_zoom: " + smooth_zoom);
                throw new RuntimeException("smooth_zoom too large");
            }
        }
        float zoom = smooth_zoom > 0.0f ? smooth_zoom : zoom_ratios.get(value)/100.0f;
        if( MyDebug.LOG )
            Log.d(TAG, "zoom to: " + zoom);

        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ) {
            camera_settings.has_control_zoom_ratio = true;
            camera_settings.control_zoom_ratio = zoom;
            camera_settings.setControlZoomRatio(previewBuilder);
        }
        else {
            Rect sensor_rect = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
            int left = sensor_rect.width()/2;
            int right = left;
            int top = sensor_rect.height()/2;
            int bottom = top;
            int hwidth = (int)(sensor_rect.width() / (2.0*zoom));
            int hheight = (int)(sensor_rect.height() / (2.0*zoom));
            left -= hwidth;
            right += hwidth;
            top -= hheight;
            bottom += hheight;
            if( MyDebug.LOG ) {
                Log.d(TAG, "zoom: " + zoom);
                Log.d(TAG, "hwidth: " + hwidth);
                Log.d(TAG, "hheight: " + hheight);
                Log.d(TAG, "sensor_rect left: " + sensor_rect.left);
                Log.d(TAG, "sensor_rect top: " + sensor_rect.top);
                Log.d(TAG, "sensor_rect right: " + sensor_rect.right);
                Log.d(TAG, "sensor_rect bottom: " + sensor_rect.bottom);
                Log.d(TAG, "left: " + left);
                Log.d(TAG, "top: " + top);
                Log.d(TAG, "right: " + right);
                Log.d(TAG, "bottom: " + bottom);
            /*Rect current_rect = previewBuilder.get(CaptureRequest.SCALER_CROP_REGION);
            Log.d(TAG, "current_rect left: " + current_rect.left);
            Log.d(TAG, "current_rect top: " + current_rect.top);
            Log.d(TAG, "current_rect right: " + current_rect.right);
            Log.d(TAG, "current_rect bottom: " + current_rect.bottom);*/
            }
            camera_settings.scalar_crop_region = new Rect(left, top, right, bottom);
            camera_settings.setCropRegion(previewBuilder);
        }
        this.current_zoom_value = value;
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set zoom", e);
        }
    }

    @Override
    public void resetZoom() {
        setZoom(zoom_value_1x);
    }

    @Override
    public int getExposureCompensation() {
        if( previewBuilder.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION) == null )
            return 0;
        return previewBuilder.get(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION);
    }

    @Override
    // Returns whether exposure was modified
    public boolean setExposureCompensation(int new_exposure) {
        camera_settings.has_ae_exposure_compensation = true;
        camera_settings.ae_exposure_compensation = new_exposure;
        if( camera_settings.setExposureCompensation(previewBuilder) ) {
            try {
                setRepeatingRequest();
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to set exposure compensation", e);
            }
            return true;
        }
        return false;
    }
    
    @Override
    public void setPreviewFpsRange(int min, int max) {
        if( MyDebug.LOG )
            Log.d(TAG, "setPreviewFpsRange: " + min +"-" + max);
        camera_settings.ae_target_fps_range = new Range<>(min / 1000, max / 1000);
//      Frame duration is in nanoseconds.  Using min to be safe.
        camera_settings.sensor_frame_duration =
                (long)(1.0 / (min / 1000.0) * 1000000000L);

        try {
            if( camera_settings.setAEMode(previewBuilder, false) ) {
                setRepeatingRequest();
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set preview fps range to " + min +"-" + max, e);
        }
    }

    @Override
    public void clearPreviewFpsRange() {
        if( MyDebug.LOG )
            Log.d(TAG, "clearPreviewFpsRange");
        // needed e.g. on Nokia 8 when switching back from slow motion to regular speed, in order to reset to the regular
        // frame rate
        if( camera_settings.ae_target_fps_range != null || camera_settings.sensor_frame_duration != 0 ) {
            // set back to default
            camera_settings.ae_target_fps_range = null;
            camera_settings.sensor_frame_duration = 0;
            createPreviewRequest();
            // createPreviewRequest() needed so that the values in the previewBuilder reset to default values, for
            // CONTROL_AE_TARGET_FPS_RANGE and SENSOR_FRAME_DURATION

            try {
                if( camera_settings.setAEMode(previewBuilder, false) ) {
                    setRepeatingRequest();
                }
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to clear preview fps range", e);
            }
        }
    }

    @Override
    public List<int[]> getSupportedPreviewFpsRange() {
        if( MyDebug.LOG )
            Log.d(TAG, "getSupportedPreviewFpsRange");
        List<int[]> l = new ArrayList<>();

        List<int[]> rr = want_video_high_speed ? hs_fps_ranges : ae_fps_ranges;
        for (int[] r : rr) {
            int[] ir = { r[0] * 1000, r[1] * 1000 };
            if( MyDebug.LOG )
                Log.d(TAG, "    : " + Arrays.toString(ir));
            l.add( ir );
        }
        if( MyDebug.LOG ) {
            Log.d(TAG, "   using " + (want_video_high_speed ? "high speed" : "ae") + " preview fps ranges");
        }

        return l;
    }

    @Override
    public void setFocusValue(String focus_value) {
        if( "focus_mode_manual2".equals(focus_value) && !permitsFocusDistanceRequest() )
            return;
        if( "focus_mode_infinity".equals(focus_value) &&
                !ManualFocusRequestPolicy.offersInfinity(minimum_focus_distance, permitsFocusDistanceRequest()) )
            return;
        if( MyDebug.LOG )
            Log.d(TAG, "setFocusValue: " + focus_value);
        BLOCK_FOR_EXTENSIONS();
        int focus_mode;
        switch(focus_value) {
            case "focus_mode_auto":
            case "focus_mode_locked":
                focus_mode = CaptureRequest.CONTROL_AF_MODE_AUTO;
                break;
            case "focus_mode_infinity":
                focus_mode = CaptureRequest.CONTROL_AF_MODE_OFF;
                camera_settings.focus_distance = 0.0f;
                break;
            case "focus_mode_manual2":
                focus_mode = CaptureRequest.CONTROL_AF_MODE_OFF;
                camera_settings.focus_distance = camera_settings.focus_distance_manual;
                /*if( capture_result_has_focus_distance ) // test
                    camera_settings.focus_distance = capture_result_focus_distance;*/
                break;
            case "focus_mode_macro":
                focus_mode = CaptureRequest.CONTROL_AF_MODE_MACRO;
                break;
            case "focus_mode_edof":
                focus_mode = CaptureRequest.CONTROL_AF_MODE_EDOF;
                break;
            case "focus_mode_continuous_picture":
                focus_mode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
                break;
            case "focus_mode_continuous_video":
                focus_mode = CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO;
                break;
            default:
                if (MyDebug.LOG)
                    Log.d(TAG, "setFocusValue() received unknown focus value " + focus_value);
                return;
        }
        camera_settings.has_af_mode = true;
        camera_settings.af_mode = focus_mode;
        camera_settings.setFocusMode(previewBuilder);
        camera_settings.setFocusDistance(previewBuilder); // also need to set distance, in case changed between infinity, manual or other modes
        //camera_settings.setTonemapProfile(previewBuilder); // testing - if using focus mode to test video profiles, see test_new flag
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set focus mode", e);
        }
    }
    
    private String convertFocusModeToValue(int focus_mode) {
        if( MyDebug.LOG )
            Log.d(TAG, "convertFocusModeToValue: " + focus_mode);
        String focus_value = "";
        switch (focus_mode) {
            case CaptureRequest.CONTROL_AF_MODE_AUTO:
                focus_value = "focus_mode_auto";
                break;
            case CaptureRequest.CONTROL_AF_MODE_MACRO:
                focus_value = "focus_mode_macro";
                break;
            case CaptureRequest.CONTROL_AF_MODE_EDOF:
                focus_value = "focus_mode_edof";
                break;
            case CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE:
                focus_value = "focus_mode_continuous_picture";
                break;
            case CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO:
                focus_value = "focus_mode_continuous_video";
                break;
            case CaptureRequest.CONTROL_AF_MODE_OFF:
                focus_value = "focus_mode_manual2"; // n.b., could be infinity
                break;
        }
        return focus_value;
    }
    
    @Override
    public String getFocusValue() {
        Integer focus_mode = previewBuilder.get(CaptureRequest.CONTROL_AF_MODE);
        if( focus_mode == null )
            focus_mode = CaptureRequest.CONTROL_AF_MODE_AUTO;
        return convertFocusModeToValue(focus_mode);
    }

    @Override
    public float getFocusDistance() {
        return camera_settings.focus_distance;
    }

    @Override
    public boolean setFocusDistance(float focus_distance) {
        if( !permitsFocusDistanceRequest() )
            return false;
        if( MyDebug.LOG )
            Log.d(TAG, "setFocusDistance: " + focus_distance);
        if( camera_settings.focus_distance == focus_distance ) {
            if( MyDebug.LOG )
                Log.d(TAG, "already set");
            return false;
        }
        camera_settings.focus_distance = focus_distance;
        camera_settings.focus_distance_manual = focus_distance;
        camera_settings.setFocusDistance(previewBuilder);
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set focus distance", e);
        }
        return true;
    }

    @Override
    public void setFocusBracketingNImages(int n_images) {
        if( MyDebug.LOG )
            Log.d(TAG, "setFocusBracketingNImages: " + n_images);
        this.focus_bracketing_n_images = n_images;
    }

    @Override
    public void setFocusBracketingAddInfinity(boolean focus_bracketing_add_infinity) {
        if( MyDebug.LOG )
            Log.d(TAG, "setFocusBracketingAddInfinity: " + focus_bracketing_add_infinity);
        this.focus_bracketing_add_infinity = focus_bracketing_add_infinity;
    }

    @Override
    public void setFocusBracketingSourceDistance(float focus_bracketing_source_distance) {
        if( MyDebug.LOG )
            Log.d(TAG, "setFocusBracketingSourceDistance: " + focus_bracketing_source_distance);
        this.focus_bracketing_source_distance = focus_bracketing_source_distance;
    }

    @Override
    public float getFocusBracketingSourceDistance() {
        return this.focus_bracketing_source_distance;
    }

    @Override
    public void setFocusBracketingSourceDistanceFromCurrent() {
        if( capture_result_has_focus_distance ) {
            this.focus_bracketing_source_distance = capture_result_focus_distance;
        }
    }

    @Override
    public void setFocusBracketingTargetDistance(float focus_bracketing_target_distance) {
        if( MyDebug.LOG )
            Log.d(TAG, "setFocusBracketingTargetDistance: " + focus_bracketing_target_distance);
        this.focus_bracketing_target_distance = focus_bracketing_target_distance;
    }

    @Override
    public float getFocusBracketingTargetDistance() {
        return this.focus_bracketing_target_distance;
    }

    /** Decides whether we should be using fake precapture mode.
     */
    private void updateUseFakePrecaptureMode(String flash_value) {
        if( MyDebug.LOG )
            Log.d(TAG, "useFakePrecaptureMode: " + flash_value);
        boolean frontscreen_flash = flash_value.equals("flash_frontscreen_auto") || flash_value.equals("flash_frontscreen_on");
        if( frontscreen_flash ) {
            use_fake_precapture_mode = true;
        }
        else if( burst_type != BurstType.BURSTTYPE_NONE )
            use_fake_precapture_mode = true;
        else if( camera_settings.has_iso )
            use_fake_precapture_mode = true;
        else {
            use_fake_precapture_mode = use_fake_precapture;
        }
        if( MyDebug.LOG )
            Log.d(TAG, "use_fake_precapture_mode set to: " + use_fake_precapture_mode);
    }

    @Override
    public void setFlashValue(String flash_value) {
        if( MyDebug.LOG )
            Log.d(TAG, "setFlashValue: " + flash_value);
        if( camera_settings.flash_value.equals(flash_value) ) {
            if( MyDebug.LOG )
                Log.d(TAG, "flash value already set");
            return;
        }

        try {
            updateUseFakePrecaptureMode(flash_value);
            
            if( camera_settings.flash_value.equals("flash_torch") && !flash_value.equals("flash_off") ) {
                // hack - if switching to something other than flash_off, we first need to turn torch off, otherwise torch remains on (at least on Nexus 6 and Nokia 8)
                camera_settings.flash_value = "flash_off";
                camera_settings.setAEMode(previewBuilder, false);
                CaptureRequest request = previewBuilder.build();
    
                // need to wait until torch actually turned off
                camera_settings.flash_value = flash_value;
                camera_settings.setAEMode(previewBuilder, false);
                push_repeating_request_when_torch_off = true;
                push_repeating_request_when_torch_off_id = request;
    
                setRepeatingRequest(request);
            }
            else {
                camera_settings.flash_value = flash_value;
                if( camera_settings.setAEMode(previewBuilder, false) ) {
                    setRepeatingRequest();
                }
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set flash mode", e);
        }
    }

    @Override
    public String getFlashValue() {
        // returns "" if flash isn't supported
        if( !characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) ) {
            return "";
        }
        return camera_settings.flash_value;
    }

    @Override
    public void setRecordingHint(boolean hint) {
        // not relevant for CameraController2
    }

    /* Lumia: a stored lock must not freeze the first, unexposed frames. */
    private static final int lumia_lock_settle_frames_c = 60;
    private volatile boolean lumia_pending_ae_lock, lumia_pending_awb_lock;
    private int lumia_pending_lock_frames;

    public void lumiaSetExposureLockWhenSettled(boolean locked) {
        if( !locked ) {
            setAutoExposureLock(false);
            return;
        }
        lumia_pending_lock_frames = 0;
        lumia_pending_ae_lock = true;
    }

    public void lumiaSetWhiteBalanceLockWhenSettled(boolean locked) {
        if( !locked ) {
            setAutoWhiteBalanceLock(false);
            return;
        }
        lumia_pending_lock_frames = 0;
        lumia_pending_awb_lock = true;
    }

    private void lumiaApplyPendingLocks(CaptureResult result) {
        if( !lumia_pending_ae_lock && !lumia_pending_awb_lock )
            return;
        boolean late = ++lumia_pending_lock_frames >= lumia_lock_settle_frames_c;
        Integer ae = result.get(CaptureResult.CONTROL_AE_STATE);
        Integer awb = result.get(CaptureResult.CONTROL_AWB_STATE);
        if( lumia_pending_ae_lock && (late || (ae != null && (ae == CaptureResult.CONTROL_AE_STATE_CONVERGED
                || ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED))) ) {
            setAutoExposureLock(true);
        }
        if( lumia_pending_awb_lock && (late || (awb != null && awb == CaptureResult.CONTROL_AWB_STATE_CONVERGED)) ) {
            setAutoWhiteBalanceLock(true);
        }
    }

    /** Lumia "rgb-unity": manual white balance with unit R/G/B gains, as the native path's
     *  manual-wb-type 1 "1,1,1". The next setWhiteBalance() ends it. */
    public void lumiaSetUnityWhiteBalance() {
        camera_settings.lumia_unity_gains = true;
        camera_settings.white_balance = CameraMetadata.CONTROL_AWB_MODE_OFF;
        if( camera_settings.setWhiteBalance(previewBuilder) ) {
            try {
                setRepeatingRequest();
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to set unity white balance", e);
            }
        }
    }

    @Override
    public void setAutoExposureLock(boolean enabled) {
        if( enabled ) {
            BLOCK_FOR_EXTENSIONS();
        }
        lumia_pending_ae_lock = false;
        camera_settings.ae_lock = enabled;
        camera_settings.setAutoExposureLock(previewBuilder);
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set auto exposure lock", e);
        }
    }
    
    @Override
    public boolean getAutoExposureLock() {
        if( previewBuilder.get(CaptureRequest.CONTROL_AE_LOCK) == null )
            return false;
        return previewBuilder.get(CaptureRequest.CONTROL_AE_LOCK);
    }

    @Override
    public void setAutoWhiteBalanceLock(boolean enabled) {
        if( enabled ) {
            BLOCK_FOR_EXTENSIONS();
        }
        lumia_pending_awb_lock = false;
        camera_settings.wb_lock = enabled;
        camera_settings.setAutoWhiteBalanceLock(previewBuilder);
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to set auto white balance lock", e);
        }
    }

    @Override
    public boolean getAutoWhiteBalanceLock() {
        if( previewBuilder.get(CaptureRequest.CONTROL_AWB_LOCK) == null )
            return false;
        return previewBuilder.get(CaptureRequest.CONTROL_AWB_LOCK);
    }

    @Override
    public void setRotation(int rotation) {
        this.camera_settings.rotation = rotation;
    }

    @Override
    public void setLocationInfo(Location location) {
        // don't log location, in case of privacy!
        if( MyDebug.LOG )
            Log.d(TAG, "setLocationInfo");
        this.camera_settings.location = location;
    }

    @Override
    public void removeLocationInfo() {
        this.camera_settings.location = null;
    }

    @Override
    public void enableShutterSound(boolean enabled) {
        this.sounds_enabled = enabled;
    }

    private void playSound(int soundName) {
        if( sounds_enabled ) {
            // on some devices (e.g., Samsung Galaxy S10e), need to check whether phone on silent!
            AudioManager audioManager = (AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
            if( audioManager.getRingerMode() == AudioManager.RINGER_MODE_NORMAL ) {
                media_action_sound.play(soundName);
            }
        }
    }

    /** Returns the viewable rect - this is crop region if available.
     *  We need this as callers will pass in (or expect returned) CameraController.Area values that
     *  are relative to the current view (i.e., taking zoom into account) (the old Camera API in
     *  CameraController1 always works in terms of the current view, whilst Camera2 works in terms
     *  of the full view always). Similarly for the rect field in CameraController.Face.
     */
    private Rect getViewableRect() {
        if( previewBuilder != null ) {
            Rect crop_rect = previewBuilder.get(CaptureRequest.SCALER_CROP_REGION);
            if( crop_rect != null ) {
                return crop_rect;
            }
        }
        Rect sensor_rect = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
        sensor_rect.right -= sensor_rect.left;
        sensor_rect.left = 0;
        sensor_rect.bottom -= sensor_rect.top;
        sensor_rect.top = 0;
        return sensor_rect;
    }
    
    private Rect convertRectToCamera2(Rect crop_rect, Rect rect) {
        // CameraController.Area is always [-1000, -1000] to [1000, 1000] for the viewable region
        // but for CameraController2, we must convert to be relative to the crop region
        double left_f = (rect.left+1000)/2000.0;
        double top_f = (rect.top+1000)/2000.0;
        double right_f = (rect.right+1000)/2000.0;
        double bottom_f = (rect.bottom+1000)/2000.0;
        int left = (int)(crop_rect.left + left_f * (crop_rect.width()-1));
        int right = (int)(crop_rect.left + right_f * (crop_rect.width()-1));
        int top = (int)(crop_rect.top + top_f * (crop_rect.height()-1));
        int bottom = (int)(crop_rect.top + bottom_f * (crop_rect.height()-1));
        left = Math.max(left, crop_rect.left);
        right = Math.max(right, crop_rect.left);
        top = Math.max(top, crop_rect.top);
        bottom = Math.max(bottom, crop_rect.top);
        left = Math.min(left, crop_rect.right);
        right = Math.min(right, crop_rect.right);
        top = Math.min(top, crop_rect.bottom);
        bottom = Math.min(bottom, crop_rect.bottom);

        return new Rect(left, top, right, bottom);
    }

    private MeteringRectangle convertAreaToMeteringRectangle(Rect sensor_rect, Area area) {
        Rect camera2_rect = convertRectToCamera2(sensor_rect, area.rect);
        return new MeteringRectangle(camera2_rect, area.weight);
    }

    private Rect convertRectFromCamera2(Rect crop_rect, Rect camera2_rect) {
        // inverse of convertRectToCamera2()
        double left_f = (camera2_rect.left-crop_rect.left)/(double)(crop_rect.width()-1);
        double top_f = (camera2_rect.top-crop_rect.top)/(double)(crop_rect.height()-1);
        double right_f = (camera2_rect.right-crop_rect.left)/(double)(crop_rect.width()-1);
        double bottom_f = (camera2_rect.bottom-crop_rect.top)/(double)(crop_rect.height()-1);
        int left = (int)(left_f * 2000) - 1000;
        int right = (int)(right_f * 2000) - 1000;
        int top = (int)(top_f * 2000) - 1000;
        int bottom = (int)(bottom_f * 2000) - 1000;

        left = Math.max(left, -1000);
        right = Math.max(right, -1000);
        top = Math.max(top, -1000);
        bottom = Math.max(bottom, -1000);
        left = Math.min(left, 1000);
        right = Math.min(right, 1000);
        top = Math.min(top, 1000);
        bottom = Math.min(bottom, 1000);

        return new Rect(left, top, right, bottom);
    }

    private Area convertMeteringRectangleToArea(Rect sensor_rect, MeteringRectangle metering_rectangle) {
        Rect area_rect = convertRectFromCamera2(sensor_rect, metering_rectangle.getRect());
        return new Area(area_rect, metering_rectangle.getMeteringWeight());
    }
    
    private CameraController.Face convertFromCameraFace(Rect sensor_rect, android.hardware.camera2.params.Face camera2_face) {
        Rect area_rect = convertRectFromCamera2(sensor_rect, camera2_face.getBounds());
        return new CameraController.Face(camera2_face.getScore(), area_rect);
    }

    @Override
    public boolean setFocusAndMeteringArea(List<Area> areas) {
        if( MyDebug.LOG )
            Log.d(TAG, "setFocusAndMeteringArea");
        BLOCK_FOR_EXTENSIONS();
        Rect sensor_rect = getViewableRect();
        if( MyDebug.LOG )
            Log.d(TAG, "sensor_rect: " + sensor_rect.left + " , " + sensor_rect.top + " x " + sensor_rect.right + " , " + sensor_rect.bottom);
        boolean has_focus = false;
        boolean has_metering = false;
        if( characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) > 0 ) {
            has_focus = true;
            camera_settings.af_regions = new MeteringRectangle[areas.size()];
            int i = 0;
            for(CameraController.Area area : areas) {
                camera_settings.af_regions[i++] = convertAreaToMeteringRectangle(sensor_rect, area);
            }
            camera_settings.setAFRegions(previewBuilder);
        }
        else
            camera_settings.af_regions = null;
        if( characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) > 0 ) {
            has_metering = true;
            camera_settings.ae_regions = new MeteringRectangle[areas.size()];
            int i = 0;
            for(CameraController.Area area : areas) {
                camera_settings.ae_regions[i++] = convertAreaToMeteringRectangle(sensor_rect, area);
            }
            camera_settings.setAERegions(previewBuilder);
        }
        else
            camera_settings.ae_regions = null;
        if( has_focus || has_metering ) {
            try {
                setRepeatingRequest();
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to set focus and/or metering regions", e);
            }
        }
        return has_focus;
    }
    
    @Override
    public void clearFocusAndMetering() {
        if( MyDebug.LOG )
            Log.d(TAG, "clearFocusAndMetering");
        BLOCK_FOR_EXTENSIONS();
        Rect sensor_rect = getViewableRect();
        boolean has_focus = false;
        boolean has_metering = false;
        if( sensor_rect.width() <= 0 || sensor_rect.height() <= 0 ) {
            // had a crash on Google Play due to creating a MeteringRectangle with -ve width/height ?!
            camera_settings.af_regions = null;
            camera_settings.ae_regions = null;
        }
        else {
            if( characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) > 0 ) {
                has_focus = true;
                camera_settings.af_regions = new MeteringRectangle[1];
                camera_settings.af_regions[0] = new MeteringRectangle(0, 0, sensor_rect.width()-1, sensor_rect.height()-1, 0);
                camera_settings.setAFRegions(previewBuilder);
            }
            else
                camera_settings.af_regions = null;
            if( characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) > 0 ) {
                has_metering = true;
                camera_settings.ae_regions = new MeteringRectangle[1];
                camera_settings.ae_regions[0] = new MeteringRectangle(0, 0, sensor_rect.width()-1, sensor_rect.height()-1, 0);
                camera_settings.setAERegions(previewBuilder);
            }
            else
                camera_settings.ae_regions = null;
        }
        if( has_focus || has_metering ) {
            try {
                setRepeatingRequest();
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to clear focus and metering regions", e);
            }
        }
        if( MyDebug.LOG ) {
            Log.d(TAG, "af_regions: " + Arrays.toString(camera_settings.af_regions));
            Log.d(TAG, "ae_regions: " + Arrays.toString(camera_settings.ae_regions));
        }
    }

    @Override
    public List<Area> getFocusAreas() {
        if( characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) == 0 )
            return null;
        if( camera_settings.af_regions == null ) {
            // needed to fix failure on Android emulator in testTakePhotoContinuousNoTouch - can happen when CONTROL_MAX_REGIONS_AF > 0, but Camera only has 1 focus mode so Preview doesn't set focus areas
            return null;
        }
        MeteringRectangle [] metering_rectangles = previewBuilder.get(CaptureRequest.CONTROL_AF_REGIONS);
        if( metering_rectangles == null )
            return null;
        Rect sensor_rect = getViewableRect();
        if( metering_rectangles.length == 1 && metering_rectangles[0].getRect().left == 0 && metering_rectangles[0].getRect().top == 0 && metering_rectangles[0].getRect().right == sensor_rect.width()-1 && metering_rectangles[0].getRect().bottom == sensor_rect.height()-1 ) {
            // for compatibility with CameraController1
            return null;
        }
        List<Area> areas = new ArrayList<>();
        for(MeteringRectangle metering_rectangle : metering_rectangles) {
            areas.add(convertMeteringRectangleToArea(sensor_rect, metering_rectangle));
        }
        return areas;
    }

    @Override
    public List<Area> getMeteringAreas() {
        if( characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) == 0 )
            return null;
        if( camera_settings.ae_regions == null ) {
            // needed to fix failure on Android emulator in testTakePhotoContinuousNoTouch - can happen when CONTROL_MAX_REGIONS_AF > 0, but Camera only has 1 focus mode so Preview doesn't set focus areas
            return null;
        }
        MeteringRectangle [] metering_rectangles = previewBuilder.get(CaptureRequest.CONTROL_AE_REGIONS);
        if( metering_rectangles == null )
            return null;
        Rect sensor_rect = getViewableRect();
        if( metering_rectangles.length == 1 && metering_rectangles[0].getRect().left == 0 && metering_rectangles[0].getRect().top == 0 && metering_rectangles[0].getRect().right == sensor_rect.width()-1 && metering_rectangles[0].getRect().bottom == sensor_rect.height()-1 ) {
            // for compatibility with CameraController1
            return null;
        }
        List<Area> areas = new ArrayList<>();
        for(MeteringRectangle metering_rectangle : metering_rectangles) {
            areas.add(convertMeteringRectangleToArea(sensor_rect, metering_rectangle));
        }
        return areas;
    }

    @Override
    public boolean supportsAutoFocus() {
        if( previewBuilder == null )
            return false;
        if( sessionType == SessionType.SESSIONTYPE_EXTENSION )
            return false;
        Integer focus_mode = previewBuilder.get(CaptureRequest.CONTROL_AF_MODE);
        if( focus_mode == null )
            return false;
        if( focus_mode == CaptureRequest.CONTROL_AF_MODE_AUTO || focus_mode == CaptureRequest.CONTROL_AF_MODE_MACRO )
            return true;
        return false;
    }

    boolean supportsFocusRegions() {
        return characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) > 0;
    }

    @Override
    public boolean supportsMetering() {
        return characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) > 0;
    }

    @Override
    public boolean focusIsContinuous() {
        if( previewBuilder == null )
            return false;
        if( sessionType == SessionType.SESSIONTYPE_EXTENSION )
            return false;
        Integer focus_mode = previewBuilder.get(CaptureRequest.CONTROL_AF_MODE);
        if( focus_mode == null )
            return false;
        if( focus_mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE || focus_mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO )
            return true;
        return false;
    }

    @Override
    public boolean focusIsVideo() {
        if( previewBuilder == null )
            return false;
        if( sessionType == SessionType.SESSIONTYPE_EXTENSION )
            return false;
        Integer focus_mode = previewBuilder.get(CaptureRequest.CONTROL_AF_MODE);
        if( focus_mode == null )
            return false;
        if( focus_mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO ) {
            return true;
        }
        return false;
    }

    @Override
    public void setPreviewDisplay(SurfaceHolder holder) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setPreviewDisplay");
            Log.e(TAG, "SurfaceHolder not supported for CameraController2!");
            Log.e(TAG, "Should use setPreviewTexture() instead");
        }
        throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
    }

    @Override
    public void setPreviewTexture(TextureView texture) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setPreviewTexture: " + texture);
            Log.d(TAG, "surface: " + texture.getSurfaceTexture());
        }
        if( this.texture != null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "preview texture already set");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        this.texture = texture.getSurfaceTexture();
    }

    private void setRepeatingRequest() throws CameraAccessException {
        setRepeatingRequest(previewBuilder.build());
    }

    private void setRepeatingRequest(CaptureRequest request) throws CameraAccessException {
        if( MyDebug.LOG )
            Log.d(TAG, "setRepeatingRequest");
        synchronized( background_camera_lock ) {
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                return;
            }
            try {
                if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
                    if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
                        extensionSession.setRepeatingRequest(request, executor, previewExtensionCaptureCallback);
                    }
                }
                else if( is_video_high_speed /*&& Build.VERSION.SDK_INT >= Build.VERSION_CODES.M*/ ) {
                    CameraConstrainedHighSpeedCaptureSession captureSessionHighSpeed = (CameraConstrainedHighSpeedCaptureSession) captureSession;
                    List<CaptureRequest> mPreviewBuilderBurst = captureSessionHighSpeed.createHighSpeedRequestList(request);
                    captureSessionHighSpeed.setRepeatingBurst(mPreviewBuilderBurst, previewCaptureCallback, handler);
                }
                else {
                    captureSession.setRepeatingRequest(request, previewCaptureCallback, handler);
                }
                if( MyDebug.LOG )
                    Log.d(TAG, "setRepeatingRequest done");
            }
            catch(IllegalStateException e) {
                MyDebug.logStackTrace(TAG, "captureSession already closed!", e);
                // got this as a Google Play exception (from onCaptureCompleted->processCompleted) - this means the capture session is already closed
            }
            catch(IllegalArgumentException e) {
                MyDebug.logStackTrace(TAG, "failed to set repeating request!", e);
                // got this as a Google Play exception due to "Each request must have at least one Surface target"
                // possibly related to starting preview on background thread (due to it only occurring on Android 14+)
                // in theory this should already be caught by the check for !hasCaptureSession(), but apparently not...
            }
        }
    }

    private void capture() throws CameraAccessException {
        capture(previewBuilder.build());
    }

    /** Performs a "capture" - note that in practice this isn't used for taking photos, but for
     *  one-off captures for the preview stream (e.g., to trigger focus).
     */
    private void capture(CaptureRequest request) throws CameraAccessException {
        if( MyDebug.LOG )
            Log.d(TAG, "capture: " + request);
        synchronized( background_camera_lock ) {
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                return;
            }
            BLOCK_FOR_EXTENSIONS(); // not yet supported for extension sessions
            captureSession.capture(request, previewCaptureCallback, handler);
        }
    }

    private void createPreviewRequest() {
        if( MyDebug.LOG )
            Log.d(TAG, "createPreviewRequest");
        if( camera == null  ) {
            if( MyDebug.LOG )
                Log.d(TAG, "camera not available!");
            return;
        }
        if( MyDebug.LOG )
            Log.d(TAG, "camera: " + camera);
        try {
            previewBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            previewBuilder.set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_PREVIEW);
            previewIsVideoMode = false;
            camera_settings.setupBuilder(previewBuilder, false);
            if( MyDebug.LOG )
                Log.d(TAG, "successfully created preview request");
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to create capture request", e);
        }
    }

    // should synchronize calls to this method using background_camera_lock
    private Surface getPreviewSurface() {
        return surface_texture;
    }

    @Override
    public void updatePreviewTexture() {
        if( MyDebug.LOG )
            Log.d(TAG, "updatePreviewTexture");
        if( texture != null ) {
            if( preview_width == 0 || preview_height == 0 ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "preview size not yet set");
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "preview size: " + preview_width + " x " + preview_height);
                this.test_texture_view_buffer_w = preview_width;
                this.test_texture_view_buffer_h = preview_height;
                texture.setDefaultBufferSize(preview_width, preview_height);
            }
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.P)
    private List<OutputConfiguration> createOutputConfigurationList(List<Surface> surfaces, Surface preview_surface) {
        List<OutputConfiguration> outputs = new ArrayList<>();
        for(Surface surface : surfaces) {
            OutputConfiguration config = new OutputConfiguration(surface);
            if( cameraIdSPhysical != null ) {
                config.setPhysicalCameraId(cameraIdSPhysical);
            }
            // On Galaxy S24+ at least, we seem to get Ultra HDR photos even without setting DynamicRangeProfiles.HLG10
            // furthermore, calling setDynamicRangeProfile with HLG10 gives photos with much lower saturation, so have
            // disabled this
            /*if( want_jpeg_r && surface == preview_surface && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ) {
                config.setDynamicRangeProfile(DynamicRangeProfiles.HLG10);
            }*/
            outputs.add(config);
        }
        return outputs;
    }

    private abstract static class CreateCaptureSessionFunction {
        public abstract void call() throws CameraAccessException;
    }

    /** Function to support calling a function either on background thread or not depending on wait_until_started.
     */
    private void launchCameraSession(boolean wait_until_started, CreateCaptureSessionFunction function, Runnable on_failed) throws CameraAccessException {
        if( wait_until_started ) {
            if( test_force_slow_preview_start ) {
                try {
                    Thread.sleep(test_force_slow_preview_start_ms); // test slow to start preview
                }
                catch(InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }
            function.call();
        }
        else {
            handler.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        if( test_force_slow_preview_start ) {
                            try {
                                Thread.sleep(test_force_slow_preview_start_ms); // test slow to start preview
                            }
                            catch(InterruptedException e) {
                                throw new RuntimeException(e);
                            }
                        }
                        function.call();
                    }
                    catch(CameraAccessException | NullPointerException | IllegalArgumentException | UnsupportedOperationException e) {
                        // see notes below in createCaptureSession() for why we also catch NullPointerException, IllegalArgumentException, UnsupportedOperationException
                        // need to catch separately when wait_until_started==false due to this running on a background thread
                        MyDebug.logStackTrace(TAG, "exception create extension session on background thread", e);
                        //myStateCallback.onConfigureFailed();
                        if( on_failed != null ) {
                            // if waiting, failure will be indicated via CameraControllerException thrown from this method
                            final Activity activity = (Activity)context;
                            activity.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "call on_failed as preview failed to start");
                                    on_failed.run();
                                }
                            });
                        }
                    }
                }
            });
        }
    }

    private void createCaptureSession(boolean wait_until_started, Runnable runnable, Runnable on_failed, final MediaRecorder video_recorder, boolean want_photo_video_recording) throws CameraControllerException {
        int target = video_recorder == null && lumiaSplitSession() ?
                LUMIA_SESSION_VIEWFINDER : LUMIA_SESSION_DEFAULT;
        createCaptureSession(wait_until_started, runnable, on_failed, video_recorder,
                want_photo_video_recording, target, false);
    }

    private void createCaptureSession(boolean wait_until_started, Runnable runnable,
                                      Runnable on_failed, MediaRecorder video_recorder,
                                      boolean want_photo_video_recording, int target,
                                      boolean reuseOutputs) throws CameraControllerException {
        createCaptureSession(wait_until_started, runnable, on_failed, video_recorder,
                want_photo_video_recording, target, reuseOutputs, null);
    }

    private void createCaptureSession(boolean wait_until_started, Runnable runnable,
                                      Runnable on_failed, MediaRecorder video_recorder,
                                      boolean want_photo_video_recording, int target,
                                      boolean reuseOutputs, PrimaryRefresh refresh) throws CameraControllerException {
        if( MyDebug.LOG )
            Log.d(TAG, "create capture session");
        
        if( previewBuilder == null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "previewBuilder not present!");
            throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
        }
        if( camera == null ) {
            if( MyDebug.LOG )
                Log.e(TAG, "no camera");
            return;
        }

        final Object creatingEpoch = closeCaptureSession(refresh);
        if (creatingEpoch == null) return;
        final boolean fencePrimarySetup = !wait_until_started && video_recorder == null
                && target == LUMIA_SESSION_DEFAULT && !reuseOutputs
                && (refresh != null || ("talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                && LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_primary_isolate")
                && LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_primary")
                && LumiaWindowsArc.enabled(context) && jpegOnlyStandard && !previewIsVideoMode
                && sessionType == SessionType.SESSIONTYPE_NORMAL && !zslStandard
                && burst_type == BurstType.BURSTTYPE_NONE && !LumiaWindowsArc.richCaptureActive
                && !LumiaWindowsArc.fnfActive && !net.sourceforge.opencamera.LumiaLivingImage.wanted
                && !camera_settings.has_iso && "flash_off".equals(camera_settings.flash_value)));

        if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
            // check parameters are compatible with extension sessions
            // we check here rather than when setting those parameters, to avoid problems with
            // ordering (e.g., the caller sets those parameters, and then switches to an
            // extension session)
            if( want_video_high_speed ) {
                throw new RuntimeException("want_video_high_speed not supported for extension session");
            }
            else if( burst_type != BurstType.BURSTTYPE_NONE ) {
                throw new RuntimeException("burst_type not supported for extension session");
            }
            else if( want_jpeg_r ) {
                throw new RuntimeException("want_jpeg_r not supported for extension session");
            }
            else if( want_raw ) {
                throw new RuntimeException("want_raw not supported for extension session");
            }
            else if( camera_settings.has_iso ) {
                throw new RuntimeException("has_iso not supported for extension session");
            }
            else if( camera_settings.ae_target_fps_range != null ) {
                throw new RuntimeException("ae_target_fps_range not supported for extension session");
            }
            else if( camera_settings.sensor_frame_duration > 0 ) {
                throw new RuntimeException("sensor_frame_duration not supported for extension session");
            }
            else if( camera_settings.ae_lock ) {
                throw new RuntimeException("ae_lock not supported for extension session");
            }
            else if( camera_settings.wb_lock ) {
                throw new RuntimeException("wb_lock not supported for extension session");
            }
            else if( camera_settings.has_face_detect_mode ) {
                throw new RuntimeException("has_face_detect_mode not supported for extension session");
            }
            else if( face_detection_listener != null ) {
                throw new RuntimeException("face_detection_listener not supported for extension session");
            }
        }

        try {
            if (reuseOutputs) {
                // Both sessions reuse their Surface and readers. A saved DNG may
                // still own an Image from the RAW reader when the still ends.
            } else if( video_recorder != null ) {
                if( supports_photo_video_recording && !want_video_high_speed && want_photo_video_recording ) {
                    createPictureImageReader();
                }
                else {
                    closePictureImageReader();
                }
            }
            else {
                // in some cases need to recreate picture imageReader and the texture default buffer size (e.g., see test testTakePhotoPreviewPaused())
                createPictureImageReader();
            }
            if( !reuseOutputs && texture != null ) {
                // need to set the texture size
                if( MyDebug.LOG )
                    Log.d(TAG, "set size of preview texture: " + preview_width + " x " + preview_height);
                if( preview_width == 0 || preview_height == 0 ) {
                    if( MyDebug.LOG )
                        Log.e(TAG, "application needs to call setPreviewSize()");
                    throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
                }
                updatePreviewTexture();
                // also need to create a new surface for the texture, in case the size has changed - but make sure we remove the old one first!
                synchronized( background_camera_lock ) {
                    if( surface_texture != null ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "remove old target: " + surface_texture);
                        previewBuilder.removeTarget(surface_texture);
                    }
                    // Lumia Living Images: photo sessions draw the viewfinder through a GL relay that
                    // also feeds the encoder; the camera stream itself stays a plain preview stream
                    Surface lumia_relay = video_recorder == null && sessionType == SessionType.SESSIONTYPE_NORMAL ?
                            net.sourceforge.opencamera.LumiaLivingImage.start(texture, preview_width, preview_height) : null;
                    if( lumia_relay == null )
                        net.sourceforge.opencamera.LumiaLivingImage.stop();
                    this.surface_texture = lumia_relay != null ? lumia_relay : new Surface(texture);
                    if( MyDebug.LOG )
                        Log.d(TAG, "created new target: " + surface_texture);
                }
            }
            if( video_recorder != null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "creating capture session for video recording");
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "picture size: " + imageReader.getWidth() + " x " + imageReader.getHeight());
            }
            /*if( MyDebug.LOG )
            Log.d(TAG, "preview size: " + previewImageReader.getWidth() + " x " + previewImageReader.getHeight());*/
            if( MyDebug.LOG )
                Log.d(TAG, "set preview size: " + this.preview_width + " x " + this.preview_height);

            synchronized( background_camera_lock ) {
                if( video_recorder != null )
                    video_recorder_surface = video_recorder.getSurface();
                else
                    video_recorder_surface = null;
                if( MyDebug.LOG )
                    Log.d(TAG, "video_recorder_surface: " + video_recorder_surface);
            }

            class MyStateCallback extends CameraCaptureSession.StateCallback {
                private boolean callback_done; // must synchronize on background_camera_lock
                private boolean setupDelivered; // selected async success delivered to its UI owner
                private net.sourceforge.opencamera.LumiaSessionSetupOwner primarySetup; // exact surfaces, assigned once before launch

                // Caller holds background_camera_lock.
                private boolean ownsSetup() {
                    return primarySetup != null && primarySetup.matches(primarySetupEpoch, camera,
                            previewBuilder, surface_texture, imageReader, imageReaderRaw);
                }

                private boolean ownsAttempt() {
                    return (refresh == null || pendingPrimaryRefresh == refresh) && ownsSetup();
                }

                private void onFailure() {
                    if( on_failed != null && !wait_until_started ) {
                        // if waiting, failure will be indicated on main thread below via CameraControllerException
                        final Activity activity = (Activity)context;
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (fencePrimarySetup) synchronized (background_camera_lock) {
                                    if (!ownsAttempt() || app_is_paused) return;
                                }
                                if( MyDebug.LOG )
                                    Log.d(TAG, "call on_failed as preview failed to start");
                                on_failed.run();
                            }
                        });
                    }
                }

                void onConfigured(@NonNull CameraCaptureSession session, @NonNull CameraExtensionSession eSession) {
                    boolean success = false; // whether we successfully started the preview
                    /*try {
                        Thread.sleep(6000); // test slow to start preview
                        //Thread.sleep(25000); // test slow to start preview
                    }
                    catch(InterruptedException e) {
                        throw new RuntimeException(e);
                    }*/
                    synchronized( background_camera_lock ) {
                        if (fencePrimarySetup && (!ownsAttempt() || app_is_paused)) {
                            if (session != null) session.close();
                            callback_done = true;
                            background_camera_lock.notifyAll();
                            return;
                        }
                        if( camera == null ) {
                            if( MyDebug.LOG ) {
                                Log.d(TAG, "camera is closed");
                            }
                            callback_done = true;
                            background_camera_lock.notifyAll();
                            // don't call onFailure() - if camera has closed in the meantime, no need to report to user (e.g. this might be going to Settings
                            // whilst preview was starting)
                            return;
                        }
                        else if( app_is_paused ) {
                            if( MyDebug.LOG )
                                Log.d(TAG, "app is pausing");
                            callback_done = true;
                            background_camera_lock.notifyAll();
                            // don't call onFailure() - if app is pausing, no need to report to user
                            return;
                        }

                        if( MyDebug.LOG ) {
                            Log.d(TAG, "camera: " + camera);
                            Log.d(TAG, "previewBuilder: " + previewBuilder);
                        }
                        clearCoherentPreviewExposure();
                        captureSession = session;
                        extensionSession = eSession;
                        lumiaSession = target;
                        fastAutoConvergedMs = -1;
                        lumiaViewfinderPaused = false;
                        if (target != LUMIA_SESSION_DEFAULT)
                            Log.i(TAG, "WINMODES_SESSION role="
                                    + (target == LUMIA_SESSION_VIEWFINDER ? "preview" : "still")
                                    + " raw=" + (target == LUMIA_SESSION_STILL && imageReaderRaw != null));
                        previewBuilder.addTarget(surface_texture);
                        if( video_recorder != null ) {
                            if( MyDebug.LOG ) {
                                Log.d(TAG, "add video recorder surface to previewBuilder: " + video_recorder_surface);
                            }
                            previewBuilder.addTarget(video_recorder_surface);
                        }
                        if (refresh != null) {
                            // The old preview's AF/AE state must never qualify the next shutter.
                            fastFocusedNs = 0;
                            lumiaLastAfState = null;
                            lumiaAfState = null;
                            lumiaAfStateNs = 0;
                            ready_for_capture = false;
                            has_received_frame = false;
                            resetCaptureResultInfo();
                        }
                        try {
                            setRepeatingRequest();
                            success = true;
                            if (refresh != null) refresh.configuredSession = session;
                            if (windowsFastStill && video_recorder == null)
                                Log.i(TAG, "RE16_STILL_SESSION shared=" + (target == LUMIA_SESSION_DEFAULT)
                                        + " raw=" + (imageReaderRaw != null));
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to start preview", e);
                            // we indicate that we failed to start the preview by setting captureSession back to null
                            // this will cause a CameraControllerException to be thrown below (if wait_until_started==true),
                            // or via the on_failed callback (if wait_until_started==false)
                            clearCoherentPreviewExposure();
                            captureSession = null;
                            extensionSession = null;
                            if (fencePrimarySetup && session != null) session.close();
                        }
                    }
                    synchronized( background_camera_lock ) {
                        callback_done = true;
                        background_camera_lock.notifyAll();
                    }
                    if( success && runnable != null && !wait_until_started ) {
                        // if not waiting, we run the runnable on UI thread now that preview is started
                        final Activity activity = (Activity)context;
                        activity.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if( MyDebug.LOG )
                                    Log.d(TAG, "call runnable as preview now started");
                                synchronized( background_camera_lock ) {
                                    if (fencePrimarySetup && (!ownsAttempt() || captureSession != session
                                            || app_is_paused)) return;
                                    if( camera == null ) {
                                        if( MyDebug.LOG ) {
                                            Log.d(TAG, "but camera is closed in the meantime");
                                        }
                                        // don't call onFailure() - if camera has closed in the meantime, no need to report to user (e.g. this might be going to Settings
                                        // whilst preview was starting)
                                        return;
                                    }
                                    if (fencePrimarySetup) setupDelivered = true;
                                }
                                runnable.run();
                            }
                        });
                    }
                    else if( !success ) {
                        onFailure();
                    }
                }

                @Override
                public void onConfigured(@NonNull CameraCaptureSession session) {
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "onConfigured: " + session);
                    }
                    onConfigured(session, null);
                }

                void onConfigureFailed() {
                    synchronized( background_camera_lock ) {
                        if (fencePrimarySetup && (!ownsAttempt() || app_is_paused)) {
                            callback_done = true;
                            background_camera_lock.notifyAll();
                            return;
                        }
                        callback_done = true;
                        background_camera_lock.notifyAll();
                    }
                    onFailure();
                    // don't throw CameraControllerException here, as won't be caught - instead we throw CameraControllerException below (if wait_until_started==true),
                    // or via the on_failed callback (if wait_until_started==false)
                }

                @Override
                public void onConfigureFailed(@NonNull CameraCaptureSession session) {
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "onConfigureFailed: " + session);
                    }
                    onConfigureFailed();
                }

                @Override
                public void onClosed(@NonNull CameraCaptureSession session) {
                    if (fencePrimarySetup) {
                        final Object closedEpoch;
                        final CameraDevice closedCamera;
                        final PrimaryRefresh interrupted;
                        final boolean setupWasPending;
                        final net.sourceforge.opencamera.LumiaPrimaryArcIdentity closedExact;
                        final PictureCallback closedPicture;
                        final ErrorCallback closedError;
                        final RawImage controllerRaw;
                        final PrimaryRawRecovery recovery;
                        synchronized (background_camera_lock) {
                            if (pendingPrimaryTimeout != null && pendingPrimaryTimeout.session == session) {
                                super.onClosed(session);
                                return;
                            }
                            // Explicit/superseded close invalidated the setup epoch before session.close().
                            if (!ownsSetup() || captureSession != session) {
                                super.onClosed(session);
                                return;
                            }
                            // Do not impose a new terminal on an unmarked/DNG-owned capture.
                            if (picture_cb != null && !currentPrimaryOwner(primaryIdentity)) {
                                super.onClosed(session);
                                return;
                            }
                            closedExact = picture_cb != null ? primaryIdentity : null;
                            closedPicture = closedExact != null ? picture_cb : null;
                            closedError = closedExact != null ? take_picture_error_cb : null;
                            // Managed takePendingRaw detaches before entering the application; only a
                            // remaining pending wrapper is still a controller lease.
                            controllerRaw = closedExact != null ? pending_raw_image : null;
                            if (closedExact != null) {
                                isolationSessionFenced = true;
                                pending_raw_image = null;
                                picture_cb = null;
                                take_picture_error_cb = null;
                                jpeg_todo = raw_todo = done_all_captures = false;
                                if (onRawImageAvailableListener != null) onRawImageAvailableListener.clear();
                            }
                            closedEpoch = new Object();
                            primarySetupEpoch = closedEpoch;
                            closedCamera = camera;
                            recovery = outstandingExactRaw(imageReaderRaw)
                                    ? new PrimaryRawRecovery(closedEpoch, closedCamera, imageReaderRaw) : null;
                            waitingPrimaryRawLease = recovery;
                            if (recovery != null) isolationSessionFenced = true;
                            PrimaryRefresh pending = pendingPrimaryRefresh;
                            interrupted = pending != null && (pending.oldSession == session || pending == refresh)
                                    ? pending : null;
                            setupWasPending = !setupDelivered && runnable != null && on_failed != null;
                            clearPrimaryTimeoutWatchdog();
                            isolationFresh = isolationFreshReserved = false;
                            freshIsolationCapture = null; strictFreshRawOwner = null;
                            cancelPrimaryIdentity();
                            if (closedExact != null) primaryIdentity = null;
                            clearCoherentPreviewExposure();
                            captureSession = null;
                        }
                        if (controllerRaw != null) controllerRaw.close();
                        ((Activity)context).runOnUiThread(() -> {
                            final boolean waitForRaw;
                            synchronized (background_camera_lock) {
                                if (primarySetupEpoch != closedEpoch || camera != closedCamera
                                        || captureSession != null || app_is_paused) return;
                                waitForRaw = recovery != null && waitingPrimaryRawLease == recovery
                                        && outstandingExactRaw(recovery.reader);
                                if (!waitForRaw && waitingPrimaryRawLease == recovery) waitingPrimaryRawLease = null;
                            }
                            final Runnable resume;
                            if (interrupted != null) {
                                resume = () -> finishPrimaryRefresh(interrupted);
                                if (!waitForRaw) resume.run();
                            }
                            else if (closedPicture != null) {
                                final boolean handled = closedPicture.onPrimarySessionClosed(closedExact, !waitForRaw);
                                resume = () -> {
                                    if (handled) closedPicture.onPrimaryRawLeaseReleased(closedExact);
                                    else if (closedError != null) closedError.onError();
                                };
                                if (!waitForRaw && !handled && closedError != null) closedError.onError();
                            }
                            else {
                                if (setupWasPending) on_failed.run();
                                else preview_error_cb.onPreviewSessionClosed();
                                // Idle recovery only releases the admission gate. The next user
                                // preview/shutter request follows the existing path.
                                resume = () -> {};
                            }
                            if (waitForRaw) {
                                synchronized (background_camera_lock) {
                                    if (waitingPrimaryRawLease != recovery) return;
                                    recovery.resume = resume;
                                }
                                maybeResumePrimaryRawRecovery();
                            }
                        });
                    }
                    super.onClosed(session);
                }

                /*@Override
                public void onReady(CameraCaptureSession session) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "onReady: " + session);
                    if( pending_request_when_ready != null ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "have pending_request_when_ready: " + pending_request_when_ready);
                        CaptureRequest request = pending_request_when_ready;
                        pending_request_when_ready = null;
                        try {
                            captureSession.capture(request, previewCaptureCallback, handler);
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to take picture", e);
                            jpeg_todo = false;
                            raw_todo = false;
                            picture_cb = null;
                            if( take_picture_error_cb != null ) {
                                take_picture_error_cb.onError();
                                take_picture_error_cb = null;
                            }
                        }
                    }
                }*/
            }
            final MyStateCallback myStateCallback = new MyStateCallback();

            Surface preview_surface;
            List<Surface> surfaces;
            synchronized( background_camera_lock ) {
                preview_surface = getPreviewSurface();
                if( video_recorder != null ) {
                    if( supports_photo_video_recording && !want_video_high_speed && want_photo_video_recording ) {
                        surfaces = Arrays.asList(preview_surface, video_recorder_surface, imageReader.getSurface());
                    }
                    else {
                        surfaces = Arrays.asList(preview_surface, video_recorder_surface);
                    }
                    // n.b., raw not supported for photo snapshots while video recording
                }
                else if( want_video_high_speed ) {
                    // future proofing - at the time of writing want_video_high_speed is only set when recording video,
                    // but if ever this is changed, can only support the preview_surface as a target
                    surfaces = Collections.singletonList(preview_surface);
                }
                else if (target == LUMIA_SESSION_VIEWFINDER) {
                    surfaces = Collections.singletonList(preview_surface);
                }
                else if( imageReaderRaw != null ) {
                    surfaces = Arrays.asList(preview_surface, imageReader.getSurface(), imageReaderRaw.getSurface());
                }
                else {
                    surfaces = Arrays.asList(preview_surface, imageReader.getSurface());
                }
                if (fencePrimarySetup) {
                    myStateCallback.primarySetup = new net.sourceforge.opencamera.LumiaSessionSetupOwner(
                            creatingEpoch, camera, previewBuilder, surface_texture, imageReader, imageReaderRaw);
                }
                if( MyDebug.LOG ) {
                    Log.d(TAG, "texture: " + texture);
                    Log.d(TAG, "preview_surface: " + preview_surface);
                    Log.d(TAG, "handler: " + handler);
                    Log.d(TAG, "surfaces: " + surfaces);
                }
            }
            if( MyDebug.LOG ) {
                if( video_recorder == null ) {
                    if( imageReaderRaw != null ) {
                        Log.d(TAG, "imageReaderRaw: " + imageReaderRaw);
                        Log.d(TAG, "imageReaderRaw: " + imageReaderRaw.getWidth());
                        Log.d(TAG, "imageReaderRaw: " + imageReaderRaw.getHeight());
                        Log.d(TAG, "imageReaderRaw: " + imageReaderRaw.getImageFormat());
                    }
                    else {
                        Log.d(TAG, "imageReader: " + imageReader);
                        Log.d(TAG, "imageReader width: " + imageReader.getWidth());
                        Log.d(TAG, "imageReader height: " + imageReader.getHeight());
                        Log.d(TAG, "imageReader format: " + imageReader.getImageFormat());
                    }
                }
            }
            if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
                resetCaptureResultInfo(); // important as extension modes don't receive capture result info

                if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "create extension capture session");
                    //int extension = CameraExtensionCharacteristics.EXTENSION_AUTOMATIC;
                    //int extension = CameraExtensionCharacteristics.EXTENSION_BOKEH;
                    int extension = camera_extension;
                    List<OutputConfiguration> outputs = createOutputConfigurationList(surfaces, preview_surface);
                    ExtensionSessionConfiguration extensionConfiguration = new ExtensionSessionConfiguration(
                            extension,
                            outputs,
                            executor,
                            new CameraExtensionSession.StateCallback() {
                                @Override
                                public void onConfigured(@NonNull CameraExtensionSession session) {
                                    if( MyDebug.LOG ) {
                                        Log.d(TAG, "onConfigured: " + session);
                                    }
                                    myStateCallback.onConfigured(null, session);
                                }

                                @Override
                                public void onConfigureFailed(@NonNull CameraExtensionSession session) {
                                    if( MyDebug.LOG ) {
                                        Log.d(TAG, "onConfigureFailed: " + session);
                                    }
                                    myStateCallback.onConfigureFailed();
                                }

                                @Override
                                public void onClosed(@NonNull CameraExtensionSession session) {
                                    if( MyDebug.LOG ) {
                                        Log.d(TAG, "onClosed: " + session);
                                    }
                                }
                            }
                    );
                    launchCameraSession(wait_until_started, new CreateCaptureSessionFunction() {
                        @Override
                        public void call() throws CameraAccessException {
                            synchronized( background_camera_lock ) {
                                if( camera == null ) {
                                    // don't throw exception as we don't want to show error toast, as it may be that another request to start preview is already active
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "camera is no longer open");
                                    return;
                                }
                                else if( app_is_paused ) {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "don't start session as app is pausing");
                                    return;
                                }
                                /*if( true )
                                    throw new UnsupportedOperationException(); // test*/
                                camera.createExtensionSession(extensionConfiguration);
                            }
                        }
                    }, on_failed);
                }
                is_video_high_speed = false;
            }
            else if( video_recorder != null && want_video_high_speed /*&& Build.VERSION.SDK_INT >= Build.VERSION_CODES.M*/ ) {
            //if( want_video_high_speed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "create high speed capture session");
                if( ( cameraIdSPhysical != null || want_jpeg_r ) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ) {
                    List<OutputConfiguration> outputs = createOutputConfigurationList(surfaces, preview_surface);
                    SessionConfiguration sessionConfiguration = new SessionConfiguration(SessionConfiguration.SESSION_HIGH_SPEED, outputs, executor, myStateCallback);
                    launchCameraSession(wait_until_started, new CreateCaptureSessionFunction() {
                        @Override
                        public void call() throws CameraAccessException {
                            synchronized( background_camera_lock ) {
                                if( camera == null ) {
                                    // don't throw exception as we don't want to show error toast, as it may be that another request to start preview is already active
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "camera is no longer open");
                                    return;
                                }
                                else if( app_is_paused ) {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "don't start session as app is pausing");
                                    return;
                                }
                                camera.createCaptureSession(sessionConfiguration);
                            }
                        }
                    }, on_failed);
                }
                else {
                    launchCameraSession(wait_until_started, new CreateCaptureSessionFunction() {
                        @Override
                        public void call() throws CameraAccessException {
                            synchronized( background_camera_lock ) {
                                if( camera == null ) {
                                    // don't throw exception as we don't want to show error toast, as it may be that another request to start preview is already active
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "camera is no longer open");
                                    return;
                                }
                                else if( app_is_paused ) {
                                    if( MyDebug.LOG )
                                        Log.d(TAG, "don't start session as app is pausing");
                                    return;
                                }
                                camera.createConstrainedHighSpeedCaptureSession(surfaces,
                                        myStateCallback,
                                        handler);
                            }
                        }
                    }, on_failed);
                }
                is_video_high_speed = true;
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "create capture session");
                try {
                    final Runnable launchFailure = fencePrimarySetup && on_failed != null ? () -> {
                        synchronized (background_camera_lock) {
                            if (!myStateCallback.ownsAttempt() || app_is_paused) return;
                        }
                        if (on_failed != null) on_failed.run();
                    } : on_failed;
                    if( ( cameraIdSPhysical != null || want_jpeg_r ) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ) {
                        List<OutputConfiguration> outputs = createOutputConfigurationList(surfaces, preview_surface);
                        /*camera.createCaptureSessionByOutputConfigurations(outputs,
                                myStateCallback,
                                handler);*/
                        SessionConfiguration sessionConfiguration = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, executor, myStateCallback);
                        launchCameraSession(wait_until_started, new CreateCaptureSessionFunction() {
                            @Override
                            public void call() throws CameraAccessException {
                                synchronized( background_camera_lock ) {
                                    if( camera == null ) {
                                        // don't throw exception as we don't want to show error toast, as it may be that another request to start preview is already active
                                        if( MyDebug.LOG )
                                            Log.d(TAG, "camera is no longer open");
                                        return;
                                    }
                                    else if( app_is_paused ) {
                                        if( MyDebug.LOG )
                                            Log.d(TAG, "don't start session as app is pausing");
                                        return;
                                    }
                                    if (fencePrimarySetup && !myStateCallback.ownsAttempt()) return;
                                    camera.createCaptureSession(sessionConfiguration);
                                }
                            }
                        }, launchFailure);
                    }
                    else {
                        launchCameraSession(wait_until_started, new CreateCaptureSessionFunction() {
                            @Override
                            public void call() throws CameraAccessException {
                                synchronized( background_camera_lock ) {
                                    /*if( true )
                                        throw new CameraAccessException(CameraAccessException.CAMERA_ERROR); // test*/
                                    if( camera == null ) {
                                        // don't throw exception as we don't want to show error toast, as it may be that another request to start preview is already active
                                        if( MyDebug.LOG )
                                            Log.d(TAG, "camera is no longer open");
                                        return;
                                    }
                                    else if( app_is_paused ) {
                                        if( MyDebug.LOG )
                                            Log.d(TAG, "don't start session as app is pausing");
                                        return;
                                    }
                                    if (fencePrimarySetup && !myStateCallback.ownsAttempt()) return;
                                    camera.createCaptureSession(surfaces,
                                            myStateCallback,
                                            handler);
                                }
                            }
                        }, launchFailure);
                    }
                    is_video_high_speed = false;
                }
                catch(NullPointerException e) {
                    // have had this from some devices on Google Play, from deep within createCaptureSession
                    // note, we put the catch here rather than below, so as to not mask nullpointerexceptions
                    // from my code
                    MyDebug.logStackTrace(TAG, "NullPointerException trying to create capture session", e);
                    throw new CameraControllerException();
                }
            }

            if( wait_until_started ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "wait until session created...");
                // n.b., we use the background_camera_lock lock instead of a separate lock, so that it's safe to call this
                // method under the background_camera_lock (if we did so but used a separate lock, we'd hang here, because
                // MyStateCallback.onConfigured() needs to lock on background_camera_lock, before it completes and sets
                // myStateCallback.callback_done to true.
                synchronized( background_camera_lock ) {
                    while( !myStateCallback.callback_done ) {
                        try {
                            // release the lock, and wait until myStateCallback calls notifyAll()
                            background_camera_lock.wait();
                        }
                        catch(InterruptedException e) {
                            MyDebug.logStackTrace(TAG, "InterruptedException from background_camera_lock.wait()", e);
                        }
                    }
                }
                if( MyDebug.LOG ) {
                    if( captureSession != null )
                        Log.d(TAG, "created captureSession: " + captureSession);
                    if( extensionSession != null )
                        Log.d(TAG, "created extensionSession: " + extensionSession);
                }
                synchronized( background_camera_lock ) {
                    if( !hasCaptureSession() ) {
                        if( MyDebug.LOG )
                            Log.e(TAG, "failed to create capture session");
                        throw new CameraControllerException();
                    }
                }

                if( runnable != null ) {
                    runnable.run();
                }
            }
            else {
                if( MyDebug.LOG )
                    Log.d(TAG, "NOT waiting until session created");
                // runnable is instead run from callback once preview is started
            }
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "CameraAccessException trying to create capture session", e);
            throw new CameraControllerException();
        }
        catch(IllegalArgumentException e) {
            // have had crashes from Google Play, from both createConstrainedHighSpeedCaptureSession and
            // createCaptureSession
            MyDebug.logStackTrace(TAG, "IllegalArgumentException trying to create capture session", e);
            throw new CameraControllerException();
        }
        catch(UnsupportedOperationException e) {
            // have had crashes from Google Play, from createExtensionSession
            MyDebug.logStackTrace(TAG, "UnsupportedOperationException trying to create capture session", e);
            throw new CameraControllerException();
        }
    }

    @Override
    public void startPreview(boolean wait_until_started, Runnable runnable, Runnable on_failed) throws CameraControllerException {
        if( MyDebug.LOG )
            Log.d(TAG, "startPreview");

        if( !camera_settings.has_af_mode && initial_focus_mode != null && sessionType != SessionType.SESSIONTYPE_EXTENSION ) {
            if( MyDebug.LOG )
                Log.d(TAG, "user didn't specify focus, so set to: " + initial_focus_mode);
            // If the caller hasn't set a focus mode, but focus modes are supported, it's still better to explicitly set one rather than leaving to the
            // builder's default - e.g., problem on Android emulator with LIMITED camera where it only supported infinity focus (CONTROL_AF_MODE_OFF), but
            // the preview builder defaults to CONTROL_AF_MODE_CONTINUOUS_PICTURE! This meant we froze when trying to take a photo, because we thought
            // we were in continuous picture mode and so waited in state STATE_WAITING_AUTOFOCUS, but the focus never occurred.
            // Ideally the caller to CameraController2 (Preview) should always explicitly set a focus mode if at least 1 focus mode is supported. At the
            // time of writing, Preview only sets a focus if at least 2 focus modes are supported. But even if we fix that in future, still good to have
            // well defined behaviour at the CameraController level.
            setFocusValue(initial_focus_mode);
        }

        synchronized( background_camera_lock ) {
            if( hasCaptureSession() ) {
                try {
                    setRepeatingRequest();
                    lumiaViewfinderPaused = false;
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to start preview", e);
                    // do via CameraControllerException instead of preview_error_cb, so caller immediately knows preview has failed
                    throw new CameraControllerException();
                }
                if( runnable != null ) {
                    runnable.run();
                }
                return;
            }
        }
        createCaptureSession(wait_until_started, runnable, on_failed, null, false);
    }

    @Override
    public void stopRepeating() {
        if( MyDebug.LOG )
            Log.d(TAG, "stopRepeating: " + this);
        stopPreview(false);
    }

    @Override
    public void stopPreview() {
        if( MyDebug.LOG )
            Log.d(TAG, "stopPreview: " + this);
        stopPreview(true);
    }

    public void stopPreview(boolean close_capture_session) {
        synchronized( background_camera_lock ) {
            primarySetupEpoch = new Object();
            pendingPrimaryRefresh = null;
            waitingPrimaryRawLease = null;
            if (onRawImageAvailableListener != null) onRawImageAvailableListener.clearFreshOwned();
            clearPrimaryTimeoutWatchdog();
            pendingPrimaryTimeout = null;
            isolationFresh = isolationFreshReserved = false;
            freshIsolationCapture = null; strictFreshRawOwner = null;
            cancelPrimaryIdentity();
            if (close_capture_session) dropLumiaSettleWait();
            lumiaViewfinderPaused = true;
            if (zslHistory != null && picture_cb == null) resetZsl();
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                return;
            }
            try {
                //pending_request_when_ready = null;

                try {
                    if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
                        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
                            extensionSession.stopRepeating();
                        }
                    }
                    else {
                        captureSession.stopRepeating();
                    }
                }
                catch(IllegalStateException e) {
                    MyDebug.logStackTrace(TAG, "captureSession already closed!", e);
                    // got this as a Google Play exception
                    // we still call close() below, as it has no effect if captureSession is already closed
                }
                if( close_capture_session ) {
                    // although stopRepeating() alone will pause the preview, seems better to close captureSession altogether - this allows the app to make changes such as changing the picture size
                    closeCaptureSession();
                }
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to stop repeating", e);
            }
            // simulate CameraController1 behaviour where face detection is stopped when we stop preview
            if( camera_settings.has_face_detect_mode && close_capture_session ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "cancel face detection");
                camera_settings.has_face_detect_mode = false;
                camera_settings.setFaceDetectMode(previewBuilder);
                // no need to call setRepeatingRequest(), we're just setting the camera_settings for when we restart the preview
            }
        }
    }

    @Override
    public boolean startFaceDetection() {
        if( MyDebug.LOG )
            Log.d(TAG, "startFaceDetection");
        BLOCK_FOR_EXTENSIONS();
        if( previewBuilder.get(CaptureRequest.STATISTICS_FACE_DETECT_MODE) != null && previewBuilder.get(CaptureRequest.STATISTICS_FACE_DETECT_MODE) != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF ) {
            if( MyDebug.LOG )
                Log.d(TAG, "face detection already enabled");
            return false;
        }
        if( supports_face_detect_mode_full ) {
            if( MyDebug.LOG )
                Log.d(TAG, "use full face detection");
            camera_settings.has_face_detect_mode = true;
            camera_settings.face_detect_mode = CaptureRequest.STATISTICS_FACE_DETECT_MODE_FULL;
        }
        else if( supports_face_detect_mode_simple ) {
            if( MyDebug.LOG )
                Log.d(TAG, "use simple face detection");
            camera_settings.has_face_detect_mode = true;
            camera_settings.face_detect_mode = CaptureRequest.STATISTICS_FACE_DETECT_MODE_SIMPLE;
        }
        else {
            Log.e(TAG, "startFaceDetection() called but face detection not available");
            return false;
        }
        camera_settings.setFaceDetectMode(previewBuilder);
        camera_settings.setSceneMode(previewBuilder); // also need to set the scene mode
        try {
            setRepeatingRequest();
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to start face detection", e);
            return false;
        }
        return true;
    }
    
    @Override
    public void setFaceDetectionListener(final FaceDetectionListener listener) {
        if( listener != null ) {
            BLOCK_FOR_EXTENSIONS();
        }
        this.face_detection_listener = listener;
        this.last_faces_detected = -1;
    }

    /* If do_af_trigger_for_continuous is false, doing an autoFocus() in continuous focus mode just
       means we call the autofocus callback the moment focus is not scanning (as with old Camera API).
       If do_af_trigger_for_continuous is true, we set CONTROL_AF_TRIGGER_START, and wait for
       CONTROL_AF_STATE_FOCUSED_LOCKED or CONTROL_AF_STATE_NOT_FOCUSED_LOCKED, similar to other focus
       methods.
       do_af_trigger_for_continuous==true used to have advantages:
         - On Nexus 6 for flash auto, it means ae state is set to FLASH_REQUIRED if it is required
           when it comes to taking the photo. If do_af_trigger_for_continuous==false, sometimes
           it's set to CONTROL_AE_STATE_CONVERGED even for dark scenes, so we think we can skip
           the precapture, causing photos to come out dark (or we can force always doing precapture,
           but that makes things slower when flash isn't needed)
           Update: this now seems hard to reproduce.
         - On OnePlus 3T, with do_af_trigger_for_continuous==false photos come out with blue tinge
           if the scene is not dark (but still dark enough that you'd want flash).
           do_af_trigger_for_continuous==true fixes this for cases where the flash fires for autofocus.
           Note that the problem is still not fixed for flash on where the scene is bright enough to
           not need flash (and so we don't fire flash for autofocus).
           Update: now fixed by setting TEMPLATE_PREVIEW for the precaptureBuilder.
       do_af_trigger_for_continuous==true has disadvantage:
         - On both Nexus 6 and OnePlus 3T, taking photos with flash is longer, as we have flash firing
           for autofocus and precapture. Though note this is the case with autofocus mode anyway.
       Note for fake flash mode, we still can use do_af_trigger_for_continuous==false (and doing the
       af trigger for fake flash mode can sometimes mean flash fires for too long and we get a worse
       result).
     */
    private final static boolean do_af_trigger_for_continuous = false;

    @Override
    public void autoFocus(final AutoFocusCallback cb, boolean capture_follows_autofocus_hint) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "autoFocus");
            Log.d(TAG, "capture_follows_autofocus_hint? " + capture_follows_autofocus_hint);
        }
        AutoFocusCallback push_autofocus_cb = null;
        synchronized( background_camera_lock ) {
            lumiaAfTimeoutMs = 0;
            lumiaLongAf = "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                    && net.sourceforge.opencamera.LumiaWindowsArc.flag("persist.debug.lumia.af_wait");
            fake_precapture_torch_focus_performed = false;
            if( !capture_follows_autofocus_hint )
                lumiaShutterWaitNs = 0;
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                // should call the callback, so the application isn't left waiting (e.g., when we autofocus before trying to take a photo)
                cb.onAutoFocus(false);
                return;
            }
            Integer focus_mode = previewBuilder.get(CaptureRequest.CONTROL_AF_MODE);
            if( MyDebug.LOG )
                Log.d(TAG, "focus mode: " + (focus_mode == null ? "null" : focus_mode));
            if( focus_mode == null ) {
                // we preserve the old Camera API where calling autoFocus() on a device without autofocus immediately calls the callback
                // (unclear if Open Camera needs this, but just to be safe and consistent between camera APIs)
                if( MyDebug.LOG )
                    Log.d(TAG, "no focus mode");
                cb.onAutoFocus(true);
                return;
            }
            else if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no auto focus for extensions");
                cb.onAutoFocus(true);
                return;
            }
            else if( (!do_af_trigger_for_continuous || use_fake_precapture_mode) && focus_mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE ) {
                // See note above for do_af_trigger_for_continuous
                if( MyDebug.LOG )
                    Log.d(TAG, "skip af trigger due to continuous mode");
                this.capture_follows_autofocus_hint = capture_follows_autofocus_hint;
                this.autofocus_cb = cb;
                this.autofocus_time_ms = System.currentTimeMillis();
                return;
            }
            else if( is_video_high_speed ) {
                // CONTROL_AF_TRIGGER_IDLE/CONTROL_AF_TRIGGER_START not supported for high speed video
                cb.onAutoFocus(true);
                return;
            }
            /*if( state == STATE_WAITING_AUTOFOCUS ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "already waiting for an autofocus");
                // need to update the callback!
                this.capture_follows_autofocus_hint = capture_follows_autofocus_hint;
                this.autofocus_cb = cb;
                this.autofocus_time_ms = System.currentTimeMillis();
                return;
            }*/
            CaptureRequest.Builder afBuilder = previewBuilder;
            if( MyDebug.LOG ) {
                {
                    MeteringRectangle [] areas = afBuilder.get(CaptureRequest.CONTROL_AF_REGIONS);
                    for(int i=0;areas != null && i<areas.length;i++) {
                        Log.d(TAG, i + " focus area: " + areas[i].getX() + " , " + areas[i].getY() + " : " + areas[i].getWidth() + " x " + areas[i].getHeight() + " weight " + areas[i].getMeteringWeight());
                    }
                }
                {
                    MeteringRectangle [] areas = afBuilder.get(CaptureRequest.CONTROL_AE_REGIONS);
                    for(int i=0;areas != null && i<areas.length;i++) {
                        Log.d(TAG, i + " metering area: " + areas[i].getX() + " , " + areas[i].getY() + " : " + areas[i].getWidth() + " x " + areas[i].getHeight() + " weight " + areas[i].getMeteringWeight());
                    }
                }
            }
            if( MyDebug.LOG )
                Log.d(TAG, "state is now STATE_WAITING_AUTOFOCUS");
            state = STATE_WAITING_AUTOFOCUS;
            precapture_state_change_time_ms = -1;
            this.capture_follows_autofocus_hint = capture_follows_autofocus_hint;
            this.autofocus_cb = cb;
            this.autofocus_time_ms = System.currentTimeMillis();
            try {
                if( use_fake_precapture_mode ) {
                    boolean want_flash = false;
                    if( camera_settings.flash_value.equals("flash_auto") || camera_settings.flash_value.equals("flash_frontscreen_auto") ) {
                        // calling fireAutoFlash() also caches the decision on whether to flash - otherwise if the flash fires now, we'll then think the scene is bright enough to not need the flash!
                        if( fireAutoFlash() )
                            want_flash = true;
                    }
                    else if( camera_settings.flash_value.equals("flash_on") ) {
                        want_flash = true;
                    }
                    if( want_flash ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "turn on torch for fake flash");
                        if( !camera_settings.has_iso ) {
                            // in auto-mode, need to ensure CONTROL_AE_MODE isn't est to flash auto/on for torch to work
                            // in manual-mode, fine as CONTROL_AE_MODE will be off
                            afBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                        }
                        afBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                        test_fake_flash_focus++;
                        fake_precapture_torch_focus_performed = true;
                        setRepeatingRequest(afBuilder.build());
                        // We sleep for a short time as on some devices (e.g., OnePlus 3T), the torch will turn off when autofocus
                        // completes even if we don't want that (because we'll be taking a photo).
                        // Note that on other devices such as Nexus 6, this problem doesn't occur even if we don't have a separate
                        // setRepeatingRequest.
                        // Update for 1.37: now we do need this for Nexus 6 too, after switching to setting CONTROL_AE_MODE_ON_AUTO_FLASH
                        // or CONTROL_AE_MODE_ON_ALWAYS_FLASH even for fake flash (see note in Camera2Settings.setAEMode()) - and we
                        // needed to increase to 200ms! Otherwise photos come out too dark for flash on if doing touch to focus then
                        // quickly taking a photo. (It also work to previously switch to CONTROL_AE_MODE_ON/FLASH_MODE_OFF first,
                        // but then the same problem shows up on OnePlus 3T again!)
                        try {
                            Thread.sleep(200);
                        }
                        catch(InterruptedException e) {
                            MyDebug.logStackTrace(TAG, "InterruptedException from sleep", e);
                        }
                    }
                }

                /* Lumia: with a flash AE mode the native AIS AEC turns the AF trigger into an
                 * LED-assisted scan; after it the AEC keeps PRECAPTURE and drops the precapture
                 * trigger, so the pre-flash never runs and the flash photo uses the ambient
                 * exposure. Run the AF scan with plain AE; runPrecapture restores the flash mode. */
                if( !use_fake_precapture_mode && !camera_settings.has_iso && sessionType == SessionType.SESSIONTYPE_NORMAL ) {
                    String fv = camera_settings.flash_value;
                    boolean will_flash = fv.equals("flash_on") || fv.equals("flash_red_eye") || (fv.equals("flash_auto") && is_flash_required);
                    String focus_light = lumiaFocusLight;
                    boolean low_light = is_flash_required || (capture_result_has_iso && capture_result_iso >= 400);
                    if( !will_flash && "auto".equals(focus_light) && low_light && fv.equals("flash_off")
                            && Boolean.TRUE.equals(characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)) ) {
                        // R20 focus light "Automatyczny": LED for the AF scan in low light even without flash;
                        // turned off again when AF completes (no precapture follows)
                        afBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                        afBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                        lumia_af_torch_only = true;
                        Log.i(TAG, "Lumia focus light auto: LED focus assist without flash (ISO " + (capture_result_has_iso ? capture_result_iso : -1) + ")");
                        setRepeatingRequest(afBuilder.build());
                        try { Thread.sleep(200); } catch(InterruptedException e) { MyDebug.logStackTrace(TAG, "InterruptedException from sleep", e); }
                    }
                    if( will_flash ) {
                        // Windows Lumia Camera lights the LED as focus assist in low light: here the
                        // app drives it as a torch for the AF scan (AE sees it; the pre-flash follows).
                        // Focus light "Zawsze wyłączone" (R20): the scan runs without the LED.
                        boolean assist = !"off".equals(focus_light) && low_light;
                        afBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                        afBuilder.set(CaptureRequest.FLASH_MODE, assist ? CameraMetadata.FLASH_MODE_TORCH : CameraMetadata.FLASH_MODE_OFF);
                        lumia_af_flash_suppressed = true;
                        Log.i(TAG, "Lumia flash: AF scan " + (assist ? "with LED focus assist" : "without LED") + " (" + fv + ", ISO " + (capture_result_has_iso ? capture_result_iso : -1) + ")");
                        if( assist ) {
                            setRepeatingRequest(afBuilder.build());
                            try { Thread.sleep(200); } catch(InterruptedException e) { MyDebug.logStackTrace(TAG, "InterruptedException from sleep", e); }
                        }
                    }
                }
                // Camera2Basic sets a trigger with capture
                // Google Camera sets to idle with a repeating request, then sets af trigger to start with a capture
                afBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
                setRepeatingRequest(afBuilder.build());
                afBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
                capture(afBuilder.build());
            }
            catch(CameraAccessException | IllegalStateException e) {
                // got IllegalStateException as a Google Play exception - this means the capture session is already closed
                MyDebug.logStackTrace(TAG, "failed to autofocus", e);
                state = STATE_NORMAL;
                precapture_state_change_time_ms = -1;
                push_autofocus_cb = autofocus_cb;
                autofocus_cb = null;
                this.autofocus_time_ms = -1;
                this.capture_follows_autofocus_hint = false;
            }
            afBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE); // ensure set back to idle
        }

        if( push_autofocus_cb != null ) {
            // should call callbacks without a lock
            push_autofocus_cb.onAutoFocus(false);
        }
    }

    @Override
    public void setCaptureFollowAutofocusHint(boolean capture_follows_autofocus_hint) {
        if( MyDebug.LOG ) {
            Log.d(TAG, "setCaptureFollowAutofocusHint");
            Log.d(TAG, "capture_follows_autofocus_hint? " + capture_follows_autofocus_hint);
        }
        BLOCK_FOR_EXTENSIONS();
        synchronized( background_camera_lock ) {
            this.capture_follows_autofocus_hint = capture_follows_autofocus_hint;
        }
    }

    @Override
    public void cancelAutoFocus() {
        if( MyDebug.LOG )
            Log.d(TAG, "cancelAutoFocus");
        AutoFocusCallback push_autofocus_cb = null;
        synchronized( background_camera_lock ) {
            // a photo waits for this callback: it must still be called, else the photo is lost
            if( capture_follows_autofocus_hint && autofocus_cb != null )
                push_autofocus_cb = takeAutofocusCallback(lumiaAfState, true);
            cancelAutoFocusLocked();
        }
        if( push_autofocus_cb != null ) {
            // should call callbacks without a lock
            push_autofocus_cb.onAutoFocus(false);
        }
    }

    private void cancelAutoFocusLocked() {
        synchronized( background_camera_lock ) {
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                return;
            }

            if( is_video_high_speed ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "video is high speed");
                return;
            }

            if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "session type extension");
                return;
            }

            previewBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL);
            // Camera2Basic does a capture then sets a repeating request - do the same here just to be safe
            try {
                capture();
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to cancel autofocus [capture]", e);
            }
            catch(IllegalStateException e) {
                MyDebug.logStackTrace(TAG, "failed to cancel autofocus [captureSession already closed!]", e);
                // got this as a Google Play exception - this means the capture session is already closed
            }
            previewBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
            this.autofocus_cb = null;
            this.autofocus_time_ms = -1;
            this.capture_follows_autofocus_hint = false;
            state = STATE_NORMAL;
            precapture_state_change_time_ms = -1;
            if( lumia_af_torch_only || lumia_af_flash_suppressed ) {
                // R20: cancelled AF must not leave the focus light on
                lumia_af_torch_only = false;
                lumia_af_flash_suppressed = false;
                camera_settings.setupBuilder(previewBuilder, false);
            }
            try {
                setRepeatingRequest();
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to set repeating request after cancelling autofocus", e);
            }
        }
    }

    @Override
    public void setContinuousFocusMoveCallback(ContinuousFocusMoveCallback cb) {
        if( MyDebug.LOG )
            Log.d(TAG, "setContinuousFocusMoveCallback");
        if( cb != null ) {
            BLOCK_FOR_EXTENSIONS();
        }
        this.continuous_focus_move_callback = cb;
    }

    /** Whether the stillRequest has a manual exposure time different to the preview, and if so,
     *  whether we first need to set the preview exposure to match (needed for Samsung Galaxy devices,
     *  which don't honor a manual exposure that's different to the current preview exposure).
     */
    private boolean adjustPreview(CaptureRequest stillRequest) {
        boolean adjust_preview = false;
        if( (is_samsung || test_force_run_post_capture) && !previewIsVideoMode ) {
            // don't do this if in video snapshot mode
            Integer ae_mode = stillRequest.get(CaptureRequest.CONTROL_AE_MODE);
            Long exposure_time = stillRequest.get(CaptureRequest.SENSOR_EXPOSURE_TIME);
            if( ae_mode != null && ae_mode == CameraMetadata.CONTROL_AE_MODE_OFF && exposure_time != null ) {
                Integer actual_ae_mode = previewBuilder.get(CaptureRequest.CONTROL_AE_MODE);
                if( actual_ae_mode != null && actual_ae_mode == CameraMetadata.CONTROL_AE_MODE_OFF ) {
                    // both preview and still are manual, so see if exposure times are the same
                    Long actual_exposure_time = previewBuilder.get(CaptureRequest.SENSOR_EXPOSURE_TIME);
                    if( actual_exposure_time != null && exposure_time > actual_exposure_time ) {
                        adjust_preview = true;
                    }
                }
                else {
                    // preview is auto but still is manual
                    adjust_preview = true;
                }
            }
        }
        return adjust_preview;
    }

    /** Adjusts the preview's manual exposure to match the stillRequest's manual exposure. Should only
     *  be called if adjustPreview() returns true.
     *  We use RUN_POST_CAPTURE, so we can be sure that the request to adjust the preview's exposure has
     *  completed.
     */
    private void adjustPreviewToStill(CaptureRequest stillRequest, PostCapture post_capture) throws CameraAccessException {
        if( MyDebug.LOG )
            Log.d(TAG, "adjustPreviewToStill");
        previewBuilder.set(CaptureRequest.CONTROL_AE_MODE, stillRequest.get(CaptureRequest.CONTROL_AE_MODE));
        previewBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, stillRequest.get(CaptureRequest.SENSOR_EXPOSURE_TIME));
        this.run_post_capture = post_capture;
        previewBuilder.setTag(new RequestTagObject(RequestTagType.RUN_POST_CAPTURE));
        captureSession.capture(previewBuilder.build(), previewCaptureCallback, handler);
        previewBuilder.setTag(null);
        setRepeatingRequest();
    }

    private void resetLumiaBracket() {
        if (lumia_auto_hdr_capture) {
            lumia_auto_hdr_capture = false;
            burst_type = lumia_saved_burst_type;
            expo_bracketing_n_images = lumia_saved_expo_n;
            LumiaWindowsArc.autoHdrCapture = false;
            LumiaWindowsArc.lowLightFrames = null;
            lumia_capture_plan = null;
        }
    }

    private boolean fitsLumiaPlan(LumiaWindowsArc.CapturePlan plan) {
        Range<Integer> isoRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
        if (!supports_exposure_time || isoRange == null) return false;
        for (LumiaWindowsArc.BracketFrame frame : plan.frames) {
            int iso = plan.mode == 9 ? LumiaWindowsArc.llfRawIso(frame.iso) : frame.iso;
            if (!isoRange.contains(iso) || frame.exposureNs < min_exposure_time || frame.exposureNs > max_exposure_time)
                return false;
        }
        return true;
    }

    /** The photo can't be taken as there is no capture session. Returns the error callback to call (without
     *  the lock) so the app doesn't wait for the photo forever, or null if the camera is closed or closing.
     */
    private ErrorCallback failPictureNoSession() {
        if( camera == null || app_is_paused )
            return null;
        if (lumia_order_fnf) LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
        if (zslHistory != null) resetZsl(); // don't keep the press time for the next photo
        ErrorCallback error = take_picture_error_cb;
        jpeg_todo = false;
        raw_todo = false;
        picture_cb = null;
        take_picture_error_cb = null;
        return error;
    }

    private void takePictureAfterPrecapture() {
        if( MyDebug.LOG )
            Log.d(TAG, "takePictureAfterPrecapture");
        long debug_time = 0;
        if( MyDebug.LOG ) {
            debug_time = System.currentTimeMillis();
        }

        boolean talkman = "talkman".equals(Build.DEVICE);
        if( talkman && !previewIsVideoMode )
            LumiaWindowsArc.logScene(cameraIdS, camera_settings.flash_value,
                    capture_result_has_iso ? capture_result_iso : -1,
                    capture_result_has_exposure_time ? capture_result_exposure_time : -1);
        boolean selector = talkman && LumiaWindowsArc.hdrSelector();
        boolean llf = talkman && "0".equals(cameraIdS) && LumiaWindowsArc.lowLightFusion();
        boolean allowAuto = (selector || llf) && lumia_skip_auto_flash && !use_fake_precapture_mode;
        if( !previewIsVideoMode && burst_type == BurstType.BURSTTYPE_NONE && LumiaWindowsArc.richCaptureActive &&
                imageReaderRaw != null && raw_todo && sessionType == SessionType.SESSIONTYPE_NORMAL && !camera_settings.has_iso &&
                !(use_fake_precapture_mode && fake_precapture_torch_performed)
                && (camera_settings.flash_value.equals("flash_off") || allowAuto) ) {
            LumiaWindowsArc.CapturePlan selected = null;
            if (selector || llf) {
                selected = LumiaWindowsArc.capturePlan(this, "1".equals(cameraIdS) ? 1 : 0,
                        LumiaWindowsArc.richMode);
                if (selected != null && (!(selected.mode == 9 ? llf : selector) || !fitsLumiaPlan(selected)))
                    selected = null;
            }
            LumiaWindowsArc.BracketFrame[] plan = selected != null ? selected.frames
                    : selector || allowAuto ? null : LumiaWindowsArc.autoHdrPlan(cameraIdS);
            if (plan != null) {
                boolean lowLight = selected != null && selected.mode == 9;
                synchronized( background_camera_lock ) {
                    // without a session, go on: the code below reports the error
                    if (hasCaptureSession()) {
                        lumia_saved_burst_type = burst_type;
                        lumia_saved_expo_n = expo_bracketing_n_images;
                        burst_type = BurstType.BURSTTYPE_EXPO;
                        expo_bracketing_n_images = plan.length;
                        lumia_auto_hdr_capture = true;
                        LumiaWindowsArc.autoHdrCapture = !lowLight;
                        if (selected != null) lumia_capture_plan = plan;
                        else LumiaWindowsArc.pendingAutoPlan = plan;
                        if (lowLight) LumiaWindowsArc.lowLightFrames = plan;
                    }
                }
            }
        }
        synchronized (background_camera_lock) {
            if (zslHistory != null && burst_type != BurstType.BURSTTYPE_NONE) {
                Log.i(TAG, "RE16_ZSL_APP frame=0 delta_ns=0 reason=burst");
                resetZsl();
            }
        }
        if( !previewIsVideoMode ) {
            // special burst modes not supported for photo snapshots when recording video
            if( burst_type == BurstType.BURSTTYPE_EXPO || burst_type == BurstType.BURSTTYPE_FOCUS ) {
                takePictureBurstBracketing();
                if( MyDebug.LOG ) {
                    Log.d(TAG, "takePictureAfterPrecapture() took: " + (System.currentTimeMillis() - debug_time));
                }
                return;
            }
            else if( burst_type == BurstType.BURSTTYPE_NORMAL || burst_type == BurstType.BURSTTYPE_CONTINUOUS ) {
                takePictureBurst(false);
                if( MyDebug.LOG ) {
                    Log.d(TAG, "takePictureAfterPrecapture() took: " + (System.currentTimeMillis() - debug_time));
                }
                return;
            }
        }

        CaptureRequest.Builder stillBuilder = null;
        CameraCaptureSession exactBuiltSession = null;
        ImageReader exactBuiltJpeg = null, exactBuiltRaw = null;
        PictureCallback exactBuiltCallback = null;
        boolean ok = true;
        ErrorCallback push_take_picture_error_cb = null;

        synchronized( background_camera_lock ) {
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                ok = false;
                push_take_picture_error_cb = failPictureNoSession();
            }
            else try {
                if( MyDebug.LOG ) {
                    if( imageReaderRaw != null ) {
                        Log.d(TAG, "imageReaderRaw: " + imageReaderRaw);
                        Log.d(TAG, "imageReaderRaw surface: " + imageReaderRaw.getSurface().toString());
                    }
                    else {
                        Log.d(TAG, "imageReader: " + imageReader.toString());
                        Log.d(TAG, "imageReader surface: " + imageReader.getSurface().toString());
                    }
                }
                // important to use TEMPLATE_MANUAL for manual exposure: this fixes bug on Pixel 6 Pro where manual exposure is ignored when longer than the
                // preview exposure time (oddly Galaxy S10e has the same bug since Android 11, but that isn't fixed with using TEMPLATE_MANUAL)
                stillBuilder = camera.createCaptureRequest(previewIsVideoMode ? CameraDevice.TEMPLATE_VIDEO_SNAPSHOT : camera_settings.has_iso ? CameraDevice.TEMPLATE_MANUAL : CameraDevice.TEMPLATE_STILL_CAPTURE);
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE));
                camera_settings.setupBuilder(stillBuilder, true);
                boolean fastStill = windowsFastStill && !previewIsVideoMode
                        && sessionType == SessionType.SESSIONTYPE_NORMAL
                        && burst_type == BurstType.BURSTTYPE_NONE && !camera_settings.has_iso;
                boolean fastAuto = fastStill && lumia_skip_auto_flash && !use_fake_precapture_mode
                        && "flash_auto".equals(camera_settings.flash_value);
                if (fastAuto) {
                    stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
                    Log.i(TAG, "RE16_STILL_FAST flash=auto-not-required");
                }
                if( use_fake_precapture_mode && fake_precapture_torch_performed ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "setting torch for capture");
                    if( !camera_settings.has_iso )
                        stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                    test_fake_flash_photo++;
                }
                // Versions previous to 1.51 would switch to manual mode and underexpose in bright scenes; however on more modern devices such as Samsung and
                // Pixels, this means that we lose the benefit of manufacturer algorithms creating a worse result. So we're better off staying in auto mode.
                // (Even on old versions, we didn't do this on OnePlus devices due to OnePlus 3T having preview corruption / camera freezing problems when
                // using manual shutter speeds.)
                //stillBuilder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                //stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH);
                if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && sessionType != SessionType.SESSIONTYPE_EXTENSION ) {
                    // unclear why we wouldn't want to request ZSL
                    // this is also required to enable HDR+ on Google Pixel devices when using Camera2: https://opensource.google.com/projects/pixelvisualcorecamera
                    // but don't set for extension sessions (in theory it should be ignored, but just in case)
                    stillBuilder.set(CaptureRequest.CONTROL_ENABLE_ZSL, !lumiaFreshFlashStill);
                    if( MyDebug.LOG ) {
                        Boolean zsl = stillBuilder.get(CaptureRequest.CONTROL_ENABLE_ZSL);
                        Log.d(TAG, "CONTROL_ENABLE_ZSL: " + (zsl==null ? "null" : zsl));
                    }
                }
                if (windowsRearStill && talkman && "0".equals(cameraIdS)
                        && !previewIsVideoMode && imageReaderRaw != null && raw_todo
                        && sessionType == SessionType.SESSIONTYPE_NORMAL && !camera_settings.has_iso
                        && !(use_fake_precapture_mode && fake_precapture_torch_performed)
                        && ("flash_off".equals(camera_settings.flash_value)
                            || ("flash_auto".equals(camera_settings.flash_value)
                                && lumia_skip_auto_flash && !lumiaFreshFlashStill
                                && capture_result_ae != null
                                && capture_result_ae == CaptureResult.CONTROL_AE_STATE_CONVERGED))) {
                    stillBuilder.set(CaptureRequest.CONTROL_ENABLE_ZSL, false);
                    stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
                    Log.i(TAG, "RE16_REAR_STILL_REQUEST_APP flash=" + camera_settings.flash_value);
                }
                if (zslSelected != null && zslVeto() == null && !lumiaFreshFlashStill) {
                    // This opt-in replaces the arcstill veto for this request only.
                    stillBuilder.set(CaptureRequest.CONTROL_ENABLE_ZSL, true);
                    stillBuilder.set(zslTrigger, zslTime);
                    zslStillTag = stillBuilder.build().getTag();
                }
                clearPending();
                // shouldn't add preview surface as a target - no known benefit to doing so
                stillBuilder.addTarget(imageReader.getSurface());
                exactBuiltSession = captureSession;
                exactBuiltJpeg = imageReader;
                exactBuiltCallback = picture_cb;
                if (imageReaderRaw != null) {
                    stillBuilder.addTarget(imageReaderRaw.getSurface());
                    exactBuiltRaw = imageReaderRaw;
                    if (windowsStillLsc && !previewIsVideoMode && sessionType == SessionType.SESSIONTYPE_NORMAL) {
                        Rect active = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE);
                        Integer cfa = characteristics.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT);
                        if (active != null && active.width() == 5344 && active.height() == 3744
                                && cfa != null && cfa == CameraMetadata.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG) {
                            stillBuilder.set(CaptureRequest.STATISTICS_LENS_SHADING_MAP_MODE,
                                    CameraMetadata.STATISTICS_LENS_SHADING_MAP_MODE_ON);
                        }
                    }
                }

                lumia_fnf_request = null;
                if( !lumia_order_fnf && net.sourceforge.opencamera.LumiaWindowsArc.fnfActive && !previewIsVideoMode && imageReaderRaw != null && raw_todo &&
                        sessionType != SessionType.SESSIONTYPE_EXTENSION && !camera_settings.has_iso &&
                        !(use_fake_precapture_mode && fake_precapture_torch_performed) &&
                        ( camera_settings.flash_value.equals("flash_on") || ( camera_settings.flash_value.equals("flash_auto") && is_flash_required ) ) ) {
                    // Windows FnF reference frame: flash off at the ambient AE of the preview
                    // before pre-flash (DynamicGainRatio: the reference keeps its own gain),
                    // RAW only
                    boolean ambient = lumia_ambient_exposure > 0 && lumia_ambient_iso > 0 && supports_exposure_time;
                    CaptureRequest.Builder nf = camera.createCaptureRequest(ambient ? CameraDevice.TEMPLATE_MANUAL : CameraDevice.TEMPLATE_STILL_CAPTURE);
                    camera_settings.setupBuilder(nf, true);
                    nf.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
                    if( ambient ) {
                        nf.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
                        nf.set(CaptureRequest.SENSOR_EXPOSURE_TIME, Math.min(max_exposure_time, Math.max(min_exposure_time, lumia_ambient_exposure)));
                        nf.set(CaptureRequest.SENSOR_SENSITIVITY, lumia_ambient_iso);
                        nf.set(CaptureRequest.SENSOR_FRAME_DURATION, lumia_ambient_frame > 0 ? Math.max(lumia_ambient_frame, lumia_ambient_exposure) : Math.max(1000000000L/30, lumia_ambient_exposure));
                    }
                    else
                        nf.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                    Log.i(TAG, "Lumia Dynamic Flash: reference exposure " + (ambient ? lumia_ambient_exposure + "ns ISO " + lumia_ambient_iso : "auto"));
                    nf.addTarget(imageReaderRaw.getSurface());
                    lumia_fnf_request = nf.build();
                }

                n_burst = 1;
                n_burst_taken = 0;
                n_burst_total = n_burst;
                n_burst_raw = raw_todo ? n_burst : 0;
                burst_single_request = false;
                if( !previewIsVideoMode ) {
                    // need to stop preview before capture (as done in Camera2Basic; otherwise we get bugs such as flash remaining on after taking a photo with flash)
                    // but don't do this in video mode - if we're taking photo snapshots while video recording, we don't want to pause video!
                    // update: bug with flash may have been device specific (things are fine with Nokia 8)
                    boolean keepPreview = fastStill && lumiaSession == LUMIA_SESSION_DEFAULT
                            && (fastAuto || "flash_off".equals(camera_settings.flash_value));
                    if (keepPreview)
                        Log.i(TAG, "RE16_STILL_FAST preview=repeating");
                    if (sessionType != SessionType.SESSIONTYPE_EXTENSION && !keepPreview)
                        captureSession.stopRepeating();
                }
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to take picture", e);
                ok = false;
                jpeg_todo = false;
                raw_todo = false;
                picture_cb = null;
                push_take_picture_error_cb = take_picture_error_cb;
                take_picture_error_cb = null;
            }
            catch(IllegalStateException e) {
                MyDebug.logStackTrace(TAG, "captureSession already closed!", e);
                ok = false;
                jpeg_todo = false;
                raw_todo = false;
                picture_cb = null;
                // don't report error, as camera is closed or closing
            }
        }

        // need to call callbacks without a lock
        if( ok && picture_cb != null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "call onStarted() in callback");
            picture_cb.onStarted();
        }

        if( ok ) {
            synchronized( background_camera_lock ) {
                if( !hasCaptureSession() ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "no camera or capture session");
                    ok = false;
                    push_take_picture_error_cb = failPictureNoSession();
                }
                else if( test_release_during_photo ) {
                    final Activity activity = (Activity)context;
                    activity.runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if( MyDebug.LOG )
                                Log.d(TAG, "test UI thread call release()");
                            release();
                        }
                    });
                    try {
                        Thread.sleep(1000);
                    }
                    catch(InterruptedException e) {
                        MyDebug.logStackTrace(TAG, "InterruptedException from sleep", e);
                    }
                }
                if( ok ) try {
                    if( MyDebug.LOG )
                        Log.d(TAG, "capture with stillBuilder");
                    //pending_request_when_ready = stillBuilder.build();

                    if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
                        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ) {
                            extensionSession.capture(stillBuilder.build(), executor, previewExtensionCaptureCallback);
                        }
                    }
                    else {
                        final CaptureRequest capture = stillBuilder.build();
                        boolean adjust_preview = adjustPreview(capture);
                        if( adjust_preview ) {
                            if( MyDebug.LOG )
                                Log.d(TAG, "long manual exposure workaround: adjust preview first");

                            PostCapture post_capture = new PostCapture() {
                                @Override
                                public void call() throws CameraAccessException {
                                    net.sourceforge.opencamera.LumiaLivingImage.markShutter();
                                    LumiaWindowsArc.mark("request");
                                    captureSession.capture(capture, previewCaptureCallback, handler);
                                }
                            };

                            adjustPreviewToStill(capture, post_capture);
                        }
                        else {
                            /* Lumia: the AIS AEC arms the strobe as precapture completes, so it fires on
                             * the very next frame - that frame must be the flash still. The no-flash RAW
                             * reference goes right after it (it was taken before and got the flash). */
                            if( lumia_fnf_request != null ) {
                                synchronized( lumia_fnf_lock ) {
                                    lumiaFnfResetLocked();
                                    lumia_fnf_pending = true;
                                }
                            }
                            net.sourceforge.opencamera.LumiaLivingImage.markShutter();
                            LumiaWindowsArc.mark("request");
                            if (exactPrimaryEligible() && exactBuiltSession == captureSession
                                    && exactBuiltJpeg == imageReader && exactBuiltRaw == imageReaderRaw
                                    && exactBuiltCallback == picture_cb) {
                                ((RequestTagObject) capture.getTag()).managedPrimary = true;
                                primaryIdentity = new net.sourceforge.opencamera.LumiaPrimaryArcIdentity(this, exactBuiltSession,
                                        exactBuiltJpeg, exactBuiltRaw, capture, exactBuiltCallback);
                                if (isolationFreshReserved && isolationJpeg == imageReader && isolationRaw == imageReaderRaw
                                        && !isolationRawHeld()) freshIsolationCapture = primaryIdentity;
                                isolationFreshReserved = false;
                                primaryIdentity.submitted(captureSession.capture(capture, previewCaptureCallback, handler));
                                if (freshIsolationCapture == primaryIdentity && !primaryIdentity.cancelled()
                                        && autofocus_cb == null && state == STATE_NORMAL && lumia_fnf_request == null
                                        && picture_cb != null && take_picture_error_cb != null)
                                    armPrimaryTimeout(primaryIdentity);
                            } else {
                                captureSession.capture(capture, previewCaptureCallback, handler);
                            }
                            if( lumia_fnf_request != null ) {
                                captureSession.capture(lumia_fnf_request, lumiaFnfCallback, handler);
                                Log.i(TAG, "Lumia Dynamic Flash: no-flash reference frame requested");
                            }
                        }
                        //captureSession.capture(stillBuilder.build(), new CameraCaptureSession.CaptureCallback() {
                        //}, handler);
                    }
                    playSound(shutter_click_sound); // play shutter sound asap, otherwise user has the illusion of being slow to take photos
                }
                catch(CameraAccessException e) {
                    cancelPrimaryIdentity();
                    MyDebug.logStackTrace(TAG, "failed to take picture", e);
                    //noinspection UnusedAssignment
                    ok = false;
                    if (lumia_order_fnf) LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
                    jpeg_todo = false;
                    raw_todo = false;
                    picture_cb = null;
                    push_take_picture_error_cb = take_picture_error_cb;
                }
                catch(IllegalStateException e) {
                    cancelPrimaryIdentity();
                    MyDebug.logStackTrace(TAG, "captureSession already closed!", e);
                    //noinspection UnusedAssignment
                    ok = false;
                    if (lumia_order_fnf) LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
                    jpeg_todo = false;
                    raw_todo = false;
                    picture_cb = null;
                    // don't report error, as camera is closed or closing
                }
            }
        }

        // need to call callbacks without a lock
        if( push_take_picture_error_cb != null ) {
            push_take_picture_error_cb.onError();
        }
        if( MyDebug.LOG ) {
            Log.d(TAG, "takePictureAfterPrecapture() took: " + (System.currentTimeMillis() - debug_time));
        }
    }

    public static List<Float> setupFocusBracketingDistances(float source, float target, int count) {
        List<Float> focus_distances = new ArrayList<>();
        float focus_distance_s = source;
        float focus_distance_e = target;
        final float max_focus_bracket_distance_c = 0.1f; // 10m
        focus_distance_s = Math.max(focus_distance_s, max_focus_bracket_distance_c); // since we'll dealing with 1/distance, use Math.max
        focus_distance_e = Math.max(focus_distance_e, max_focus_bracket_distance_c); // since we'll dealing with 1/distance, use Math.max
        if( MyDebug.LOG ) {
            Log.d(TAG, "focus_distance_s: " + focus_distance_s);
            Log.d(TAG, "focus_distance_e: " + focus_distance_e);
        }
        // we want to interpolate linearly in distance, not 1/distance
        float real_focus_distance_s = 1.0f/focus_distance_s;
        float real_focus_distance_e = 1.0f/focus_distance_e;
        if( MyDebug.LOG ) {
            Log.d(TAG, "real_focus_distance_s: " + real_focus_distance_s);
            Log.d(TAG, "real_focus_distance_e: " + real_focus_distance_e);
        }
        for(int i=0;i<count;i++) {
            if( MyDebug.LOG ) {
                Log.d(TAG, "i: " + i);
            }
            // for first and last, we still use the real focus distances; for intermediate values, we interpolate
            // with first/last clamped to max of 10m (to avoid taking reciprocal of 0)
            float distance;
            if( i == 0 ) {
                distance = source;
            }
            else if( i == count-1 ) {
                distance = target;
            }
            else {
                //float alpha = ((float)i)/(count-1.0f);
                // rather than linear interpolation, we use log, see https://stackoverflow.com/questions/5215459/android-mediaplayer-setvolume-function
                // this gives more shots are closer focus distances
                int value = i;
                if( real_focus_distance_s > real_focus_distance_e ) {
                    // if source is further than target, we still want the interpolation distances to be the same, but in reversed order
                    value = count-1-i;
                }
                float alpha = (float)(1.0-Math.log(count-value)/Math.log(count));
                if( real_focus_distance_s > real_focus_distance_e ) {
                    alpha = 1.0f-alpha;
                }
                float real_distance = (1.0f-alpha)*real_focus_distance_s + alpha*real_focus_distance_e;
                if( MyDebug.LOG ) {
                    Log.d(TAG, "    alpha: " + alpha);
                    Log.d(TAG, "    real_distance: " + real_distance);
                }
                distance = 1.0f/real_distance;
            }
            if( MyDebug.LOG ) {
                Log.d(TAG, "    distance: " + distance);
            }
            focus_distances.add(distance);
        }
        return focus_distances;
    }

    /** Lumia: one frame of the Windows HDR bracket (exposure and ISO from the Windows 3A). */
    private void lumiaPlanFrame(CaptureRequest.Builder b, net.sourceforge.opencamera.LumiaWindowsArc.BracketFrame f, Range<Integer> iso_range) {
        long et = Math.max(min_exposure_time, Math.min(max_exposure_time, f.exposureNs));
        b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, et);
        b.set(CaptureRequest.SENSOR_SENSITIVITY, Math.max(iso_range.getLower(), Math.min(iso_range.getUpper(), f.iso)));
        Long fd = b.get(CaptureRequest.SENSOR_FRAME_DURATION);
        if( fd == null || fd < et ) b.set(CaptureRequest.SENSOR_FRAME_DURATION, et);
    }

    private void takePictureBurstBracketing() {
        if( MyDebug.LOG )
            Log.d(TAG, "takePictureBurstBracketing");
        if( burst_type != BurstType.BURSTTYPE_EXPO && burst_type != BurstType.BURSTTYPE_FOCUS ) {
            Log.e(TAG, "takePictureBurstBracketing called but unexpected burst_type: " + burst_type);
        }
        BLOCK_FOR_EXTENSIONS(); // not supported for extension sessions

        List<CaptureRequest> requests = new ArrayList<>();
        CameraCaptureSession bracketBuiltSession = null;
        ImageReader bracketBuiltJpeg = null, bracketBuiltRaw = null;
        PictureCallback bracketBuiltCallback = null;
        LumiaWindowsArc.BracketFrame[] bracketBuiltLowLight = null;
        boolean bracketBuiltHdr = false, bracketBuiltNoDummy = false;
        boolean ok = true;
        ErrorCallback push_take_picture_error_cb = null;

        synchronized( background_camera_lock ) {
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                return;
            }
            try {
                if( MyDebug.LOG ) {
                    Log.d(TAG, "imageReader: " + imageReader.toString());
                    Log.d(TAG, "imageReader surface: " + imageReader.getSurface().toString());
                }
                int n_dummy_requests = 0;

                CaptureRequest.Builder stillBuilder = camera.createCaptureRequest((burst_type == BurstType.BURSTTYPE_EXPO || camera_settings.has_iso) ? CameraDevice.TEMPLATE_MANUAL : CameraDevice.TEMPLATE_STILL_CAPTURE);
                // Needs to be TEMPLATE_MANUAL! Otherwise first image in burst may come out incorrectly (on Pixel 6 Pro,
                // the first image incorrectly had HDR+ applied, which we don't want here). Also problem on Pixel 6 Pro
                // where manual exposure is ignored when longer than the preview exposure.
                // Update: but only when doing burst for expo bracketing, not focus bracketing (unless actually doing that
                // in manual mode)! (Only manual exposure should use TEMPLATE_MANUAL, otherwise focus bracketing images
                // come out underexposed on Pixel 6 Pro).
                // n.b., don't set RequestTagType.CAPTURE here - we only do it for the last of the burst captures (see below)
                camera_settings.setupBuilder(stillBuilder, true);

                if( MyDebug.LOG && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O  ) {
                    Boolean zsl = stillBuilder.get(CaptureRequest.CONTROL_ENABLE_ZSL);
                    Log.d(TAG, "CONTROL_ENABLE_ZSL: " + (zsl==null ? "null" : zsl));
                }

                clearPending();
                // shouldn't add preview surface as a target - see note in takePictureAfterPrecapture()
                // but also, adding the preview surface causes the dark/light exposures to be visible, which we don't want
                stillBuilder.addTarget(imageReader.getSurface());
                if( raw_todo )
                    stillBuilder.addTarget(imageReaderRaw.getSurface());
                bracketBuiltSession = captureSession;
                bracketBuiltJpeg = imageReader;
                bracketBuiltRaw = raw_todo ? imageReaderRaw : null;
                bracketBuiltCallback = picture_cb;

                if( burst_type == BurstType.BURSTTYPE_EXPO ) {

                if( MyDebug.LOG )
                    Log.d(TAG, "expo bracketing");

                /*stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);

                stillBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, -6);
                requests.add( stillBuilder.build() );
                stillBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, 0);
                requests.add( stillBuilder.build() );
                stillBuilder.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, 6);
                requests.add( stillBuilder.build() );*/

                stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
                if( use_fake_precapture_mode && fake_precapture_torch_performed ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "setting torch for capture");
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                    test_fake_flash_photo++;
                }
                // else don't turn torch off, as user may be in torch on mode

                Range<Integer> iso_range = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE); // may be null on some devices
                if( iso_range == null ) {
                    Log.e(TAG, "takePictureBurstBracketing called but null iso_range");
                }
                else {
                    // set ISO
                    int iso = 800;
                    // obtain current ISO/etc settings from the capture result - but if we're in manual ISO mode,
                    // might as well use the settings the user has actually requested (also useful for workaround for
                    // OnePlus 3T bug where the reported ISO and exposure_time are wrong in dark scenes)
                    if( camera_settings.has_iso )
                        iso = camera_settings.iso;
                    else if( capture_result_has_iso )
                        iso = capture_result_iso;
                    // see https://sourceforge.net/p/opencamera/tickets/321/ - some devices may have auto ISO that's
                    // outside of the allowed manual iso range!
                    iso = Math.max(iso, iso_range.getLower());
                    iso = Math.min(iso, iso_range.getUpper());
                    stillBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, iso );
                }
                if( capture_result_has_frame_duration  )
                    stillBuilder.set(CaptureRequest.SENSOR_FRAME_DURATION, capture_result_frame_duration);
                else
                    stillBuilder.set(CaptureRequest.SENSOR_FRAME_DURATION, 1000000000L/30);

                long base_exposure_time = 1000000000L/30;
                if( camera_settings.has_iso )
                    base_exposure_time = camera_settings.exposure_time;
                else if( capture_result_has_exposure_time )
                    base_exposure_time = capture_result_exposure_time;

                int n_half_images = expo_bracketing_n_images/2;
                final double scale = Math.pow(2.0, expo_bracketing_stops/(double)n_half_images);

                if( MyDebug.LOG ) {
                    Log.d(TAG, "taking expo bracketing with n_images: " + expo_bracketing_n_images);
                    Log.d(TAG, "ISO: " + stillBuilder.get(CaptureRequest.SENSOR_SENSITIVITY));
                    Log.d(TAG, "Frame duration: " + stillBuilder.get(CaptureRequest.SENSOR_FRAME_DURATION));
                    Log.d(TAG, "Base exposure time: " + base_exposure_time);
                    Log.d(TAG, "Min exposure time: " + min_exposure_time);
                    Log.d(TAG, "Max exposure time: " + max_exposure_time);
                }

                if( dummy_capture_hack && lumiaFastBurst() && LumiaWindowsArc.lowLightFrames == null ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "add dummy capture");
                    // dummy_capture_hack only supported for use_expo_fast_burst==true -
                    // supporting for use_expo_fast_burst==false would complicate the code, and
                    // these are only special case hacks anyway
                    stillBuilder.setTag(null);
                    requests.add( stillBuilder.build() );
                    n_dummy_requests++;
                    if( onImageAvailableListener != null )
                        onImageAvailableListener.skip_next_image = true;
                    if( onRawImageAvailableListener != null )
                        onRawImageAvailableListener.skip_next_image = true;
                }

                if (LumiaWindowsArc.lowLightFrames != null && lumia_capture_plan != null) {
                    bracketBuiltLowLight = lumia_capture_plan.clone();
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                        stillBuilder.set(CaptureRequest.CONTROL_ENABLE_ZSL, false);
                    Log.i(TAG, "LLF_REQUEST frames=" + java.util.Arrays.toString(lumia_capture_plan)
                            + " rawIsoLimit=400");
                    for (int i = 0; i < lumia_capture_plan.length; i++) {
                        LumiaWindowsArc.BracketFrame f = lumia_capture_plan[i];
                        stillBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, f.exposureNs);
                        stillBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, LumiaWindowsArc.llfRawIso(f.iso));
                        stillBuilder.set(CaptureRequest.SENSOR_FRAME_DURATION,
                                Math.max(f.exposureNs, capture_result_has_frame_duration ? capture_result_frame_duration : 1000000000L/30));
                        stillBuilder.setTag(new RequestTagObject(i == lumia_capture_plan.length - 1
                                ? RequestTagType.CAPTURE : RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                        requests.add(stillBuilder.build());
                    }
                } else {
                // Lumia: Windows HDR bracket shifts (factory Nips3A.Bracketing.Hdr) for 3 images
                final boolean lumia_hdr = n_half_images == 1 && (net.sourceforge.opencamera.LumiaWindowsArc.hdrActive || lumia_auto_hdr_capture);
                bracketBuiltHdr = lumia_hdr;
                // Windows Nips3A HDR bracket of this scene (reference, darker, lighter): exact exposure and ISO per frame
                LumiaWindowsArc.BracketFrame[] strictPlan = lumia_capture_plan;
                boolean strict = "talkman".equals(Build.DEVICE) && LumiaWindowsArc.hdrSelector();
                if (lumia_hdr && strict && !lumia_auto_hdr_capture && !camera_settings.has_iso
                        && camera_settings.flash_value.equals("flash_off")) {
                    LumiaWindowsArc.CapturePlan forced = LumiaWindowsArc.capturePlan(this, "1".equals(cameraIdS) ? 1 : 0, 3);
                    if (forced != null && fitsLumiaPlan(forced)) strictPlan = forced.frames;
                }
                if (strictPlan != null) {
                    Log.i(TAG, "HDR_REQUEST frames=" + java.util.Arrays.toString(strictPlan));
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF);
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                        stillBuilder.set(CaptureRequest.CONTROL_ENABLE_ZSL, false);
                }
                final LumiaWindowsArc.BracketFrame[] lumia_plan = strict ? strictPlan
                        : lumia_hdr && supports_exposure_time && iso_range != null
                        ? (lumia_auto_hdr_capture ? LumiaWindowsArc.takeAutoPlan() : LumiaWindowsArc.hdrPlan(cameraIdS)) : null;
                // darker images
                for(int i=0;i<n_half_images;i++) {
                    long exposure_time = base_exposure_time;
                    if( supports_exposure_time ) {
                        double this_scale = lumia_hdr ? Math.pow(2.0, net.sourceforge.opencamera.LumiaWindowsArc.HDR_DARK_STOPS) : scale;
                        for(int j=i;j<n_half_images-1;j++)
                            this_scale *= scale;
                        // warning "Possibly lossy implicit cast in compound assignment" suppressed:
                        // it's intentional that we divide long by double, and implicitly cast back to long
                        // (the suggested solution is to first cast the double to long before dividing, which
                        // we don't want)
                        //noinspection lossy-conversions
                        exposure_time /= this_scale;
                        if( exposure_time < min_exposure_time )
                            exposure_time = min_exposure_time;
                        if( MyDebug.LOG ) {
                            Log.d(TAG, "add burst request for " + i + "th dark image:");
                            Log.d(TAG, "    this_scale: " + this_scale);
                            Log.d(TAG, "    exposure_time: " + exposure_time);
                        }
                        if( lumia_plan != null ) lumiaPlanFrame(stillBuilder, lumia_plan[1], iso_range);
                        else stillBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure_time);
                        stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                        requests.add( stillBuilder.build() );
                    }
                }

                // base image
                if( MyDebug.LOG )
                    Log.d(TAG, "add burst request for base image");
                if( lumia_plan != null ) lumiaPlanFrame(stillBuilder, lumia_plan[0], iso_range);
                else stillBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, base_exposure_time);
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                requests.add( stillBuilder.build() );

                // lighter images
                for(int i=0;i<n_half_images;i++) {
                    long exposure_time = base_exposure_time;
                    if( supports_exposure_time ) {
                        double this_scale = lumia_hdr ? Math.pow(2.0, net.sourceforge.opencamera.LumiaWindowsArc.HDR_LIGHT_STOPS) : scale;
                        for(int j=0;j<i;j++)
                            this_scale *= scale;
                        // warning "Possibly lossy implicit cast in compound assignment" suppressed:
                        // it's intentional that we multiply long by double, and implicitly cast back to long
                        // (the suggested solution is to first cast the double to long before multiplying, which
                        // we don't want)
                        //noinspection lossy-conversions
                        exposure_time *= this_scale;
                        if( exposure_time > max_exposure_time )
                            exposure_time = max_exposure_time;
                        if( MyDebug.LOG ) {
                            Log.d(TAG, "add burst request for " + i + "th light image:");
                            Log.d(TAG, "    this_scale: " + this_scale);
                            Log.d(TAG, "    exposure_time: " + exposure_time);
                        }
                        if( lumia_plan != null ) lumiaPlanFrame(stillBuilder, lumia_plan[2], iso_range);
                        else stillBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure_time);
                        if( i == n_half_images - 1 ) {
                            // RequestTagType.CAPTURE should only be set for the last request, otherwise we'll may do things like turning
                            // off torch (for fake flash) before all images are received
                            // More generally, doesn't seem a good idea to be doing the post-capture commands (resetting ae state etc)
                            // multiple times, and before all captures are complete!
                            if( MyDebug.LOG )
                                Log.d(TAG, "set RequestTagType.CAPTURE for last burst request");
                            stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE));
                        }
                        else {
                            stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                        }
                        requests.add( stillBuilder.build() );
                    }
                }

                }
                burst_single_request = true;
                }
                else {
                    // BURSTTYPE_FOCUS
                    if( MyDebug.LOG )
                        Log.d(TAG, "focus bracketing");

                    if( use_fake_precapture_mode && fake_precapture_torch_performed ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "setting torch for capture");
                        if( !camera_settings.has_iso )
                            stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                        stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                        test_fake_flash_photo++;
                    }

                    stillBuilder.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF); // just in case

                    if( Math.abs(camera_settings.focus_distance - focus_bracketing_source_distance) < 1.0e-5 ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "current focus matches source");
                    }
                    else if( Math.abs(camera_settings.focus_distance - focus_bracketing_target_distance) < 1.0e-5 ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "current focus matches target");
                    }
                    else {
                        Log.d(TAG, "current focus matches neither source nor target");
                    }

                    List<Float> focus_distances = setupFocusBracketingDistances(focus_bracketing_source_distance, focus_bracketing_target_distance, focus_bracketing_n_images);
                    if( focus_bracketing_add_infinity ) {
                        focus_distances.add(0.0f);
                    }
                    for(int i=0;i<focus_distances.size();i++) {
                        stillBuilder.set(CaptureRequest.LENS_FOCUS_DISTANCE, focus_distances.get(i));
                        //stillBuilder.set(CaptureRequest.LENS_FOCUS_DISTANCE, focus_distances.get(focus_distances.size()-1));
                        if( i == focus_distances.size()-1 ) {
                            stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE)); // set capture tag for last only
                        }
                        else {
                            // note, even if we didn't need to set CAPTURE_BURST_IN_PROGRESS, we'd still want
                            // to set a RequestTagObject (e.g., type NONE) so that it can be changed later,
                            // so that cancelling focus bracketing works
                            //stillBuilder.setTag(new RequestTagObject(RequestTagType.NONE));
                            stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                        }
                        requests.add( stillBuilder.build() );

                        focus_bracketing_in_progress = true;
                    }

                    burst_single_request = false; // we set to false for focus bracketing, as we support bracketing with large numbers of images in this mode
                    //burst_single_request = true; // test
                }

                /*
                // testing:
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                requests.add( stillBuilder.build() );
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                requests.add( stillBuilder.build() );
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                requests.add( stillBuilder.build() );
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                requests.add( stillBuilder.build() );
                if( MyDebug.LOG )
                    Log.d(TAG, "set RequestTagType.CAPTURE for last burst request");
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE));
                requests.add( stillBuilder.build() );
                */

                bracketBuiltNoDummy = n_dummy_requests == 0;
                n_burst = requests.size() - n_dummy_requests;
                n_burst_total = n_burst;
                n_burst_taken = 0;
                n_burst_raw = raw_todo ? n_burst : 0;
                if( MyDebug.LOG ) {
                    Log.d(TAG, "n_burst: " + n_burst);
                    Log.d(TAG, "burst_single_request: " + burst_single_request);
                }

                if( !previewIsVideoMode ) {
                    captureSession.stopRepeating(); // see note under takePictureAfterPrecapture()
                }
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to take picture expo burst", e);
                ok = false;
                if (lumia_capture_plan != null) resetLumiaBracket();
                jpeg_todo = false;
                raw_todo = false;
                picture_cb = null;
                push_take_picture_error_cb = take_picture_error_cb;
            }
            catch(IllegalStateException e) {
                MyDebug.logStackTrace(TAG, "captureSession already closed!", e);
                ok = false;
                if (lumia_capture_plan != null) resetLumiaBracket();
                jpeg_todo = false;
                raw_todo = false;
                picture_cb = null;
                // don't report error, as camera is closed or closing
            }
        }

        // need to call callbacks without a lock
        if( ok && picture_cb != null ) {
            if( MyDebug.LOG )
                Log.d(TAG, "call onStarted() in callback");
            picture_cb.onStarted();
        }

        if( ok ) {
            synchronized( background_camera_lock ) {
                if( !hasCaptureSession() ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "no camera or capture session");
                    return;
                }
                try {
                    modified_from_camera_settings = true;
                    //setRepeatingRequest(requests.get(0));
                    if( lumiaFastBurst() && burst_type == BurstType.BURSTTYPE_EXPO ) { // always use slow burst for focus bracketing
                        if( MyDebug.LOG )
                            Log.d(TAG, "using fast burst");
                        net.sourceforge.opencamera.LumiaLivingImage.markShutter();
                        int sequenceId = captureSession.captureBurst(requests, previewCaptureCallback, handler);
                        if (LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_bracket")
                                && "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                                && !previewIsVideoMode && sessionType == SessionType.SESSIONTYPE_NORMAL
                                && LumiaWindowsArc.enabled(context) && raw_todo && burst_single_request
                                && bracketBuiltNoDummy && bracketBuiltSession == captureSession
                                && bracketBuiltJpeg != null && bracketBuiltJpeg == imageReader
                                && bracketBuiltRaw != null && bracketBuiltRaw == imageReaderRaw
                                && bracketBuiltCallback != null && bracketBuiltCallback == picture_cb
                                && bracketBuiltCallback.allowsExactBracketBackground()
                                && (bracketBuiltLowLight != null && bracketBuiltLowLight.length == 2 && requests.size() == 2
                                    || bracketBuiltLowLight == null && bracketBuiltHdr && requests.size() == 3)) {
                            exactBracket = new LumiaWindowsArc.ExactBracket(this, captureSession, imageReader,
                                    imageReaderRaw, picture_cb, requests, sequenceId, bracketBuiltLowLight);
                        }
                        if( MyDebug.LOG )
                            Log.d(TAG, "sequenceId: " + sequenceId);
                    }
                    else {
                        if( MyDebug.LOG )
                            Log.d(TAG, "using slow burst");
                        slow_burst_capture_requests = requests;
                        slow_burst_start_ms = System.currentTimeMillis();
                        net.sourceforge.opencamera.LumiaLivingImage.markShutter(); // frame-by-frame bracket starts now
                        if( burst_type == BurstType.BURSTTYPE_EXPO ) {
                            // Set preview to match - some devices (e.g. Samsung Galaxy) don't produce photos with correct exposure if
                            // the exposure is set to a different value than the preview.
                            // Although we don't/can't do this for fast burst, doing so here means such devices can use HDR/expo when
                            // using use_expo_fast_burst==false.
                            try {
                                previewBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);
                                previewBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, slow_burst_capture_requests.get(n_burst_taken).get(CaptureRequest.SENSOR_SENSITIVITY));
                                previewBuilder.set(CaptureRequest.SENSOR_FRAME_DURATION, slow_burst_capture_requests.get(n_burst_taken).get(CaptureRequest.SENSOR_FRAME_DURATION));

                                long exposure_time = slow_burst_capture_requests.get(n_burst_taken).get(CaptureRequest.SENSOR_EXPOSURE_TIME);
                                if( MyDebug.LOG ) {
                                    Log.d(TAG, "prepare preview for next exposure: " + exposure_time);
                                }
                                previewBuilder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exposure_time);

                                setRepeatingRequest(previewBuilder.build());
                            }
                            catch(CameraAccessException e) {
                                MyDebug.logStackTrace(TAG, "failed to take set exposure for next expo bracketing burst", e);
                                if (lumia_capture_plan != null) resetLumiaBracket();
                                jpeg_todo = false;
                                raw_todo = false;
                                picture_cb = null;
                                push_take_picture_error_cb = take_picture_error_cb;
                            }

                            postNextSlowBurst();
                        }
                        else {
                            // no need to set preview for first focus bracketing shot, the first focus bracketing always
                            // has same focus distance as preview
                            captureSession.capture(requests.get(0), previewCaptureCallback, handler);
                        }
                    }

                    playSound(shutter_click_sound); // play shutter sound asap, otherwise user has the illusion of being slow to take photos
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to take picture expo burst", e);
                    //noinspection UnusedAssignment
                    ok = false;
                    if (lumia_capture_plan != null) resetLumiaBracket();
                    jpeg_todo = false;
                    raw_todo = false;
                    picture_cb = null;
                    push_take_picture_error_cb = take_picture_error_cb;
                }
                catch(IllegalStateException e) {
                    MyDebug.logStackTrace(TAG, "captureSession already closed!", e);
                    //noinspection UnusedAssignment
                    ok = false;
                    if (lumia_capture_plan != null) resetLumiaBracket();
                    jpeg_todo = false;
                    raw_todo = false;
                    picture_cb = null;
                    // don't report error, as camera is closed or closing
                }
            }
        }

        // need to call callbacks without a lock
        if( push_take_picture_error_cb != null ) {
            push_take_picture_error_cb.onError();
        }
    }

    private void doTakePhotoBurst(CaptureRequest request, CaptureRequest last_request) throws CameraAccessException {
        if( burst_type == BurstType.BURSTTYPE_CONTINUOUS ) {
            if( MyDebug.LOG ) {
                Log.d(TAG, "continuous capture");
                if( !continuous_burst_in_progress )
                    Log.d(TAG, "    last continuous capture");
            }
            continuous_burst_requested_last_capture = !continuous_burst_in_progress;
            captureSession.capture(continuous_burst_in_progress ? request : last_request, previewCaptureCallback, handler);

            if( continuous_burst_in_progress ) {
                final int continuous_burst_rate_ms = 100;
                // also take the next burst after a delay
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        // note, even if continuous_burst_in_progress has become false by this point, still take one last
                        // photo, as need to ensure that we have a request with RequestTagType.CAPTURE, as well as ensuring
                        // we call the onCompleted() method of the callback
                        if( MyDebug.LOG ) {
                            Log.d(TAG, "take next continuous burst");
                            Log.d(TAG, "continuous_burst_in_progress: " + continuous_burst_in_progress);
                            Log.d(TAG, "n_burst: " + n_burst);
                        }
                        if( n_burst >= 5 || n_burst_raw >= 5 ) {
                            // Nokia 8 in std mode without post-processing options doesn't a limit of 10 (we only hit this
                            // if it's set to "n_burst >= 5")
                            // But Galaxy S24+ is slower, so need to set this limit not too high (otherwise we have a long
                            // lag of taking photos after releasing continuous burst). Also with the limit set to 10 or more,
                            // on Galaxy S24+ the preview can end up pausing during continuous burst, or in some cases
                            // taking a photo hangs.
                            if( MyDebug.LOG ) {
                                Log.d(TAG, "...but wait for continuous burst, as waiting for too many photos");
                            }
                            //throw new RuntimeException(); // test
                            handler.postDelayed(this, continuous_burst_rate_ms);
                        }
                        else if( picture_cb.imageQueueWouldBlock(n_burst_raw, n_burst+1) ) {
                            if( MyDebug.LOG ) {
                                Log.d(TAG, "...but wait for continuous burst, as image queue would block");
                            }
                            //throw new RuntimeException(); // test
                            handler.postDelayed(this, continuous_burst_rate_ms);
                        }
                        else {
                            takePictureBurst(true);
                        }
                    }
                }, continuous_burst_rate_ms);
            }
        }
        else {
            List<CaptureRequest> requests = new ArrayList<>();
            for(int i=0;i<n_burst-1;i++)
                requests.add(request);
            requests.add(last_request);
            if( MyDebug.LOG )
                Log.d(TAG, "captureBurst");
            net.sourceforge.opencamera.LumiaLivingImage.markShutter();
            // Install before submission so an image callback may snapshot the
            // generation even before captureBurst returns; result matching waits
            // for the capture lock and the returned sequence id.
            LumiaNrExposureTrace newNrTrace = null;
            if (Thread.holdsLock(background_camera_lock) && burst_for_noise_reduction &&
                    burst_type == BurstType.BURSTTYPE_NORMAL && !burst_single_request &&
                    n_burst_taken == 0 && n_burst_total == n_burst &&
                    n_burst >= 2 && n_burst <= 15 && !previewIsVideoMode && !raw_todo &&
                    !camera_settings.has_iso && "talkman".equals(Build.DEVICE) &&
                    "0".equals(cameraIdS) && sessionType == SessionType.SESSIONTYPE_NORMAL &&
                    "flash_off".equals(camera_settings.flash_value) &&
                    !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive &&
                    LumiaWindowsArc.flag("persist.debug.lumia.nr_exposure_trace") &&
                    !LumiaWindowsArc.enabled(context)) {
                newNrTrace = new LumiaNrExposureTrace(captureSession, imageReader,
                        request, last_request, n_burst);
                lumiaNrExposureTrace = newNrTrace;
            }
            int sequenceId;
            try {
                sequenceId = captureSession.captureBurst(requests, previewCaptureCallback, handler);
                if (newNrTrace != null) newNrTrace.sequence = sequenceId;
            } finally {
                if (newNrTrace != null && newNrTrace.sequence < 0 &&
                        lumiaNrExposureTrace == newNrTrace) lumiaNrExposureTrace = null;
            }
            if( MyDebug.LOG )
                Log.d(TAG, "sequenceId: " + sequenceId);
        }
    }

    /** Best-effort system status, never a local temperature estimate. */
    private int getNrThermalStatus() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
            return -1;
        try {
            PowerManager manager = context.getSystemService(PowerManager.class);
            return manager != null ? manager.getCurrentThermalStatus() : -1;
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private void takePictureBurst(boolean continuing_fast_burst) {
        if( MyDebug.LOG )
            Log.d(TAG, "takePictureBurst");
        if( burst_type != BurstType.BURSTTYPE_NORMAL && burst_type != BurstType.BURSTTYPE_CONTINUOUS ) {
            Log.e(TAG, "takePictureBurstBracketing called but unexpected burst_type: " + burst_type);
        }
        BLOCK_FOR_EXTENSIONS(); // not supported for extension sessions

        boolean is_new_burst = true;
        CaptureRequest request = null;
        CaptureRequest last_request = null;
        boolean ok = true;
        ErrorCallback push_take_picture_error_cb = null;

        // A synchronous system service call must precede the capture lock.
        // Recheck the complete stock NR scope under the existing lock below.
        final int nrThermalStatus = !continuing_fast_burst &&
                burst_type == BurstType.BURSTTYPE_NORMAL && burst_for_noise_reduction &&
                noise_reduction_low_light && "talkman".equals(Build.DEVICE) &&
                "0".equals(cameraIdS) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                LumiaWindowsArc.flag("persist.debug.lumia.nr_thermal_cap") &&
                !previewIsVideoMode && !raw_todo && !camera_settings.has_iso &&
                sessionType == SessionType.SESSIONTYPE_NORMAL &&
                "flash_off".equals(camera_settings.flash_value) &&
                !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive &&
                !LumiaWindowsArc.enabled(context) ? getNrThermalStatus() : -1;
        final long nrThermalSampleNs = nrThermalStatus >= 0
                ? SystemClock.elapsedRealtimeNanos() : 0L;

        synchronized( background_camera_lock ) {
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                return;
            }
            try {
                if( MyDebug.LOG ) {
                    Log.d(TAG, "imageReader: " + imageReader.toString());
                    Log.d(TAG, "imageReader surface: " + imageReader.getSurface().toString());
                }

                CaptureRequest.Builder stillBuilder = camera.createCaptureRequest(previewIsVideoMode ? CameraDevice.TEMPLATE_VIDEO_SNAPSHOT : camera_settings.has_iso ? CameraDevice.TEMPLATE_MANUAL : CameraDevice.TEMPLATE_STILL_CAPTURE);
                // N.B., takePictureBurst() not currently called if previewIsVideoMode==true, but have put this code here for possible future use.
                // Important to use TEMPLATE_MANUAL for manual exposure: this fixes bug on Pixel 6 Pro where manual exposure is ignored when longer than the
                // preview exposure time (e.g. for fast burst).
                // n.b., don't set RequestTagType.CAPTURE here - we only do it for the last of the burst captures (see below)
                camera_settings.setupBuilder(stillBuilder, true);
                if( use_fake_precapture_mode && fake_precapture_torch_performed ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "setting torch for capture");
                    if( !camera_settings.has_iso )
                        stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                    test_fake_flash_photo++;
                }

                if( !is_samsung && burst_type == BurstType.BURSTTYPE_NORMAL && burst_for_noise_reduction ) {
                    // Must be done after calling setupBuilder(), so we override the default EDGE_MODE and NOISE_REDUCTION_MODE.
                    // We disable noise-reduction etc for photo mode NR because on many devices this smears out detail that we actually
                    // aim to recover by averaging a stack of multiple images.
                    // Disabled for Samsung - firstly at least on Galaxy S24+ this has no effect except for unstable situations (e.g.,
                    // if Ultra HDR / JPEG_R is enabled then switching from STD to NR mode means this works for some reason, even though we
                    // don't enable JPEG_R for NR mode...). We could fix it by also changing for the preview, although this makes the
                    // code more complicated (we'd need to save the old values, and also avoid interactions with setNoiseReductionMode() and
                    // setEdgeMode()). But Galaxy S24+ at least seems to have better noise reduction such that detail is less likely to be
                    // smeared out, and overall quality of photos in NR mode seems better if run noise reduction etc as normal.
                    if( MyDebug.LOG )
                        Log.d(TAG, "optimise settings for burst_for_noise_reduction");
                    stillBuilder.set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_OFF);
                    stillBuilder.set(CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE, CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE_OFF);
                    stillBuilder.set(CaptureRequest.EDGE_MODE, CaptureRequest.EDGE_MODE_OFF);
                }

                if( !continuing_fast_burst ) {
                    clearPending();
                }
                // shouldn't add preview surface as a target - see note in takePictureAfterPrecapture()
                stillBuilder.addTarget(imageReader.getSurface());
                // RAW target added below

                if( use_fake_precapture_mode && fake_precapture_torch_performed ) {
                    stillBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                    test_fake_flash_photo++;
                }
                // else don't turn torch off, as user may be in torch on mode

                if( burst_type == BurstType.BURSTTYPE_CONTINUOUS ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "continuous burst mode");
                    raw_todo = false; // RAW works in continuous burst mode, but makes things very slow...
                    if( continuing_fast_burst ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "continuing fast burst");
                        n_burst++;
                        is_new_burst = false;
                        /*if( !continuous_burst_in_progress ) // test bug where we call callback onCompleted() before all burst images are received
                            n_burst = 1;*/
                    }
                    else {
                        if( MyDebug.LOG )
                            Log.d(TAG, "start continuous burst");
                        continuous_burst_in_progress = true;
                        n_burst = 1;
                        n_burst_taken = 0;
                    }
                    if( MyDebug.LOG )
                        Log.d(TAG, "n_burst is now " + n_burst);
                }
                else if( burst_for_noise_reduction ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "choose n_burst for burst_for_noise_reduction");
                    n_burst = 4;
                    n_burst_taken = 0;

                    if( capture_result_has_iso && capture_result_has_exposure_time ) {
                        if( HDRProcessor.sceneIsLowLight(capture_result_iso, capture_result_exposure_time) ) {
                            if( MyDebug.LOG )
                                Log.d(TAG, "optimise for dark scene");
                            n_burst = noise_reduction_low_light ? N_IMAGES_NR_DARK_LOW_LIGHT : N_IMAGES_NR_DARK;
                            final LumiaNrMotion nrMotion = lumiaNrMotion;
                            // Explicit experiment only for ordinary rear stock JPEG NR Low Light.
                            // Never change Windows ARC, other modes, exposure or manual settings.
                            if( nrMotion != null && noise_reduction_low_light &&
                                    burst_type == BurstType.BURSTTYPE_NORMAL && !continuing_fast_burst &&
                                    !previewIsVideoMode && !raw_todo && !camera_settings.has_iso &&
                                    "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS) &&
                                    sessionType == SessionType.SESSIONTYPE_NORMAL &&
                                    "flash_off".equals(camera_settings.flash_value) &&
                                    !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive &&
                                    !LumiaWindowsArc.enabled(context) ) {
                                n_burst = nrMotion.capFrames(n_burst, N_IMAGES_NR_DARK,
                                        SystemClock.elapsedRealtimeNanos());
                            }
                            // Independent explicit opt-in; never extends a motion-capped burst.
                            if( nrThermalStatus >= 0 && nrThermalSampleNs > 0 &&
                                    LumiaNrThermal.fresh(nrThermalSampleNs, SystemClock.elapsedRealtimeNanos()) &&
                                    noise_reduction_low_light &&
                                    burst_type == BurstType.BURSTTYPE_NORMAL && !continuing_fast_burst &&
                                    !previewIsVideoMode && !raw_todo && !camera_settings.has_iso &&
                                    "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS) &&
                                    sessionType == SessionType.SESSIONTYPE_NORMAL &&
                                    "flash_off".equals(camera_settings.flash_value) &&
                                    !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive &&
                                    !LumiaWindowsArc.enabled(context) ) {
                                final int capped = LumiaNrThermal.capFrames(n_burst,
                                        N_IMAGES_NR_DARK, nrThermalStatus);
                                if (capped < n_burst)
                                    Log.i(TAG, "stock NR thermal status=" + nrThermalStatus +
                                            " planned frames=" + n_burst + " capped=" + capped);
                                n_burst = capped;
                            }
                            // Versions previous to 1.51 would switch to manual mode and overexpose in bright scenes; however on more modern devices such as Samsung and
                            // Pixels, this means that we lose the benefit of manufacturer algorithms creating a worse result. So we're better off staying in auto mode.
                            // (Even on old versions, we didn't do this for OnePlus devices, due to bug on OnePlus 3T where manual mode can't be set above 800, so this
                            // would cause images to come out too dark.)
                        }
                        else if( capture_result_has_exposure_time ) {
                            final long fixed_exposure_time = 1000000000L/60;
                            long exposure_time = capture_result_exposure_time;
                            if( exposure_time <= fixed_exposure_time ) {
                                if( MyDebug.LOG )
                                    Log.d(TAG, "optimise for bright scene");
                                //n_burst = 2;
                                n_burst = 3;
                                // Versions previous to 1.51 would switch to manual mode and underexpose in bright scenes; however on more modern devices such as
                                // Samsung and Pixels, this means that we lose the benefit of manufacturer algorithms creating a worse result. So we're better off
                                // staying in auto mode.
                            }
                        }
                    }
                }
                else {
                    if( MyDebug.LOG )
                        Log.d(TAG, "user requested n_burst");
                    n_burst = burst_requested_n_images;
                    n_burst_taken = 0;
                }
                if( raw_todo )
                    stillBuilder.addTarget(imageReaderRaw.getSurface());
                n_burst_total = n_burst;
                n_burst_raw = raw_todo ? n_burst : 0;
                burst_single_request = false;

                if( MyDebug.LOG )
                    Log.d(TAG, "n_burst: " + n_burst);

                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE_BURST_IN_PROGRESS));
                request = stillBuilder.build();
                stillBuilder.setTag(new RequestTagObject(RequestTagType.CAPTURE));
                last_request = stillBuilder.build();

                // n.b., don't stop the preview with stop.Repeating when capturing a burst
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to take picture burst", e);
                ok = false;
                if (lumia_capture_plan != null) resetLumiaBracket();
                jpeg_todo = false;
                raw_todo = false;
                picture_cb = null;
                push_take_picture_error_cb = take_picture_error_cb;
            }
        }

        // need to call callbacks without a lock
        if( ok && picture_cb != null && is_new_burst ) {
            if( MyDebug.LOG )
                Log.d(TAG, "call onStarted() in callback");
            picture_cb.onStarted();
        }

        if( ok ) {
            synchronized( background_camera_lock ) {
                if( !hasCaptureSession() ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "no camera or capture session");
                    return;
                }
                try {
                    // if continuing_fast_burst==true, there is no need to adjust the preview again
                    boolean adjust_preview = !continuing_fast_burst && adjustPreview(request);
                    if( adjust_preview ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "long manual exposure workaround: adjust preview first");

                        final CaptureRequest request_f = request;
                        final CaptureRequest last_request_f = last_request;
                        PostCapture post_capture = new PostCapture() {
                            @Override
                            public void call() throws CameraAccessException {
                                doTakePhotoBurst(request_f, last_request_f);
                            }
                        };

                        adjustPreviewToStill(request, post_capture);
                    }
                    else {
                        doTakePhotoBurst(request, last_request);
                    }

                    if( !continuing_fast_burst ) {
                        playSound(shutter_click_sound); // play shutter sound asap, otherwise user has the illusion of being slow to take photos
                    }
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to take picture burst", e);
                    //noinspection UnusedAssignment
                    ok = false;
                    if (lumia_capture_plan != null) resetLumiaBracket();
                    jpeg_todo = false;
                    raw_todo = false;
                    picture_cb = null;
                    push_take_picture_error_cb = take_picture_error_cb;
                }
            }
        }

        // need to call callbacks without a lock
        if( push_take_picture_error_cb != null ) {
            push_take_picture_error_cb.onError();
        }
    }

    private void abortLumiaPrecapture() {
        abortLumiaPrecapture(null);
    }

    private void abortLumiaPrecapture(CaptureRequest expectedStart) {
        ErrorCallback error;
        synchronized (background_camera_lock) {
            if (expectedStart != null && expectedStart != lumiaPrecaptureStart) return;
            if (lumia_order_fnf) LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
            lumiaPrecapture = null;
            lumiaPrecaptureStart = null;
            state = STATE_NORMAL;
            precapture_state_change_time_ms = -1;
            count_precapture_timeout++;
            jpeg_todo = false;
            raw_todo = false;
            picture_cb = null;
            error = take_picture_error_cb;
            take_picture_error_cb = null;
            if (hasCaptureSession() && previewBuilder != null) {
                previewBuilder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                        CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_CANCEL);
                try {
                    capture();
                } catch (CameraAccessException | IllegalStateException e) {
                    Log.w(TAG, "Lumia flash: CANCEL failed", e);
                } finally {
                    previewBuilder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER,
                            CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);
                }
                try {
                    setRepeatingRequest();
                } catch (CameraAccessException | IllegalStateException e) {
                    Log.w(TAG, "Lumia flash: preview restore failed", e);
                }
            }
        }
        if (error != null) {
            error.onError();
        }
    }

    private void onLumiaPrecaptureTimeout(CaptureRequest startRequest) {
        boolean nativeStill;
        synchronized (background_camera_lock) {
            if (startRequest == null || lumiaPrecaptureStart != startRequest
                    || lumiaPrecapture == null || state != STATE_WAITING_PRECAPTURE_START) {
                return;
            }
            Integer requestedMode = startRequest.get(CaptureRequest.CONTROL_AE_MODE);
            boolean sameFlashMode = requestedMode != null
                    && (requestedMode == CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH
                        && "flash_auto".equals(camera_settings.flash_value)
                        || requestedMode == CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                        && "flash_on".equals(camera_settings.flash_value));
            // The still builder uses camera_settings (the preview can still carry AF-only settings).
            nativeStill = lumiaNativeStillFallback && sameFlashMode
                    && hasCaptureSession() && picture_cb != null
                    && lumiaPrecapture.canRequestNativeStill(SystemClock.elapsedRealtime());
            if (nativeStill) {
                lumiaPrecapture = null;
                lumiaPrecaptureStart = null;
                lumiaFreshFlashStill = true;
                state = STATE_NORMAL;
                precapture_state_change_time_ms = -1;
                count_precapture_timeout++;
            }
        }
        if (nativeStill) {
            // Keep the original AUTO/ON AE mode and ask the native still path for a fresh frame.
            Log.w(TAG, "LUMIA_FLASH_NATIVE_STILL aeMode="
                    + startRequest.get(CaptureRequest.CONTROL_AE_MODE));
            takePictureAfterPrecapture();
        } else {
            Log.w(TAG, windowsFlashSchedule ? "WINFLASH_PRECAPTURE_TIMEOUT"
                    : "LUMIA_FLASH_PRECAPTURE_UNCONFIRMED");
            abortLumiaPrecapture(startRequest);
        }
    }

    /** Starts the flash sequence once AE has settled in the flash mode with the focus light out. */
    private void startLumiaPrecapture(boolean ambientDone) {
        final LumiaSettleWait token = new LumiaSettleWait(ambientDone);
        boolean wait = false;
        synchronized (background_camera_lock) {
            if (guardLumiaFlash() && hasCaptureSession() && sessionType == SessionType.SESSIONTYPE_NORMAL
                    && !camera_settings.has_iso) {
                boolean focusLight = lumia_af_flash_suppressed;
                if (focusLight) {
                    // turn the focus light off now: AE has to see the scene that the pre-flash starts from
                    lumia_af_flash_suppressed = false;
                    camera_settings.setupBuilder(previewBuilder, false);
                }
                Integer mode = previewBuilder.get(CaptureRequest.CONTROL_AE_MODE);
                wait = mode != null && mode != CameraMetadata.CONTROL_AE_MODE_OFF
                        && (focusLight || !lumiaFlashSettle.isSettled(mode));
                if (wait && focusLight) {
                    try {
                        setRepeatingRequest();
                    } catch (CameraAccessException | IllegalStateException e) {
                        Log.w(TAG, "Lumia flash: could not turn the focus light off", e);
                        wait = false;
                    }
                }
                if (wait) {
                    lumiaSettleWait = token;
                    Log.i(TAG, "LUMIA_FLASH_SETTLE_WAIT focusLight=" + focusLight + " ambientDone=" + ambientDone);
                    handler.postDelayed(() -> finishLumiaSettle(token, false), LumiaFlashSettle.LIMIT_MS);
                }
            }
        }
        if (!wait && (ambientDone || !queueAmbientBeforePrecapture())) runPrecapture();
    }

    /** Call it with the lock held, before lumia_fnf_capture changes. */
    private void dropLumiaSettleWait() {
        LumiaSettleWait token = lumiaSettleWait;
        lumiaSettleWait = null;
        if (token != null && token.ambientDone && lumia_order_fnf)
            LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
    }

    private void finishLumiaSettle(LumiaSettleWait token, boolean settled) {
        synchronized (background_camera_lock) {
            if (token == null || lumiaSettleWait != token) return;
            lumiaSettleWait = null;
            if (!token.ambientDone) {
                // the values from takePicture() may come from a preview lit by the focus light
                lumia_ambient_exposure = capture_result_has_exposure_time ? capture_result_exposure_time : -1;
                lumia_ambient_iso = capture_result_has_iso ? capture_result_iso : -1;
                lumia_ambient_frame = capture_result_has_frame_duration ? capture_result_frame_duration : -1;
            }
        }
        Log.i(TAG, "LUMIA_FLASH_SETTLE_DONE settled=" + settled);
        if (token.ambientDone || !queueAmbientBeforePrecapture()) runPrecapture();
    }

    private void runPrecapture() {
        if( MyDebug.LOG )
            Log.d(TAG, "runPrecapture");
        if( lumia_af_flash_suppressed ) {
            lumia_af_flash_suppressed = false;
            camera_settings.setupBuilder(previewBuilder, false);
        }

        BLOCK_FOR_EXTENSIONS(); // not supported for extension sessions

        long debug_time = 0;
        if( MyDebug.LOG ) {
            debug_time = System.currentTimeMillis();
        }
        // first run precapture sequence

        ErrorCallback push_take_picture_error_cb = null;

        synchronized( background_camera_lock ) {
            if( !hasCaptureSession() ) {
                if (lumia_order_fnf) LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                return;
            }
            if( MyDebug.LOG ) {
                if( use_fake_precapture_mode )
                    Log.e(TAG, "shouldn't be doing standard precapture when use_fake_precapture_mode is true!");
                else if( burst_type != BurstType.BURSTTYPE_NONE )
                    Log.e(TAG, "shouldn't be doing precapture for burst - should be using fake precapture!");
            }
            try {
                // Use a separate builder for precapture - otherwise have problem that if we take photo with flash auto/on of dark scene, then point to a bright scene, the autoexposure isn't running until we autofocus again.
                // Important that this is TEMPLATE_PREVIEW not TEMPLATE_STILL_CAPTURE, otherwise we have various problems with flash:
                // * Flash won't fire on Galaxy devices.
                // * End up with blue tinge on OnePlus 3T.
                // * Flash auto produces blue tinge and leaves torch on for Pixel 6 Pro.
                final CaptureRequest.Builder precaptureBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);

                camera_settings.setupBuilder(precaptureBuilder, false);
                precaptureBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE);
                precaptureBuilder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_IDLE);

                precaptureBuilder.addTarget(getPreviewSurface());

                state = STATE_WAITING_PRECAPTURE_START;
                precapture_state_change_time_ms = System.currentTimeMillis();

                // first set precapture to idle - this is needed, otherwise we hang in state STATE_WAITING_PRECAPTURE_START, because precapture already occurred whilst autofocusing, and it doesn't occur again unless we first set the precapture trigger to idle
                if( MyDebug.LOG )
                    Log.d(TAG, "capture with precaptureBuilder");
                captureSession.capture(precaptureBuilder.build(), previewCaptureCallback, handler);
                captureSession.setRepeatingRequest(precaptureBuilder.build(), previewCaptureCallback, handler);

                // now set precapture
                precaptureBuilder.set(CaptureRequest.CONTROL_AE_PRECAPTURE_TRIGGER, CameraMetadata.CONTROL_AE_PRECAPTURE_TRIGGER_START);
                CaptureRequest startRequest = precaptureBuilder.build();
                lumiaPrecapture = guardLumiaFlash() ? new LumiaPrecapture() : null;
                lumiaPrecaptureStart = lumiaPrecapture != null ? startRequest : null;
                lumiaFlashTrace = lumiaPrecapture != null
                        && LumiaWindowsArc.flag("persist.debug.lumia.flash_trace");
                lumiaNativeStillFallback = lumiaPrecapture != null
                        && LumiaWindowsArc.flag("persist.debug.lumia.flash_fallback");
                int sequence = captureSession.capture(startRequest, previewCaptureCallback, handler);
                if (lumiaFlashTrace) {
                    Log.i(TAG, "LUMIA_FLASH_START seq=" + sequence
                            + " aeMode=" + startRequest.get(CaptureRequest.CONTROL_AE_MODE)
                            + " flashAvailable=" + characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE)
                            + " orderedFnf=" + lumia_order_fnf);
                }
                if ((windowsFlashSchedule || lumiaNativeStillFallback) && lumiaPrecapture != null) {
                    handler.postDelayed(() -> onLumiaPrecaptureTimeout(startRequest), lumia_precapture_done_timeout_c);
                    if (windowsFlashSchedule) Log.i(TAG, "WINFLASH_PRECAPTURE_START");
                }
            }
            catch(CameraAccessException e) {
                if (lumia_order_fnf) LumiaWindowsArc.discardRawNoFlash(lumia_fnf_capture);
                MyDebug.logStackTrace(TAG, "failed to precapture", e);
                jpeg_todo = false;
                raw_todo = false;
                picture_cb = null;
                push_take_picture_error_cb = take_picture_error_cb;
            }
        }

        // need to call callbacks without a lock
        if( push_take_picture_error_cb != null ) {
            push_take_picture_error_cb.onError();
        }
        if( MyDebug.LOG ) {
            Log.d(TAG, "runPrecapture() took: " + (System.currentTimeMillis() - debug_time));
        }
    }
    
    private void runFakePrecapture() {
        if( MyDebug.LOG )
            Log.d(TAG, "runFakePrecapture");

        BLOCK_FOR_EXTENSIONS(); // not supported for extension sessions

        long debug_time = 0;
        if( MyDebug.LOG ) {
            debug_time = System.currentTimeMillis();
        }

        boolean turn_frontscreen_on = false;
        ErrorCallback push_take_picture_error_cb = null;

        synchronized( background_camera_lock ) {
            switch(camera_settings.flash_value) {
                case "flash_auto":
                case "flash_on":
                    if(MyDebug.LOG)
                        Log.d(TAG, "turn on torch");
                    if( !camera_settings.has_iso ) {
                        // in auto-mode, need to ensure CONTROL_AE_MODE isn't est to flash auto/on for torch to work
                        // in manual-mode, fine as CONTROL_AE_MODE will be off
                        previewBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON);
                    }
                    previewBuilder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH);
                    test_fake_flash_precapture++;
                    fake_precapture_torch_performed = true;
                    break;
                case "flash_frontscreen_auto":
                case "flash_frontscreen_on":
                    turn_frontscreen_on = true;
                    break;
                default:
                    if(MyDebug.LOG)
                        Log.e(TAG, "runFakePrecapture called with unexpected flash value: " + camera_settings.flash_value);
                    break;
            }
        }

        // need to call callbacks without a lock
        if( turn_frontscreen_on ) {
            if(picture_cb != null) {
                if(MyDebug.LOG)
                    Log.d(TAG, "request screen turn on for frontscreen flash");
                picture_cb.onFrontScreenTurnOn();
            }
            else {
                if (MyDebug.LOG)
                    Log.e(TAG, "can't request screen turn on for frontscreen flash, as no picture_cb");
            }
        }

        synchronized( background_camera_lock ) {
            state = STATE_WAITING_FAKE_PRECAPTURE_START;
            precapture_state_change_time_ms = System.currentTimeMillis();
            fake_precapture_turn_on_torch_id = null;
            try {
                CaptureRequest request = previewBuilder.build();
                if( fake_precapture_torch_performed ) {
                    fake_precapture_turn_on_torch_id = request;
                    if( MyDebug.LOG )
                        Log.d(TAG, "fake_precapture_turn_on_torch_id: " + request);
                }
                setRepeatingRequest(request);
            }
            catch(CameraAccessException e) {
                MyDebug.logStackTrace(TAG, "failed to start fake precapture", e);
                jpeg_todo = false;
                raw_todo = false;
                picture_cb = null;
                push_take_picture_error_cb = take_picture_error_cb;
            }
        }

        // need to call callbacks without a lock
        if( push_take_picture_error_cb != null ) {
            push_take_picture_error_cb.onError();
        }
        if( MyDebug.LOG ) {
            Log.d(TAG, "runFakePrecapture() took: " + (System.currentTimeMillis() - debug_time));
        }
    }

    private boolean fireAutoFlashFrontScreen() {
        // iso_threshold fine-tuned for Nexus 6 - front camera ISO never goes above 805, but a threshold of 700 is too low
        final int iso_threshold = 750;
        return capture_result_has_iso && capture_result_iso >= iso_threshold;
    }
    
    /** Used in use_fake_precapture mode when flash is auto, this returns whether we fire the flash.
     *  If the decision was recently calculated, we return that same decision - used to fix problem that if
     *  we fire flash during autofocus (for autofocus mode), we don't then want to decide the scene is too
     *  bright to not need flash for taking photo!
     */
    private boolean fireAutoFlash() {
        if( MyDebug.LOG )
            Log.d(TAG, "fireAutoFlash");
        long time_now = System.currentTimeMillis();
        if( MyDebug.LOG && fake_precapture_use_flash_time_ms != -1 ) {
            Log.d(TAG, "fake_precapture_use_flash_time_ms: " + fake_precapture_use_flash_time_ms);
            Log.d(TAG, "time_now: " + time_now);
            Log.d(TAG, "time since last flash auto decision: " + (time_now - fake_precapture_use_flash_time_ms));
        }
        final long cache_time_ms = 3000; // needs to be at least the time of a typical autoflash, see comment for this function above
        if( fake_precapture_use_flash_time_ms != -1 && time_now - fake_precapture_use_flash_time_ms < cache_time_ms ) {
            if( MyDebug.LOG )
                Log.d(TAG, "use recent decision: " + fake_precapture_use_flash);
            fake_precapture_use_flash_time_ms = time_now;
            return fake_precapture_use_flash;
        }
        switch(camera_settings.flash_value) {
            case "flash_auto":
                fake_precapture_use_flash = is_flash_required;
                break;
            case "flash_frontscreen_auto":
                fake_precapture_use_flash = fireAutoFlashFrontScreen();
                if(MyDebug.LOG)
                    Log.d(TAG, "    ISO was: " + capture_result_iso);
                break;
            default:
                // shouldn't really be calling this function if not flash auto...
                fake_precapture_use_flash = false;
                break;
        }
        if( MyDebug.LOG )
            Log.d(TAG, "fake_precapture_use_flash: " + fake_precapture_use_flash);
        // We only cache the result if we decide to turn on torch, as that mucks up our ability to tell if we need the flash (since once the torch
        // is on, the ae_state thinks it's bright enough to not need flash!)
        // But if we don't turn on torch, this problem doesn't occur, so no need to cache - and good that the next time we should make an up-to-date
        // decision.
        if( fake_precapture_use_flash ) {
            fake_precapture_use_flash_time_ms = time_now;
        }
        else {
            fake_precapture_use_flash_time_ms = -1;
        }
        return fake_precapture_use_flash;
    }
    
    public boolean primaryRefreshPending() {
        synchronized (background_camera_lock) {
            return pendingPrimaryRefresh != null || waitingPrimaryRawLease != null || pendingPrimaryTimeout != null;
        }
    }

    public boolean primaryRawRecoveryPending() {
        synchronized (background_camera_lock) {
            return waitingPrimaryRawLease != null || pendingPrimaryTimeout != null
                    || strictFreshRawOwner != null && primaryIdentity == strictFreshRawOwner;
        }
    }

    /** Refresh before the next actual shutter's AF/AE path, never while a DNG saver owns an Image. */
    public boolean refreshPrimaryReadersBeforeFocus(PrimaryRefreshCallback callback) {
        if (Looper.myLooper() != Looper.getMainLooper() || !callback.isCurrent()) return false;
        final PrimaryRefresh refresh;
        synchronized (background_camera_lock) {
            if (pendingPrimaryRefresh != null) return true;
            if (!isolationNeedsRefresh || isolationJpeg != imageReader || isolationRaw != imageReaderRaw
                    || camera == null || app_is_paused || captureSession == null || isolationRawHeld()
                    || sessionType != SessionType.SESSIONTYPE_NORMAL || lumiaSession != LUMIA_SESSION_DEFAULT
                    || previewIsVideoMode || picture_cb != null || !jpegOnlyStandard
                    || autofocus_cb != null || state != STATE_NORMAL || lumia_fnf_request != null
                    || !LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_primary_isolate")
                    || !LumiaWindowsArc.flag("persist.debug.lumia.arc_exact_primary")
                    || !LumiaWindowsArc.enabled(context) || camera_settings.has_iso || !"flash_off".equals(camera_settings.flash_value)
                    || zslStandard || onceSession || burst_type != BurstType.BURSTTYPE_NONE
                    || LumiaWindowsArc.richCaptureActive || LumiaWindowsArc.fnfActive
                    || net.sourceforge.opencamera.LumiaLivingImage.wanted) return false;
            refresh = new PrimaryRefresh(camera, captureSession, imageReader, imageReaderRaw, callback);
            pendingPrimaryRefresh = refresh;
            isolationSessionFenced = true;
        }
        Handler main = new Handler(Looper.getMainLooper());
        // Both normal capture results and configuration callbacks run on CameraBackground.
        // Drain callbacks already executing before any reader/surface is replaced.
        final Runnable start = () -> {
            final boolean canStart;
            synchronized (background_camera_lock) {
                if (pendingPrimaryRefresh != refresh) return;
                if (camera != refresh.camera || app_is_paused) { pendingPrimaryRefresh = null; return; }
                canStart = captureSession == refresh.oldSession && imageReader == refresh.oldJpeg
                        && imageReaderRaw == refresh.oldRaw;
            }
            if (!refresh.callback.isCurrent()) {
                synchronized (background_camera_lock) {
                    if (pendingPrimaryRefresh == refresh) pendingPrimaryRefresh = null;
                }
                return;
            }
            if (!canStart) { finishPrimaryRefresh(refresh); return; }
            try {
                createCaptureSession(false, () -> maybeFinishPrimaryRefresh(refresh),
                        () -> finishPrimaryRefresh(refresh), null, false,
                        LUMIA_SESSION_DEFAULT, false, refresh);
            } catch (CameraControllerException e) {
                finishPrimaryRefresh(refresh);
            }
        };
        main.postDelayed(() -> finishPrimaryRefresh(refresh), 5000);
        final Handler background = handler;
        if (background == null || !background.post(() -> main.post(start))) {
            main.post(() -> finishPrimaryRefresh(refresh));
        }
        return true;
    }

    private void maybeFinishPrimaryRefresh(PrimaryRefresh refresh) {
        synchronized (background_camera_lock) {
            if (pendingPrimaryRefresh != refresh || !refresh.previewReady
                    || captureSession != refresh.configuredSession) return;
        }
        finishPrimaryRefresh(refresh);
    }

    /** Success, failure or timeout: any working session (the configured replacement, or the old one
     * that was never replaced) takes the shot; otherwise the caller restarts the preview. */
    private void finishPrimaryRefresh(PrimaryRefresh refresh) {
        // This terminal runs on the UI thread. A replacement Preview must never trigger close/recovery.
        if (!refresh.callback.isCurrent()) {
            synchronized (background_camera_lock) {
                if (pendingPrimaryRefresh == refresh) pendingPrimaryRefresh = null;
            }
            return;
        }
        boolean ready;
        synchronized (background_camera_lock) {
            if (pendingPrimaryRefresh != refresh) return;
            if (camera != refresh.camera || app_is_paused) {
                pendingPrimaryRefresh = null;
                return;
            }
            ready = captureSession != null && imageReader != null
                    && (captureSession == refresh.configuredSession && captureSession != refresh.oldSession
                            && imageReader != refresh.oldJpeg && imageReaderRaw != refresh.oldRaw
                        || captureSession == refresh.oldSession && imageReader == refresh.oldJpeg
                            && imageReaderRaw == refresh.oldRaw);
            if (!ready && captureSession != null && captureSession != refresh.oldSession
                    && captureSession != refresh.configuredSession) {
                pendingPrimaryRefresh = null; // a replacement session is not this attempt's resource
                return;
            }
            if (!ready) closeCaptureSession();
            else pendingPrimaryRefresh = null;
        }
        if (!refresh.callback.isCurrent()) return;
        if (ready) refresh.callback.onReady();
        else refresh.callback.onFailed();
    }

    @Override
    public void takePicture(final PictureCallback picture, final ErrorCallback error) {
        if( MyDebug.LOG )
            Log.d(TAG, "takePicture");
        long debug_time = 0;
        if( MyDebug.LOG ) {
            debug_time = System.currentTimeMillis();
        }

        if (lumiaSession == LUMIA_SESSION_VIEWFINDER) {
            if (Looper.myLooper() != Looper.getMainLooper()) {
                new Handler(Looper.getMainLooper()).post(() -> takePicture(picture, error));
                return;
            }
            try {
                int target = windowsFastStill ? LUMIA_SESSION_DEFAULT : LUMIA_SESSION_STILL;
                createCaptureSession(true, null, null, null, false, target, true);
            } catch (CameraControllerException first) {
                lumiaSplitFailed = true;
                Log.w(TAG, "WINMODES_SESSION_FALLBACK still", first);
                try {
                    createCaptureSession(true, null, null, null, false, LUMIA_SESSION_DEFAULT, true);
                } catch (CameraControllerException second) {
                    Log.w(TAG, "WINMODES_SESSION_FALLBACK full", second);
                    error.onError();
                    return;
                }
            }
        }

        boolean call_takePictureAfterPrecapture = false;
        boolean call_runFakePrecapture = false;
        boolean call_runPrecapture = false;

        boolean rejectOwnedStill = false;
        captureAdmission: synchronized( background_camera_lock ) {
            if (strictFreshRawOwner != null && primaryIdentity == strictFreshRawOwner) {
                Log.w(TAG, "exact primary still has not reached its terminal");
                rejectOwnedStill = true;
                break captureAdmission;
            }
            if( !hasCaptureSession() ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "no camera or capture session");
                error.onError();
                return;
            }
            if (zslHistory != null && zslTime == 0) zslPress(0);
            isolationFreshReserved = isolationFresh && isolationJpeg == imageReader
                    && isolationRaw == imageReaderRaw && !isolationRawHeld();
            isolationFresh = false;
            freshIsolationCapture = null; strictFreshRawOwner = null;
            cancelPrimaryIdentity();
            primaryIdentity = null;
            this.picture_cb = picture;
            this.jpeg_todo = true;
            this.raw_todo = imageReaderRaw != null;
            this.done_all_captures = false;
            this.take_picture_error_cb = error;
            lumiaPrecapture = null;
            lumiaPrecaptureStart = null;
            dropLumiaSettleWait();
            lumiaFreshFlashStill = false;
            if (lumia_capture_plan != null) resetLumiaBracket();
            lumia_skip_auto_flash = false;
            lumia_fnf_capture = -1;
            lumia_order_fnf = "talkman".equals(Build.DEVICE) && "0".equals(cameraIdS)
                    && !previewIsVideoMode && !use_fake_precapture_mode
                    && LumiaWindowsArc.flag("persist.debug.lumia.fnf_order");
            // Lumia Dynamic Flash: ambient (no-flash) AE of the preview before any pre-flash
            lumia_ambient_exposure = capture_result_has_exposure_time ? capture_result_exposure_time : -1;
            lumia_ambient_iso = capture_result_has_iso ? capture_result_iso : -1;
            lumia_ambient_frame = capture_result_has_frame_duration ? capture_result_frame_duration : -1;
            this.fake_precapture_torch_performed = false; // just in case still on?
            if( sessionType == SessionType.SESSIONTYPE_NORMAL && !ready_for_capture ) {
                if( MyDebug.LOG )
                    Log.e(TAG, "takePicture: not ready for capture!");
                //throw new RuntimeException(); // debugging
            }

            {
                if( MyDebug.LOG ) {
                    Log.d(TAG, "current flash value: " + camera_settings.flash_value);
                    Log.d(TAG, "use_fake_precapture_mode: " + use_fake_precapture_mode);
                }
                if( sessionType == SessionType.SESSIONTYPE_EXTENSION ) {
                    // precapture not supported for extensions
                    call_takePictureAfterPrecapture = true;
                }
                else if( camera_settings.flash_value.equals("flash_off") || camera_settings.flash_value.equals("flash_torch") || camera_settings.flash_value.equals("flash_frontscreen_torch") ) {
                    // Don't need precapture if flash off or torch
                    call_takePictureAfterPrecapture = true;
                }
                else if( use_fake_precapture_mode ) {
                    // fake flash auto/on mode
                    // fake precapture works by turning on torch (or using a "front screen flash"), so we can't use the camera's own decision for flash auto
                    // instead we check the current ISO value
                    boolean auto_flash = camera_settings.flash_value.equals("flash_auto") || camera_settings.flash_value.equals("flash_frontscreen_auto");
                    Integer flash_mode = previewBuilder.get(CaptureRequest.FLASH_MODE);
                    if( MyDebug.LOG )
                        Log.d(TAG, "flash_mode: " + flash_mode);
                    if( auto_flash && !fireAutoFlash() ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "fake precapture flash auto: seems bright enough to not need flash");
                        call_takePictureAfterPrecapture = true;
                    }
                    else if( flash_mode != null && flash_mode == CameraMetadata.FLASH_MODE_TORCH ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "fake precapture flash: torch already on (presumably from autofocus)");
                        // On some devices (e.g., OnePlus 3T), if we've already turned on torch for an autofocus immediately before
                        // taking the photo, ae convergence may have already occurred - so if we called runFakePrecapture(), we'd just get
                        // stuck waiting for CONTROL_AE_STATE_SEARCHING which will never happen, until we hit the timeout - it works,
                        // but it means taking photos is slower as we have to wait until the timeout
                        // Instead we assume that ae scanning has already started, so go straight to STATE_WAITING_FAKE_PRECAPTURE_DONE,
                        // which means wait until we're no longer CONTROL_AE_STATE_SEARCHING.
                        // (Note, we don't want to go straight to takePictureAfterPrecapture(), as it might be that ae scanning is still
                        // taking place.)
                        // An alternative solution would be to switch torch off and back on again to cause ae scanning to start - but
                        // at worst this is tricky to get working, and at best, taking photos would be slower.
                        fake_precapture_torch_performed = true; // so we know to fire the torch when capturing
                        test_fake_flash_precapture++; // for testing, should treat this same as if we did do the precapture
                        state = STATE_WAITING_FAKE_PRECAPTURE_DONE;
                        precapture_state_change_time_ms = System.currentTimeMillis();
                    }
                    else {
                        call_runFakePrecapture = true;
                    }
                }
                else {
                    // standard flash, flash auto or on
                    // note that we don't call needsFlash() (or use is_flash_required) - as if ae state is neither CONVERGED nor FLASH_REQUIRED, we err on the side
                    // of caution and don't skip the precapture
                    //boolean needs_flash = capture_result_ae != null && capture_result_ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED;
                    boolean needs_flash = capture_result_ae != null && capture_result_ae != CaptureResult.CONTROL_AE_STATE_CONVERGED;
                    if (windowsFastStill && "flash_auto".equals(camera_settings.flash_value))
                        needs_flash = !recentFastAutoConvergence();
                    if( lumia_af_flash_suppressed )
                        needs_flash = true; // AE ran without the flash mode during AF; its state says nothing about flash
                    if( camera_settings.flash_value.equals("flash_auto") && !needs_flash ) {
                        // if we call precapture anyway, flash wouldn't fire - but we tend to have a pause
                        // so skipping the precapture if flash isn't going to fire makes this faster
                        if( MyDebug.LOG )
                            Log.d(TAG, "flash auto, but we don't need flash");
                        lumia_skip_auto_flash = true;
                        call_takePictureAfterPrecapture = true;
                    }
                    else {
                        call_runPrecapture = true;
                    }
                }
            }

            /*camera_settings.setupBuilder(previewBuilder, false);
            previewBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START);
            state = STATE_WAITING_AUTOFOCUS;
            precapture_started = -1;
            //capture();
            setRepeatingRequest();*/
        }

        if (rejectOwnedStill) {
            error.onError();
            return;
        }

        // important to call functions outside of locks, so that they can in turn call callbacks without a lock
        LumiaWindowsArc.mark(call_takePictureAfterPrecapture ? "ae_decision_skip" :
                call_runFakePrecapture ? "ae_decision_fake" : "ae_decision_run");
        if( call_takePictureAfterPrecapture ) {
            takePictureAfterPrecapture();
        }
        else if( call_runFakePrecapture ) {
            runFakePrecapture();
        }
        else if( call_runPrecapture ) {
            startLumiaPrecapture(false);
        }
        if( MyDebug.LOG ) {
            Log.d(TAG, "takePicture() took: " + (System.currentTimeMillis() - debug_time));
        }
    }

    @Override
    public void setDisplayOrientation(int degrees) {
        // for CameraController2, the preview display orientation is handled via the TextureView's transform
        if( MyDebug.LOG )
            Log.d(TAG, "setDisplayOrientation not supported by this API");
        throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
    }

    @Override
    public int getDisplayOrientation() {
        if( MyDebug.LOG )
            Log.d(TAG, "getDisplayOrientation not supported by this API");
        throw new RuntimeException(); // throw as RuntimeException, as this is a programming error
    }

    @Override
    public int getCameraOrientation() {
        // cached for performance, as this method is frequently called from Preview.onOrientationChanged
        return characteristics_sensor_orientation;
    }

    @Override
    public Facing getFacing() {
        // cached for performance, as this method is frequently called from Preview.onOrientationChanged
        return characteristics_facing;
    }

    @Override
    public void unlock() {
        // do nothing at this stage
    }

    @Override
    public void initVideoRecorderPrePrepare(MediaRecorder video_recorder) {
        // if we change where we play the START_VIDEO_RECORDING sound, make sure it can't be heard in resultant video
        BLOCK_FOR_EXTENSIONS(); // not supported for extension sessions
        playSound(MediaActionSound.START_VIDEO_RECORDING);
    }

    @Override
    public void initVideoRecorderPostPrepare(MediaRecorder video_recorder, boolean want_photo_video_recording) throws CameraControllerException {
        if( MyDebug.LOG )
            Log.d(TAG, "initVideoRecorderPostPrepare");
        if( camera == null ) {
            Log.e(TAG, "no camera");
            throw new CameraControllerException();
        }
        BLOCK_FOR_EXTENSIONS(); // not supported for extension sessions
        try {
            if( MyDebug.LOG )
                Log.d(TAG, "obtain video_recorder surface");
            previewBuilder = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
            if( MyDebug.LOG )
                Log.d(TAG, "done");
            previewIsVideoMode = true;
            previewBuilder.set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_VIDEO_RECORD);
            camera_settings.setupBuilder(previewBuilder, false);
            /*if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ) {
                previewBuilder.set(CaptureRequest.CONTROL_AUTOFRAMING, CaptureRequest.CONTROL_AUTOFRAMING_ON); // test
            }*/
            createCaptureSession(true, null, null, video_recorder, want_photo_video_recording);
        }
        catch(CameraAccessException e) {
            MyDebug.logStackTrace(TAG, "failed to create capture request for video", e);
            throw new CameraControllerException();
        }
    }

    boolean getPreviewIsVideoMode() {
        return this.previewIsVideoMode;
    }

    @Override
    public void reconnect(boolean restart_preview) throws CameraControllerException {
        if( MyDebug.LOG )
            Log.d(TAG, "reconnect");
        // if we change where we play the STOP_VIDEO_RECORDING sound, make sure it can't be heard in resultant video
        playSound(MediaActionSound.STOP_VIDEO_RECORDING);
        if( restart_preview ) {
            // important to only call createPreviewRequest() it we're also going to close and reopen the capture session -
            // otherwise we end up in a state where the capture session is still running, but previewBuilder has no target surfaces
            createPreviewRequest();
            createCaptureSession(true, null, null, null, false);
            /*if( MyDebug.LOG )
                Log.d(TAG, "add preview surface to previewBuilder");
            Surface surface = getPreviewSurface();
            previewBuilder.addTarget(surface);*/
            //setRepeatingRequest();
        }
    }

    @Override
    public String getParametersString() {
        return null;
    }

    @Override
    public boolean captureResultIsAEScanning() {
        return capture_result_is_ae_scanning;
    }

    @Override
    public boolean needsFlash() {
        //boolean needs_flash = capture_result_ae != null && capture_result_ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED;
        //return needs_flash;
        return is_flash_required;
    }

    @Override
    public boolean needsFrontScreenFlash() {
        return camera_settings.flash_value.equals("flash_frontscreen_on") ||
                ( camera_settings.flash_value.equals("flash_frontscreen_auto") && fireAutoFlashFrontScreen() );
    }

    @Override
    public boolean captureResultHasWhiteBalanceTemperature() {
        return capture_result_has_white_balance_rggb;
    }

    @Override
    public int captureResultWhiteBalanceTemperature() {
        // for performance reasons, we don't convert from rggb to temperature in every frame, rather only when requested
        return convertRggbVectorToTemperature(capture_result_white_balance_rggb);
    }

    @Override
    public boolean captureResultHasIso() {
        return capture_result_has_iso;
    }

    @Override
    public int captureResultIso() {
        return capture_result_iso;
    }
    
    @Override
    public boolean captureResultHasExposureTime() {
        return capture_result_has_exposure_time;
    }

    @Override
    public long captureResultExposureTime() {
        return capture_result_exposure_time;
    }

    @Override
    public boolean captureResultHasFrameDuration() {
        return capture_result_has_frame_duration;
    }

    @Override
    public long captureResultFrameDuration() {
        return capture_result_frame_duration;
    }

    @Override
    public boolean captureResultHasFocusDistance() {
        return capture_result_has_focus_distance;
    }

    @Override
    public float captureResultFocusDistance() {
        return capture_result_focus_distance;
    }

    @Override
    public boolean captureResultHasAperture() {
        return capture_result_has_aperture;
    }

    @Override
    public float captureResultAperture() {
        return capture_result_aperture;
    }

    /*
    @Override
    public boolean captureResultHasFocusDistance() {
        return capture_result_has_focus_distance;
    }

    @Override
    public float captureResultFocusDistanceMin() {
        return capture_result_focus_distance_min;
    }

    @Override
    public float captureResultFocusDistanceMax() {
        return capture_result_focus_distance_max;
    }
    */

    private final CameraExtensionSession.ExtensionCaptureCallback previewExtensionCaptureCallback;

    @RequiresApi(api = Build.VERSION_CODES.S)
    private class MyExtensionCaptureCallback extends CameraExtensionSession.ExtensionCaptureCallback {

        @Override
        public void onCaptureStarted(@NonNull CameraExtensionSession session,
                                     @NonNull CaptureRequest request, long timestamp) {
            /*if( MyDebug.LOG )
                Log.d(TAG, "onCaptureStarted");*/
            if( MyDebug.LOG ) {
                if( previewCaptureCallback.getRequestTagType(request) == RequestTagType.CAPTURE ) {
                    Log.d(TAG, "onCaptureStarted: capture");
                }
                else if( previewCaptureCallback.getRequestTagType(request) == RequestTagType.CAPTURE_BURST_IN_PROGRESS ) {
                    Log.d(TAG, "onCaptureStarted: capture burst in progress");
                }
            }

            // for previewCaptureCallback, we set has_received_frame in onCaptureCompleted(), but
            // that method doesn't exist for ExtensionCaptureCallback, and the other methods such as
            // onCaptureSequenceCompleted aren't called for the preview captures;
            // onCaptureResultAvailable meanwhile is only called if
            // CameraExtensionCharacteristics.getAvailableCaptureResultKeys() returns a non-empty
            // list
            if( !has_received_frame ) {
                has_received_frame = true;
                if( MyDebug.LOG )
                    Log.d(TAG, "has_received_frame now set to true");
            }

            super.onCaptureStarted(session, request, timestamp);
        }

        @Override
        public void onCaptureProcessStarted(@NonNull CameraExtensionSession session,
                                            @NonNull CaptureRequest request) {
            super.onCaptureProcessStarted(session, request);
        }

        @Override
        public void onCaptureFailed(@NonNull CameraExtensionSession session,
                                    @NonNull CaptureRequest request) {
            if( MyDebug.LOG ) {
                Log.e(TAG, "onCaptureFailed");
            }
            super.onCaptureFailed(session, request);
        }

        @Override
        public void onCaptureSequenceCompleted(@NonNull CameraExtensionSession session,
                                               int sequenceId) {
            if( MyDebug.LOG ) {
                Log.d(TAG, "onCaptureSequenceCompleted");
                Log.d(TAG, "sequenceId: " + sequenceId);
            }

            // since we don't receive the request, we can't check for a request tag type of
            // RequestTagType.CAPTURE - but this method should only be called for photo captures
            // anyway
            test_capture_results++;
            modified_from_camera_settings = false;

            previewCaptureCallback.callCheckImagesCompleted();

            super.onCaptureSequenceCompleted(session, sequenceId);
        }

        @Override
        public void onCaptureSequenceAborted(@NonNull CameraExtensionSession session,
                                             int sequenceId) {
            if( MyDebug.LOG ) {
                Log.d(TAG, "onCaptureSequenceAborted");
                Log.d(TAG, "sequenceId: " + sequenceId);
            }
            super.onCaptureSequenceAborted(session, sequenceId);
        }

        @Override
        public void onCaptureResultAvailable(@NonNull CameraExtensionSession session, @NonNull CaptureRequest request, @NonNull TotalCaptureResult result) {
            /*if( MyDebug.LOG ) {
                if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE ) {
                    Integer strength = request.get(CaptureRequest.EXTENSION_STRENGTH);
                    if( strength != null ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "EXTENSION_STRENGTH: " + strength);
                    }
                    else {
                        if( MyDebug.LOG )
                            Log.d(TAG, "EXTENSION_STRENGTH is null ");
                    }
                }
            }*/
            previewCaptureCallback.updateCachedCaptureResult(result);
        }

        @Override
        public void onCaptureProcessProgressed(@NonNull CameraExtensionSession session,
                                               @NonNull CaptureRequest request, @IntRange(from = 0, to = 100) int progress) {
            if( MyDebug.LOG )
                Log.d(TAG, "onCaptureProcessProgressed: " + progress);

            final Activity activity = (Activity)context;
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if( MyDebug.LOG )
                        Log.d(TAG, "onCaptureProcessProgressed UI thread: " + progress);
                    if( picture_cb != null ) {
                        picture_cb.onExtensionProgress(progress);
                    }
                }
            });
        }
    }

    private final MyCaptureCallback previewCaptureCallback = new MyCaptureCallback();

    private class MyCaptureCallback extends CameraCaptureSession.CaptureCallback {
        private long last_process_frame_number = 0;
        private int last_af_state = -1;

        private RequestTagType getRequestTagType(@NonNull CaptureRequest request) {
            Object tag = request.getTag();
            if( tag == null )
                return null;
            RequestTagObject requestTag = (RequestTagObject)tag;
            return requestTag.getType();
        }

        @Override
        public void onCaptureBufferLost(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, @NonNull Surface target, long frameNumber) {
            synchronized (background_camera_lock) {
                if (primaryIdentity != null && primaryIdentity.request(session, request))
                    cancelPrimaryIdentity();
                if (exactBracket != null && exactBracket.request(session, request))
                    LumiaWindowsArc.rejectExactBracket(exactBracket);
            }
            if( MyDebug.LOG )
                Log.d(TAG, "onCaptureBufferLost: " + frameNumber);
            super.onCaptureBufferLost(session, request, target, frameNumber);
        }

        @Override
        public void onCaptureFailed(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, @NonNull CaptureFailure failure) {
            synchronized (background_camera_lock) {
                if (primaryIdentity != null && primaryIdentity.request(session, request))
                    cancelPrimaryIdentity();
                if (exactBracket != null && exactBracket.request(session, request))
                    LumiaWindowsArc.rejectExactBracket(exactBracket);
            }
            if (lumiaNrExposureTrace != null) {
                synchronized (background_camera_lock) {
                    LumiaNrExposureTrace trace = lumiaNrExposureTrace;
                    if (trace != null && trace.session == session && trace.sequence == failure.getSequenceId())
                        lumiaNrExposureTrace = null;
                }
            }
            if (lumiaFlashTrace && request == lumiaPrecaptureStart) {
                Log.w(TAG, "LUMIA_FLASH_START_FAILED frame=" + failure.getFrameNumber()
                        + " reason=" + failure.getReason() + " seq=" + failure.getSequenceId());
            }
            if( MyDebug.LOG ) {
                Log.e(TAG, "onCaptureFailed: " + failure);
                Log.d(TAG, "reason: " + failure.getReason());
                Log.d(TAG, "was image captured?: " + failure.wasImageCaptured());
                Log.d(TAG, "sequenceId: " + failure.getSequenceId());
            }
            super.onCaptureFailed(session, request, failure); // API docs say this does nothing, but call it just to be safe
        }

        @Override
        public void onCaptureSequenceAborted(@NonNull CameraCaptureSession session, int sequenceId) {
            synchronized (background_camera_lock) {
                if (primaryIdentity != null && primaryIdentity.sequence(session, sequenceId))
                    cancelPrimaryIdentity();
                if (exactBracket != null && exactBracket.sequence(session, sequenceId))
                    LumiaWindowsArc.rejectExactBracket(exactBracket);
            }
            if (lumiaNrExposureTrace != null) {
                synchronized (background_camera_lock) {
                    LumiaNrExposureTrace trace = lumiaNrExposureTrace;
                    if (trace != null && trace.session == session && trace.sequence == sequenceId)
                        lumiaNrExposureTrace = null;
                }
            }
            if( MyDebug.LOG ) {
                Log.d(TAG, "onCaptureSequenceAborted");
                Log.d(TAG, "sequenceId: " + sequenceId);
            }
            super.onCaptureSequenceAborted(session, sequenceId); // API docs say this does nothing, but call it just to be safe
        }

        @Override
        public void onCaptureSequenceCompleted(@NonNull CameraCaptureSession session, int sequenceId, long frameNumber) {
            if( MyDebug.LOG ) {
                Log.d(TAG, "onCaptureSequenceCompleted");
                Log.d(TAG, "sequenceId: " + sequenceId);
                Log.d(TAG, "frameNumber: " + frameNumber);
            }
            super.onCaptureSequenceCompleted(session, sequenceId, frameNumber); // API docs say this does nothing, but call it just to be safe
        }

        @Override
        public void onCaptureStarted(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, long timestamp, long frameNumber) {
            if( MyDebug.LOG ) {
                if( getRequestTagType(request) == RequestTagType.CAPTURE ) {
                    Log.d(TAG, "onCaptureStarted: capture");
                    Log.d(TAG, "frameNumber: " + frameNumber);
                    Log.d(TAG, "exposure time: " + request.get(CaptureRequest.SENSOR_EXPOSURE_TIME));
                }
                else if( getRequestTagType(request) == RequestTagType.CAPTURE_BURST_IN_PROGRESS ) {
                    Log.d(TAG, "onCaptureStarted: capture burst in progress");
                    Log.d(TAG, "frameNumber: " + frameNumber);
                    Log.d(TAG, "exposure time: " + request.get(CaptureRequest.SENSOR_EXPOSURE_TIME));
                }
            }
            // n.b., we don't play the shutter sound here for RequestTagType.CAPTURE, as it typically sounds "too late"
            // (if ever we changed this, would also need to fix for burst, where we only set the RequestTagType.CAPTURE for the last image)
            super.onCaptureStarted(session, request, timestamp, frameNumber);
        }

        @Override
        public void onCaptureProgressed(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, @NonNull CaptureResult partialResult) {
            /*if( MyDebug.LOG )
                Log.d(TAG, "onCaptureProgressed");*/
            //process(request, partialResult);
            // Note that we shouldn't try to process partial results - or if in future we decide to, remember that it's documented that
            // not all results may be available. E.g., OnePlus 3T on Android 7 (OxygenOS 4.0.2) reports null for AF_STATE from this method.
            // We'd also need to fix up the discarding of old frames in process(), as we probably don't want to be discarding the
            // complete results from onCaptureCompleted()!
            super.onCaptureProgressed(session, request, partialResult); // API docs say this does nothing, but call it just to be safe (as with Google Camera)
        }

        @Override
        public void onCaptureCompleted(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, @NonNull TotalCaptureResult result) {
            // Receipt time must precede any trace/synchronization work.
            final long coherentReceiptNs = coherentExposureOverlay ? SystemClock.elapsedRealtimeNanos() : 0L;
            final net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact;
            synchronized (background_camera_lock) {
                if (isolationSessionFenced && (session != captureSession
                        || pendingPrimaryRefresh != null && session == pendingPrimaryRefresh.oldSession
                        || pendingPrimaryTimeout != null && session == pendingPrimaryTimeout.session)) return;
                Object tag = request.getTag();
                if (tag instanceof RequestTagObject && ((RequestTagObject) tag).managedPrimary) {
                    exact = primaryIdentity;
                    if (!currentPrimaryOwner(exact) || captureSession != session
                            || !exact.claimResultDispatch(primaryIdentity, CameraController2.this, session,
                                    imageReader, imageReaderRaw, request, picture_cb, result.getSequenceId()))
                        return;
                    Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
                    exact.result(session, request, result.getSequenceId(), result,
                            timestamp == null ? 0L : timestamp);
                    if (exact.cancelled()) LumiaWindowsArc.cancelExact(exact);
                } else exact = null;
            }
            /*if( MyDebug.LOG )
                Log.d(TAG, "onCaptureCompleted");*/
            if( MyDebug.LOG ) {
                if( getRequestTagType(request) == RequestTagType.CAPTURE ) {
                    Log.d(TAG, "onCaptureCompleted: capture");
                    Log.d(TAG, "sequenceId: " + result.getSequenceId());
                    Log.d(TAG, "frameNumber: " + result.getFrameNumber());
                    Log.d(TAG, "exposure time: " + request.get(CaptureRequest.SENSOR_EXPOSURE_TIME));
                    Log.d(TAG, "frame duration: " + request.get(CaptureRequest.SENSOR_FRAME_DURATION));
                }
                else if( getRequestTagType(request) == RequestTagType.CAPTURE_BURST_IN_PROGRESS ) {
                    Log.d(TAG, "onCaptureCompleted: capture burst in progress");
                    Log.d(TAG, "sequenceId: " + result.getSequenceId());
                    Log.d(TAG, "frameNumber: " + result.getFrameNumber());
                    Log.d(TAG, "exposure time: " + request.get(CaptureRequest.SENSOR_EXPOSURE_TIME));
                    Log.d(TAG, "frame duration: " + request.get(CaptureRequest.SENSOR_FRAME_DURATION));
                }
            }
            if (lumiaNrExposureTrace != null) {
                synchronized (background_camera_lock) {
                    LumiaNrExposureTrace trace = lumiaNrExposureTrace;
                    if (trace != null && trace.session == session && trace.session == captureSession &&
                            trace.sequence >= 0 && result.getSequenceId() == trace.sequence &&
                            (request == trace.request || request == trace.lastRequest)) {
                        Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
                        Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
                        Long exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                        if (trace.pairs.result(timestamp != null ? timestamp : 0L,
                                iso != null ? iso : 0, exposureNs != null ? exposureNs : 0L))
                            logNrExposure(trace);
                        else lumiaNrExposureTrace = null;
                    }
                }
            }
            if (coherentExposureOverlay && request.getTag() == null) {
                synchronized (background_camera_lock) {
                    if (session == captureSession && surface_texture != null &&
                            result.getFrameNumber() > lastCoherentPreviewFrame) {
                        lastCoherentPreviewFrame = result.getFrameNumber();
                        manualSeedPreviewExposure = null;
                        if (isCoherentPreviewExposureEnabled() || isManualExposureSeedEnabled()) {
                            Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
                            Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
                            Long exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                            Integer ae = result.get(CaptureResult.CONTROL_AE_STATE);
                            if (timestamp != null && timestamp > lastCoherentPreviewSensorNs) {
                                lastCoherentPreviewSensorNs = timestamp;
                                coherentPreviewExposure = LumiaPreviewExposure.create(
                                        iso != null ? iso : 0, exposure != null ? exposure : 0L,
                                        timestamp, coherentReceiptNs, coherentPreviewGeneration,
                                        ae != null && ae == CaptureResult.CONTROL_AE_STATE_SEARCHING);
                                // The display may report a manual result, but it must
                                // never be used to seed an Auto->Manual action.
                                if (isManualExposureSeedEnabled() &&
                                        LumiaManualExposureSeed.originatesAuto(
                                                Integer.valueOf(CameraMetadata.CONTROL_AE_MODE_ON).equals(
                                                        request.get(CaptureRequest.CONTROL_AE_MODE)),
                                                Integer.valueOf(CameraMetadata.CONTROL_AE_MODE_ON).equals(
                                                        result.get(CaptureResult.CONTROL_AE_MODE)),
                                                Integer.valueOf(CameraMetadata.FLASH_MODE_OFF).equals(
                                                        request.get(CaptureRequest.FLASH_MODE)),
                                                !camera_settings.has_iso))
                                    manualSeedPreviewExposure = coherentPreviewExposure;
                            } else {
                                coherentPreviewExposure = null;
                            }
                        } else {
                            coherentPreviewExposure = null;
                        }
                    }
                }
            }
            process(request, result);
            processCompleted(session, request, result, exact);
            // The refresh callback waits for an actual new-session ordinary preview result,
            // then returns to Preview's existing focus decision, not directly to capture().
            final PrimaryRefresh readyRefresh;
            synchronized (background_camera_lock) {
                PrimaryRefresh pending = pendingPrimaryRefresh;
                PrimaryRefresh ready = null;
                if (pending != null && pending.configuredSession == session && captureSession == session
                        && !pending.readyPosted && request.getTag() == null) {
                    Integer ae = result.get(CaptureResult.CONTROL_AE_STATE);
                    Integer af = result.get(CaptureResult.CONTROL_AF_STATE);
                    Long timestamp = result.get(CaptureResult.SENSOR_TIMESTAMP);
                    if (net.sourceforge.opencamera.LumiaSessionSetupOwner.readyPreview(timestamp,
                            request.get(CaptureRequest.CONTROL_CAPTURE_INTENT),
                            request.get(CaptureRequest.CONTROL_AE_MODE), request.get(CaptureRequest.FLASH_MODE),
                            ae, af, ready_for_capture)) {
                        pending.previewReady = true;
                        pending.readyPosted = true;
                        ready = pending;
                    }
                }
                readyRefresh = ready;
            }
            if (readyRefresh != null) ((Activity)context).runOnUiThread(() -> maybeFinishPrimaryRefresh(readyRefresh));
            if (zslStandard && request.getTag() == null) sampleZsl(session, result);
            super.onCaptureCompleted(session, request, result); // API docs say this does nothing, but call it just to be safe (as with Google Camera)
        }

        /** Updates cached information regarding the capture result status related to auto-exposure.
         */
        private void updateCachedAECaptureStatus(CaptureResult result) {
            Integer ae_state = result.get(CaptureResult.CONTROL_AE_STATE);
            /*if( MyDebug.LOG ) {
                if( ae_state == null )
                    Log.d(TAG, "CONTROL_AE_STATE is null");
                else if( ae_state == CaptureResult.CONTROL_AE_STATE_INACTIVE )
                    Log.d(TAG, "CONTROL_AE_STATE = CONTROL_AE_STATE_INACTIVE");
                else if( ae_state == CaptureResult.CONTROL_AE_STATE_SEARCHING )
                    Log.d(TAG, "CONTROL_AE_STATE = CONTROL_AE_STATE_SEARCHING");
                else if( ae_state == CaptureResult.CONTROL_AE_STATE_CONVERGED )
                    Log.d(TAG, "CONTROL_AE_STATE = CONTROL_AE_STATE_CONVERGED");
                else if( ae_state == CaptureResult.CONTROL_AE_STATE_LOCKED )
                    Log.d(TAG, "CONTROL_AE_STATE = CONTROL_AE_STATE_LOCKED");
                else if( ae_state == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED )
                    Log.d(TAG, "CONTROL_AE_STATE = CONTROL_AE_STATE_FLASH_REQUIRED");
                else if( ae_state == CaptureResult.CONTROL_AE_STATE_PRECAPTURE )
                    Log.d(TAG, "CONTROL_AE_STATE = CONTROL_AE_STATE_PRECAPTURE");
                else
                    Log.d(TAG, "CONTROL_AE_STATE = " + ae_state);
            }*/
            Integer flash_mode = result.get(CaptureResult.FLASH_MODE);
            /*if( MyDebug.LOG ) {
                if( flash_mode == null )
                    Log.d(TAG, "FLASH_MODE is null");
                else if( flash_mode == CaptureResult.FLASH_MODE_OFF )
                    Log.d(TAG, "FLASH_MODE = FLASH_MODE_OFF");
                else if( flash_mode == CaptureResult.FLASH_MODE_SINGLE )
                    Log.d(TAG, "FLASH_MODE = FLASH_MODE_SINGLE");
                else if( flash_mode == CaptureResult.FLASH_MODE_TORCH )
                    Log.d(TAG, "FLASH_MODE = FLASH_MODE_TORCH");
                else
                    Log.d(TAG, "FLASH_MODE = " + flash_mode);
            }*/

            if( use_fake_precapture_mode && ( fake_precapture_torch_focus_performed || fake_precapture_torch_performed ) && flash_mode != null && flash_mode == CameraMetadata.FLASH_MODE_TORCH ) {
                // don't change ae state while torch is on for fake flash
            }
            else if( ae_state == null ) {
                capture_result_ae = null;
                is_flash_required = false;
            }
            else if( !ae_state.equals(capture_result_ae) ) {
                // need to store this before calling the autofocus callbacks below
                if( MyDebug.LOG )
                    Log.d(TAG, "CONTROL_AE_STATE changed from " + capture_result_ae + " to " + ae_state);
                capture_result_ae = ae_state;
                // capture_result_ae should always be non-null here, as we've already handled ae_state separately
                if( capture_result_ae == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED && !is_flash_required ) {
                    is_flash_required = true;
                    if( MyDebug.LOG )
                        Log.d(TAG, "flash now required");
                }
                else if( capture_result_ae == CaptureResult.CONTROL_AE_STATE_CONVERGED && is_flash_required ) {
                    is_flash_required = false;
                    if( MyDebug.LOG )
                        Log.d(TAG, "flash no longer required");
                }
            }

            if( ae_state != null && ae_state == CaptureResult.CONTROL_AE_STATE_SEARCHING ) {
                /*if( MyDebug.LOG && !capture_result_is_ae_scanning )
                    Log.d(TAG, "ae_state now searching");*/
                capture_result_is_ae_scanning = true;
            }
            else {
                /*if( MyDebug.LOG && capture_result_is_ae_scanning )
                    Log.d(TAG, "ae_state stopped searching");*/
                capture_result_is_ae_scanning = false;
            }
        }

        private void handleStateChange(CaptureRequest request, CaptureResult result) {
            // use Integer instead of int, so can compare to null: Google Play crashes confirmed that this can happen; Google Camera also ignores cases with null af state
            Integer af_state = result.get(CaptureResult.CONTROL_AF_STATE);
            /*if( MyDebug.LOG ) {
                if( af_state == null )
                    Log.d(TAG, "CONTROL_AF_STATE is null");
                else if( af_state == CaptureResult.CONTROL_AF_STATE_INACTIVE )
                    Log.d(TAG, "CONTROL_AF_STATE = CONTROL_AF_STATE_INACTIVE");
                else if( af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN )
                    Log.d(TAG, "CONTROL_AF_STATE = CONTROL_AF_STATE_PASSIVE_SCAN");
                else if( af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED )
                    Log.d(TAG, "CONTROL_AF_STATE = CONTROL_AF_STATE_PASSIVE_FOCUSED");
                else if( af_state == CaptureResult.CONTROL_AF_STATE_ACTIVE_SCAN )
                    Log.d(TAG, "CONTROL_AF_STATE = CONTROL_AF_STATE_ACTIVE_SCAN");
                else if( af_state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED )
                    Log.d(TAG, "CONTROL_AF_STATE = CONTROL_AF_STATE_FOCUSED_LOCKED");
                else if( af_state == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED )
                    Log.d(TAG, "CONTROL_AF_STATE = CONTROL_AF_STATE_NOT_FOCUSED_LOCKED");
                else if( af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED )
                    Log.d(TAG, "CONTROL_AF_STATE = CONTROL_AF_STATE_PASSIVE_UNFOCUSED");
                else
                    Log.d(TAG, "CONTROL_AF_STATE = " + af_state);
            }*/
            // CONTROL_AE_STATE can be null on some devices, so as with af_state, use Integer
            Integer ae_state = result.get(CaptureResult.CONTROL_AE_STATE);
            /*Integer awb_state = result.get(CaptureResult.CONTROL_AWB_STATE);
            if( MyDebug.LOG ) {
                if( awb_state == null )
                    Log.d(TAG, "CONTROL_AWB_STATE is null");
                else if( awb_state == CaptureResult.CONTROL_AWB_STATE_INACTIVE )
                    Log.d(TAG, "CONTROL_AWB_STATE = CONTROL_AWB_STATE_INACTIVE");
                else if( awb_state == CaptureResult.CONTROL_AWB_STATE_SEARCHING )
                    Log.d(TAG, "CONTROL_AWB_STATE = CONTROL_AWB_STATE_SEARCHING");
                else if( awb_state == CaptureResult.CONTROL_AWB_STATE_CONVERGED )
                    Log.d(TAG, "CONTROL_AWB_STATE = CONTROL_AWB_STATE_CONVERGED");
                else if( awb_state == CaptureResult.CONTROL_AWB_STATE_LOCKED )
                    Log.d(TAG, "CONTROL_AWB_STATE = CONTROL_AWB_STATE_LOCKED");
                else
                    Log.d(TAG, "CONTROL_AWB_STATE = " + awb_state);
            }*/

            /* Lumia: with the flash enabled the native AEC runs an LED-assisted AF scan (4-5 s in
             * the dark at 15 fps) and drops any precapture trigger sent during it; let that AF
             * finish before the precapture so the pre-flash runs. */
            boolean lumia_flash_af = lumiaFlashAf();
            lumiaFlashSettle.add(result.getFrameNumber(), result.get(CaptureResult.CONTROL_AE_MODE),
                    ae_state, result.get(CaptureResult.FLASH_STATE));
            final LumiaSettleWait settleWait = lumiaSettleWait;
            if (settleWait != null) {
                final CaptureRequest.Builder preview = previewBuilder;
                Integer flashMode = preview == null ? null : preview.get(CaptureRequest.CONTROL_AE_MODE);
                // posted, so that the cached exposure is the one of this result
                if (flashMode != null && lumiaFlashSettle.isSettled(flashMode))
                    handler.post(() -> finishLumiaSettle(settleWait, true));
            }
            if( af_state != null ) lumiaLastAfState = af_state;
            long lumia_af_timeout = lumiaAfTimeoutMs > 0 ? lumiaAfTimeoutMs
                    : lumia_flash_af || lumiaLongAf ? lumia_flash_autofocus_timeout_c : autofocus_timeout_c;
            boolean autofocus_timeout = autofocus_time_ms != -1 && System.currentTimeMillis() > autofocus_time_ms + lumia_af_timeout;
            if( MyDebug.LOG && autofocus_timeout )
                Log.d(TAG, "autofocus timeout!");
            boolean wait_for_af = af_state != null && af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN && !autofocus_timeout;
            long shutter_wait_ns = lumiaShutterWaitNs;
            // lumiaAfTimeoutMs > 0: the W13 assure-focus sweep has its own limit, don't override it
            if( shutter_wait_ns != 0 && autofocus_cb != null && lumiaAfTimeoutMs == 0 )
                wait_for_af = LumiaShutterWait.shouldWait(af_state, (System.nanoTime()-shutter_wait_ns)/1000000,
                        lumia_flash_af || lumiaLongAf ? lumia_flash_autofocus_timeout_c : 0);
            if( wait_for_af ) {
                /*if( MyDebug.LOG )
                    Log.d(TAG, "not ready for capture: " + af_state);*/
                ready_for_capture = false;
            }
            else {
                /*if( MyDebug.LOG )
                    Log.d(TAG, "ready for capture: " + af_state);*/
                ready_for_capture = true;
                if( autofocus_cb != null && (!do_af_trigger_for_continuous || use_fake_precapture_mode) && focusIsContinuous() ) {
                    Integer focus_mode = previewBuilder.get(CaptureRequest.CONTROL_AF_MODE);
                    // W13: a partial result without an AF state must not end the assure-focus wait
                    if( focus_mode != null && focus_mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE
                            && !(lumiaAfTimeoutMs > 0 && af_state == null && !autofocus_timeout) ) {
                        if( MyDebug.LOG )
                            Log.d(TAG, "call autofocus callback, as continuous mode and not focusing: " + af_state);
                        // need to check af_state != null, I received Google Play crash in 1.33 where it was null
                        boolean focus_success = af_state != null && ( af_state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED || af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED );
                        if( MyDebug.LOG ) {
                            if( focus_success )
                                Log.d(TAG, "autofocus success");
                            else
                                Log.d(TAG, "autofocus failed");
                            if( af_state == null )
                                Log.e(TAG, "continuous focus mode but af_state is null");
                            else
                                Log.d(TAG, "af_state: " + af_state);
                        }
                        if( af_state == null ) {
                            test_af_state_null_focus++;
                        }
                        AutoFocusCallback cb = takeAutofocusCallback(af_state, false);
                        if( cb != null )
                            cb.onAutoFocus(focus_success);
                    }
                }
            }

            /*if( MyDebug.LOG ) {
                if( autofocus_cb == null ) {
                    if( af_state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED )
                        Log.d(TAG, "processAF: autofocus success but no callback set");
                    else if( af_state == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED )
                        Log.d(TAG, "processAF: autofocus failed but no callback set");
                }
            }*/

            if( fake_precapture_turn_on_torch_id != null && fake_precapture_turn_on_torch_id == request ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "torch turned on for fake precapture");
                fake_precapture_turn_on_torch_id = null;
            }

            if( state == STATE_NORMAL ) {
                // do nothing
            }
            else if( state == STATE_WAITING_AUTOFOCUS ) {
                if( af_state == null ) {
                    // autofocus shouldn't really be requested if af not available, but still allow this rather than getting stuck waiting for autofocus to complete
                    if( MyDebug.LOG )
                        Log.e(TAG, "waiting for autofocus but af_state is null");
                    test_af_state_null_focus++;
                    if( lumia_af_torch_only ) {
                        lumia_af_torch_only = false;
                        camera_settings.setupBuilder(previewBuilder, false);
                        try { setRepeatingRequest(); } catch(CameraAccessException | IllegalStateException e) { MyDebug.logStackTrace(TAG, "failed to turn off the focus light", e); }
                    }
                    state = STATE_NORMAL;
                    precapture_state_change_time_ms = -1;
                    AutoFocusCallback cb = takeAutofocusCallback(af_state, false);
                    if( cb != null )
                        cb.onAutoFocus(false);
                }
                else if( af_state != last_af_state || autofocus_timeout ) {
                    // check for autofocus completing
                    if( autofocus_timeout || af_state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED || af_state == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED /*||
                            af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED || af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED*/
                    ) {
                        boolean focus_success = af_state == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED || af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED;
                        if( MyDebug.LOG ) {
                            if( focus_success )
                                Log.d(TAG, "onCaptureCompleted: autofocus success");
                            else
                                Log.d(TAG, "onCaptureCompleted: autofocus failed");
                            Log.d(TAG, "af_state: " + af_state);
                        }
                        state = STATE_NORMAL;
                        precapture_state_change_time_ms = -1;
                        if( use_fake_precapture_mode && fake_precapture_torch_focus_performed ) {
                            fake_precapture_torch_focus_performed = false;
                            if( !capture_follows_autofocus_hint ) {
                                // If we're going to be taking a photo immediately after the autofocus, it's better for the fake flash
                                // mode to leave the torch on. If we don't do this, one of the following issues can happen:
                                // - On OnePlus 3T, the torch doesn't get turned off, but because we've switched off the torch flag
                                //   in previewBuilder, we go ahead with the precapture routine instead of
                                if( MyDebug.LOG )
                                    Log.d(TAG, "turn off torch after focus (fake precapture code)");

                                // same hack as in setFlashValue() - for fake precapture we need to turn off the torch mode that was set, but
                                // at least on Nexus 6, we need to turn to flash_off to turn off the torch!
                                String saved_flash_value = camera_settings.flash_value;
                                camera_settings.flash_value = "flash_off";
                                camera_settings.setAEMode(previewBuilder, false);
                                try {
                                    capture();
                                }
                                catch(CameraAccessException e) {
                                    MyDebug.logStackTrace(TAG, "failed to do capture to turn off torch after autofocus", e);
                                }

                                // now set the actual (should be flash auto or flash on) mode
                                camera_settings.flash_value = saved_flash_value;
                                camera_settings.setAEMode(previewBuilder, false);
                                try {
                                    setRepeatingRequest();
                                }
                                catch(CameraAccessException e) {
                                    MyDebug.logStackTrace(TAG, "failed to set repeating request to turn off torch after autofocus", e);
                                }
                            }
                            else {
                                if( MyDebug.LOG )
                                    Log.d(TAG, "torch was enabled for autofocus, leave it on for capture (fake precapture code)");
                            }
                        }
                        if( lumia_af_torch_only ) {
                            // R20 focus light "auto": the LED was only for the AF scan - back to flash off
                            lumia_af_torch_only = false;
                            camera_settings.setupBuilder(previewBuilder, false);
                            try {
                                capture();
                                setRepeatingRequest();
                            }
                            catch(CameraAccessException | IllegalStateException e) {
                                MyDebug.logStackTrace(TAG, "failed to turn off the focus light", e);
                            }
                        }
                        AutoFocusCallback cb = takeAutofocusCallback(af_state, false);
                        if( cb != null )
                            cb.onAutoFocus(focus_success);
                    }
                }
            }
            else if (state == STATE_WAITING_PRECAPTURE_START && lumiaPrecapture != null) {
                boolean precapture = ae_state != null && ae_state == CaptureResult.CONTROL_AE_STATE_PRECAPTURE;
                boolean ready = ae_state != null && (ae_state == CaptureResult.CONTROL_AE_STATE_CONVERGED
                        || ae_state == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED
                        || ae_state == CaptureResult.CONTROL_AE_STATE_LOCKED);
                CaptureRequest startRequest = lumiaPrecaptureStart;
                LumiaPrecapture sequence = lumiaPrecapture;
                if (startRequest == null || sequence == null) return;
                boolean start = request == startRequest;
                Integer flashState = result.get(CaptureResult.FLASH_STATE);
                Integer mode = result.get(CaptureResult.CONTROL_AE_MODE);
                Integer requestedMode = startRequest.get(CaptureRequest.CONTROL_AE_MODE);
                boolean nativeReady = flashState != null && flashState == CaptureResult.FLASH_STATE_READY
                        && mode != null && mode.equals(requestedMode)
                        && (mode == CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                            || ae_state != null && ae_state == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED);
                if (lumiaFlashTrace) {
                    Log.i(TAG, "LUMIA_FLASH_RESULT frame=" + result.getFrameNumber()
                            + " start=" + start + " ae=" + ae_state + " aeMode=" + mode
                            + " flash=" + flashState + " nativeReady=" + nativeReady);
                }
                if (sequence.update(result.getFrameNumber(), start, precapture, ready,
                        nativeReady, SystemClock.elapsedRealtime())) {
                    synchronized (background_camera_lock) {
                        if (lumiaPrecaptureStart != startRequest) return;
                        lumiaPrecapture = null;
                        lumiaPrecaptureStart = null;
                        lumiaFreshFlashStill = true;
                        state = STATE_NORMAL;
                        precapture_state_change_time_ms = -1;
                    }
                    Log.i(TAG, "LUMIA_FLASH_PRECAPTURE_READY frame=" + result.getFrameNumber());
                    takePictureAfterPrecapture();
                } else if (precapture_state_change_time_ms != -1
                        && System.currentTimeMillis() - precapture_state_change_time_ms > lumia_precapture_done_timeout_c) {
                    onLumiaPrecaptureTimeout(startRequest);
                }
            }
            else if( state == STATE_WAITING_PRECAPTURE_START ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "waiting for precapture start...");
                if( MyDebug.LOG ) {
                    if( ae_state != null )
                        Log.d(TAG, "CONTROL_AE_STATE = " + ae_state);
                    else
                        Log.d(TAG, "CONTROL_AE_STATE is null");
                }
                if( ae_state == null || ae_state == CaptureResult.CONTROL_AE_STATE_PRECAPTURE /*|| ae_state == CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED*/ ) {
                    // we have to wait for CONTROL_AE_STATE_PRECAPTURE; if we allow CONTROL_AE_STATE_FLASH_REQUIRED, then on Nexus 6 at least we get poor quality results with flash:
                    // varying levels of brightness, sometimes too bright or too dark, sometimes with blue tinge, sometimes even with green corruption
                    // similarly photos with flash come out too dark on OnePlus 3T
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "precapture started after: " + (System.currentTimeMillis() - precapture_state_change_time_ms));
                    }
                    state = STATE_WAITING_PRECAPTURE_DONE;
                    lumia_precapture_out_frames = 0;
                    precapture_state_change_time_ms = System.currentTimeMillis();
                }
                else if( precapture_state_change_time_ms != -1 && System.currentTimeMillis() - precapture_state_change_time_ms > precapture_start_timeout_c ) {
                    // hack - give up waiting - sometimes we never get a CONTROL_AE_STATE_PRECAPTURE so would end up stuck
                    // always log error, so we can look for it when manually testing with logging disabled
                    Log.e(TAG, "precapture start timeout");
                    count_precapture_timeout++;
                    state = STATE_WAITING_PRECAPTURE_DONE;
                    lumia_precapture_out_frames = 0;
                    precapture_state_change_time_ms = System.currentTimeMillis();
                }
            }
            else if( state == STATE_WAITING_PRECAPTURE_DONE ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "waiting for precapture done...");
                if( MyDebug.LOG ) {
                    if( ae_state != null )
                        Log.d(TAG, "CONTROL_AE_STATE = " + ae_state);
                    else
                        Log.d(TAG, "CONTROL_AE_STATE is null");
                }
                /* Lumia: the AIS AEC port drops out of PRECAPTURE for a single frame right after
                 * the trigger (pre-flash not even started) and only ends it for good once the
                 * flash exposure is computed. Require 3 consecutive frames outside PRECAPTURE. */
                boolean lumia_out = ae_state == null || ae_state != CaptureResult.CONTROL_AE_STATE_PRECAPTURE;
                if( lumia_out && result.getFrameNumber() != lumia_precapture_last_frame ) {
                    lumia_precapture_last_frame = result.getFrameNumber();
                    lumia_precapture_out_frames++;
                }
                else if( !lumia_out )
                    lumia_precapture_out_frames = 0;
                if( lumia_out && lumia_precapture_out_frames >= 3 ) {
                    lumia_precapture_out_frames = 0;
                    Log.i(TAG, "Lumia precapture completed after: " + (System.currentTimeMillis() - precapture_state_change_time_ms) + " ms");
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "precapture completed after: " + (System.currentTimeMillis() - precapture_state_change_time_ms));
                    }
                    state = STATE_NORMAL;
                    precapture_state_change_time_ms = -1;
                    takePictureAfterPrecapture();
                }
                else if( precapture_state_change_time_ms != -1 && System.currentTimeMillis() - precapture_state_change_time_ms > lumia_precapture_done_timeout_c ) {
                    // just in case
                    // always log error, so we can look for it when manually testing with logging disabled
                    Log.e(TAG, "precapture done timeout");
                    count_precapture_timeout++;
                    state = STATE_NORMAL;
                    precapture_state_change_time_ms = -1;
                    takePictureAfterPrecapture();
                }
            }
            else if( state == STATE_WAITING_FAKE_PRECAPTURE_START ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "waiting for fake precapture start...");
                if( MyDebug.LOG ) {
                    if( ae_state != null )
                        Log.d(TAG, "CONTROL_AE_STATE = " + ae_state);
                    else
                        Log.d(TAG, "CONTROL_AE_STATE is null");
                }
                if( fake_precapture_turn_on_torch_id != null ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "still waiting for torch to come on for fake precapture");
                }

                if( fake_precapture_turn_on_torch_id == null && (ae_state == null || ae_state == CaptureResult.CONTROL_AE_STATE_SEARCHING) ) {
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "fake precapture started after: " + (System.currentTimeMillis() - precapture_state_change_time_ms));
                    }
                    state = STATE_WAITING_FAKE_PRECAPTURE_DONE;
                    precapture_state_change_time_ms = System.currentTimeMillis();
                }
                else if( fake_precapture_turn_on_torch_id == null && camera_settings.has_iso && precapture_state_change_time_ms != -1 && System.currentTimeMillis() - precapture_state_change_time_ms > 100 ) {
                    // When using manual ISO, we can't make use of changes to the ae_state - but at the same time, we don't
                    // need ISO/exposure to re-adjust anyway.
                    // If fake_precapture_turn_on_torch_id != null, we still wait for the physical torch to turn on.
                    // But if fake_precapture_turn_on_torch_id==null (i.e., for flash_frontscreen_torch), just wait a short
                    // period to ensure the frontscreen flash has enabled.
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "fake precapture started after: " + (System.currentTimeMillis() - precapture_state_change_time_ms));
                    }
                    state = STATE_WAITING_FAKE_PRECAPTURE_DONE;
                    precapture_state_change_time_ms = System.currentTimeMillis();
                }
                else if( precapture_state_change_time_ms != -1 && System.currentTimeMillis() - precapture_state_change_time_ms > precapture_start_timeout_c ) {
                    // just in case
                    // always log error, so we can look for it when manually testing with logging disabled
                    Log.e(TAG, "fake precapture start timeout");
                    count_precapture_timeout++;
                    state = STATE_WAITING_FAKE_PRECAPTURE_DONE;
                    precapture_state_change_time_ms = System.currentTimeMillis();
                    fake_precapture_turn_on_torch_id = null;
                }
            }
            else if( state == STATE_WAITING_FAKE_PRECAPTURE_DONE ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "waiting for fake precapture done...");
                if( MyDebug.LOG ) {
                    if( ae_state != null )
                        Log.d(TAG, "CONTROL_AE_STATE = " + ae_state);
                    else
                        Log.d(TAG, "CONTROL_AE_STATE is null");
                    Log.d(TAG, "ready_for_capture? " + ready_for_capture);
                }
                // wait for af and ae scanning to end (need to check af too, as in continuous focus mode, a focus may start again after switching torch on for the fake precapture)
                if( ready_for_capture && ( ae_state == null || ae_state != CaptureResult.CONTROL_AE_STATE_SEARCHING)  ) {
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "fake precapture completed after: " + (System.currentTimeMillis() - precapture_state_change_time_ms));
                    }
                    state = STATE_NORMAL;
                    precapture_state_change_time_ms = -1;
                    takePictureAfterPrecapture();
                }
                else if( precapture_state_change_time_ms != -1 && System.currentTimeMillis() - precapture_state_change_time_ms > precapture_done_timeout_c ) {
                    // sometimes camera can take a while to stop ae/af scanning, better to just go ahead and take photo
                    // always log error, so we can look for it when manually testing with logging disabled
                    Log.e(TAG, "fake precapture done timeout");
                    count_precapture_timeout++;
                    state = STATE_NORMAL;
                    precapture_state_change_time_ms = -1;
                    takePictureAfterPrecapture();
                }
            }
        }

        private void handleContinuousFocusMove(CaptureResult result) {
            Integer af_state = result.get(CaptureResult.CONTROL_AF_STATE);
            if( af_state != null && af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN && af_state != last_af_state ) {
                /*if( MyDebug.LOG )
                    Log.d(TAG, "continuous focusing started");*/
                if( continuous_focus_move_callback != null ) {
                    continuous_focus_move_callback.onContinuousFocusMove(true);
                }
            }
            else if( af_state != null && last_af_state == CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN && af_state != last_af_state ) {
                /*if( MyDebug.LOG )
                    Log.d(TAG, "continuous focusing stopped");*/
                if( continuous_focus_move_callback != null ) {
                    continuous_focus_move_callback.onContinuousFocusMove(false);
                }
            }
        }

        /** Processes either a partial or total result.
         */
        private void process(CaptureRequest request, CaptureResult result) {
            /*if( MyDebug.LOG )
            Log.d(TAG, "process, state: " + state);*/
            if( result.getFrameNumber() < last_process_frame_number ) {
                /*if( MyDebug.LOG )
                    Log.d(TAG, "processAF discarded outdated frame " + result.getFrameNumber() + " vs " + last_process_frame_number);*/
                return;
            }
            /*long debug_time = 0;
            if( MyDebug.LOG ) {
                debug_time = System.currentTimeMillis();
            }*/
            last_process_frame_number = result.getFrameNumber();
            lumiaAfState = result.get(CaptureResult.CONTROL_AF_STATE);
            lumiaAfStateNs = System.nanoTime();
            fastFocusedNs = stableForStill(result.get(CaptureResult.CONTROL_AF_STATE),
                    result.get(CaptureResult.CONTROL_AE_STATE), result.get(CaptureResult.CONTROL_AF_MODE),
                    request.get(CaptureRequest.FLASH_MODE), request.get(CaptureRequest.CONTROL_AE_MODE))
                    && Integer.valueOf(CaptureRequest.CONTROL_CAPTURE_INTENT_PREVIEW).equals(
                        request.get(CaptureRequest.CONTROL_CAPTURE_INTENT)) ? System.nanoTime() : 0;

            updateCachedAECaptureStatus(result);

            handleStateChange(request, result);

            lumiaCheckHyperfocal(request, result);

            handleContinuousFocusMove(result);

            lumiaApplyPendingLocks(result);

            Integer af_state = result.get(CaptureResult.CONTROL_AF_STATE);
            if( af_state != null && af_state != last_af_state ) {
                /*if( MyDebug.LOG )
                    Log.d(TAG, "CONTROL_AF_STATE changed from " + last_af_state + " to " + af_state);*/
                last_af_state = af_state;
            }

            /*if( MyDebug.LOG ) {
                Log.d(TAG, "process() took: " + (System.currentTimeMillis() - debug_time));
            }*/
        }

        /** Updates cached information regarding the capture result.
         */
        private void updateCachedCaptureResult(CaptureResult result) {
            if( modified_from_camera_settings ) {
                // don't update capture results!
                // otherwise have problem taking HDR photos twice in a row, the second one will pick up the exposure time as
                // being from the long exposure of the previous HDR/expo burst!
            }
            else if( result.get(CaptureResult.SENSOR_SENSITIVITY) != null ) {
                capture_result_iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
                capture_result_has_iso = capture_result_iso > 0;
                /*if( MyDebug.LOG )
                    Log.d(TAG, "capture_result_iso: " + capture_result_iso);*/
                /*if( camera_settings.has_iso && Math.abs(camera_settings.iso - capture_result_iso) > 10 && previewBuilder != null ) {
                    // ugly hack: problem (on Nexus 6 at least) that when we start recording video (video_recorder.start() call), this often causes the ISO setting to reset to the wrong value!
                    // seems to happen more often with shorter exposure time
                    // seems to happen on other camera apps with Camera2 API too
                    // update: allow some tolerance, as on OnePlus 3T it's normal to have some slight difference between requested and actual
                    // this workaround still means a brief flash with incorrect ISO, but is best we can do for now!
                    // check previewBuilder != null as we have had Google Play crashes from the setRepeatingRequest() call via here
                    // Update 20180326: can no longer reproduce original problem on Nexus 6 (at FullHD or 4K); no evidence of
                    // problems on OnePlus 3T or Nokia 8.
                    // Also note that this code was being activated whenever manual ISO is changed (since we don't immediately
                    // update to the new ISO). At the least, this should be restricted to when recording video, but best to
                    // disable completely now that we don't seem to need it.
                    if( MyDebug.LOG ) {
                        Log.d(TAG, "ISO " + capture_result_iso + " different to requested ISO " + camera_settings.iso);
                        Log.d(TAG, "    requested ISO was: " + request.get(CaptureRequest.SENSOR_SENSITIVITY));
                        Log.d(TAG, "    requested AE mode was: " + request.get(CaptureRequest.CONTROL_AE_MODE));
                    }
                    try {
                        setRepeatingRequest();
                    }
                    catch(CameraAccessException e) {
                        MyDebug.logStackTrace(TAG, "failed to set repeating request after ISO hack", e);
                    }
                }*/
            }
            else {
                capture_result_has_iso = false;
            }

            if( modified_from_camera_settings ) {
                // see note above
            }
            else if( result.get(CaptureResult.SENSOR_EXPOSURE_TIME) != null ) {
                capture_result_has_exposure_time = true;
                capture_result_exposure_time = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);

                // If using manual exposure time longer than max_preview_exposure_time_c, the preview will be fixed to
                // max_preview_exposure_time_c, so we should just use the requested manual exposure time.
                // (This affects the exposure time shown on on-screen preview - whilst showing the preview exposure time
                // isn't necessarily wrong, it tended to confuse people, thinking that manual exposure time wasn't working
                // when set above max_preview_exposure_time_c.)
                // Update: but on some devices (e.g., Galaxy S10e) the reported exposure time can become inaccurate when
                // we set longer preview exposure times (fine at 1/15s, 1/10s, but wrong at 0.2s and 0.3s), possibly this is
                // by design if the preview along supports certain rates(?), but best to fall back to the requested exposure
                // time in manual mode if requested exposure is longer than 1/12s OR the max_preview_exposure_time_c.
                if( camera_settings.has_iso && camera_settings.exposure_time > Math.min(max_preview_exposure_time_c, 1000000000L/12) )
                    capture_result_exposure_time = camera_settings.exposure_time;

                if( capture_result_exposure_time <= 0 ) {
                    // wierd bug seen on Nokia 8
                    capture_result_has_exposure_time = false;
                }
            }
            else {
                capture_result_has_exposure_time = false;
            }

            if( modified_from_camera_settings ) {
                // see note above
            }
            else if( result.get(CaptureResult.SENSOR_FRAME_DURATION) != null ) {
                capture_result_has_frame_duration = true;
                capture_result_frame_duration = result.get(CaptureResult.SENSOR_FRAME_DURATION);
            }
            else {
                capture_result_has_frame_duration = false;
            }
            /*if( MyDebug.LOG ) {
                if( result.get(CaptureResult.SENSOR_EXPOSURE_TIME) != null ) {
                    long capture_result_exposure_time = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
                    Log.d(TAG, "capture_result_exposure_time: " + capture_result_exposure_time);
                }
                if( result.get(CaptureResult.SENSOR_FRAME_DURATION) != null ) {
                    long capture_result_frame_duration = result.get(CaptureResult.SENSOR_FRAME_DURATION);
                    Log.d(TAG, "capture_result_frame_duration: " + capture_result_frame_duration);
                }
            }*/
            /*if( modified_from_camera_settings ) {
                // see note above
            }
            else if( result.get(CaptureResult.LENS_FOCUS_RANGE) != null ) {
                Pair<Float, Float> focus_range = result.get(CaptureResult.LENS_FOCUS_RANGE);
                capture_result_has_focus_distance = true;
                capture_result_focus_distance_min = focus_range.first;
                capture_result_focus_distance_max = focus_range.second;
            }
            else {
                capture_result_has_focus_distance = false;
            }*/

            if( modified_from_camera_settings ) {
                // see note above
            }
            else if( result.get(CaptureResult.LENS_FOCUS_DISTANCE) != null ) {
                capture_result_has_focus_distance = true;
                capture_result_focus_distance = result.get(CaptureResult.LENS_FOCUS_DISTANCE);
                /*if( MyDebug.LOG ) {
                    Log.d(TAG, "capture_result_focus_distance: " + capture_result_focus_distance);
                    if( capture_result_focus_distance > 0.0f ) {
                        float real_focus_distance = 1.0f / capture_result_focus_distance;
                        Log.d(TAG, "real_focus_distance: " + real_focus_distance);
                    }
                }*/
                // ensure within the valid range for manual focus, just in case
                if( capture_result_focus_distance < 0.0f )
                    capture_result_focus_distance = 0.0f;
                else if( capture_result_focus_distance > minimum_focus_distance )
                    capture_result_focus_distance = minimum_focus_distance;
            }
            else {
                capture_result_has_focus_distance = false;
            }

            if( modified_from_camera_settings ) {
                // see note above
            }
            else if( result.get(CaptureResult.LENS_APERTURE) != null ) {
                capture_result_has_aperture = true;
                capture_result_aperture = result.get(CaptureResult.LENS_APERTURE);
                /*if( MyDebug.LOG ) {
                    Log.d(TAG, "capture_result_aperture: " + capture_result_aperture);
                }*/
            }
            else {
                capture_result_has_aperture = false;
            }
            {
                RggbChannelVector vector = result.get(CaptureResult.COLOR_CORRECTION_GAINS);
                if( modified_from_camera_settings ) {
                    // see note above
                }
                else if( vector != null ) {
                    capture_result_has_white_balance_rggb = true;
                    capture_result_white_balance_rggb = vector;
                }
            }

            /*if( MyDebug.LOG ) {
                RggbChannelVector vector = result.get(CaptureResult.COLOR_CORRECTION_GAINS);
                if( vector != null ) {
                    convertRggbVectorToTemperature(vector); // logging will occur in this function
                }
            }*/
        }

        private void handleFaceDetection(CaptureResult result) {
            if( face_detection_listener != null && previewBuilder != null ) {
                Integer face_detect_mode = previewBuilder.get(CaptureRequest.STATISTICS_FACE_DETECT_MODE);
                if( face_detect_mode != null && face_detect_mode != CaptureRequest.STATISTICS_FACE_DETECT_MODE_OFF ) {
                    Rect sensor_rect = getViewableRect();
                    android.hardware.camera2.params.Face [] camera_faces = result.get(CaptureResult.STATISTICS_FACES);
                    if( camera_faces != null ) {
                        if( camera_faces.length == 0 && last_faces_detected == 0 ) {
                            // no point continually calling the callback if 0 faces detected (same behaviour as CameraController1)
                        }
                        else {
                            last_faces_detected = camera_faces.length;
                            CameraController.Face [] faces = new CameraController.Face[camera_faces.length];
                            for(int i=0;i<camera_faces.length;i++) {
                                faces[i] = convertFromCameraFace(sensor_rect, camera_faces[i]);
                            }
                            face_detection_listener.onFaceDetection(faces);
                        }
                        lumiaFace3A(camera_faces, sensor_rect);
                    }
                }
            }
        }

        /** R07: Windows hands the main face (CalculateFaceWeights) to AEC/AWB as FaceRoi. Opt-in until compared on
         *  the phone (persist.debug.lumia.face3a=1); never overrides a touch metering area. */
        private void lumiaFace3A(android.hardware.camera2.params.Face [] camera_faces, Rect frame) {
            if( !lumia_face3a || previewBuilder == null || camera_settings.ae_regions != null )
                return;
            MeteringRectangle region = null;
            if( camera_faces.length > 0 ) {
                int [][] rects = new int[camera_faces.length][];
                for(int i=0;i<camera_faces.length;i++) {
                    Rect b = camera_faces[i].getBounds();
                    rects[i] = new int[]{b.left - frame.left, b.top - frame.top, b.right - frame.left, b.bottom - frame.top};
                }
                int main = lumia_face_weights.mainFace(rects, frame.width(), frame.height());
                Rect b = camera_faces[main].getBounds();
                region = new MeteringRectangle(Math.max(0, b.left), Math.max(0, b.top), Math.max(1, b.width()), Math.max(1, b.height()), MeteringRectangle.METERING_WEIGHT_MAX);
            }
            else
                lumia_face_weights.reset();
            long now = System.currentTimeMillis();
            boolean changed = region == null ? lumia_face_region != null
                    : lumia_face_region == null || Math.abs(region.getX() - lumia_face_region.getX()) + Math.abs(region.getY() - lumia_face_region.getY())
                      + Math.abs(region.getWidth() - lumia_face_region.getWidth()) > frame.width() / 20;
            if( !changed || (region != null && now - lumia_face_region_time < 300) )
                return;
            lumia_face_region = region;
            lumia_face_region_time = now;
            MeteringRectangle [] regions = region == null ? null : new MeteringRectangle[]{region};
            try {
                previewBuilder.set(CaptureRequest.CONTROL_AE_REGIONS, regions);
                Integer max_awb = characteristics.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AWB);
                if( max_awb != null && max_awb > 0 )
                    previewBuilder.set(CaptureRequest.CONTROL_AWB_REGIONS, regions);
                setRepeatingRequest();
            }
            catch(CameraAccessException | IllegalStateException | IllegalArgumentException e) {
                MyDebug.logStackTrace(TAG, "failed to set the face region", e);
            }
        }

        /** Passes the capture result to the RAW onImageAvailableListener, if it exists.
         */
        private void handleRawCaptureResult(CaptureResult result) { handleRawCaptureResult(result, null); }

        private void handleRawCaptureResult(CaptureResult result,
                                            net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            //test_wait_capture_result = true;
            if( test_wait_capture_result ) {
                // For RAW capture, we require the capture result before creating DngCreator
                // but for testing purposes, we need to test the possibility where onImageAvailable() for
                // the RAW image is called before we receive the capture result here.
                // Also with JPEG only capture, there are problems with repeat mode and continuous focus if
                // onImageAvailable() is called before this code is called, because it means here we cancel the
                // focus and lose the focus callback that was going to trigger the next repeat photo! This shows
                // up on testContinuousPictureFocusRepeat() on Nexus 7, but can be autotested on other devices
                // with the flag, see testContinuousPictureFocusRepeatWaitCaptureResult().
                try {
                    if( MyDebug.LOG )
                        Log.d(TAG, "test_wait_capture_result: waiting...");
                    // 200ms is enough to test the problem with testTakePhotoRawWaitCaptureResult() on Nexus 6, but use 500ms to be sure
                    // 200ms is enough to test the problem with testContinuousPictureFocusRepeatWaitCaptureResult() on Nokia 8, but use 500ms to be sure
                    Thread.sleep(500);
                }
                catch(InterruptedException e) {
                    MyDebug.logStackTrace(TAG, "InterruptedException from sleep", e);
                }
            }

            if (exact != null) {
                synchronized (background_camera_lock) {
                    if (currentPrimaryOwner(exact) && onRawImageAvailableListener != null)
                        onRawImageAvailableListener.setCaptureResult(result, exact);
                }
            } else if( onRawImageAvailableListener != null ) {
                onRawImageAvailableListener.setCaptureResult(result);
            }
        }

        /** This should be called when a capture result corresponds to a capture that is for a burst
         *  sequence, that isn't the last capture (for the last capture, handleCaptureCompleted() is
         *  instead called).
         */
        private void handleCaptureBurstInProgress(CaptureResult result) {
            if( MyDebug.LOG )
                Log.d(TAG, "handleCaptureBurstInProgress");

            handleRawCaptureResult(result);
        }

        /** This should be called when a capture result corresponds to a capture that has completed.
         */
        private void handleCaptureCompleted(CameraCaptureSession session, CaptureResult result,
                                            net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            if (exact != null) synchronized (background_camera_lock) {
                if (!currentPrimaryOwner(exact) || captureSession != session) return;
            }
            if( MyDebug.LOG )
                Log.d(TAG, "capture request completed");
            test_capture_results++;
            modified_from_camera_settings = false;

            if (lumiaFreshFlashStill) {
                Log.i(TAG, "LUMIA_FLASH_STILL frame=" + result.getFrameNumber()
                        + " flash=" + result.get(CaptureResult.FLASH_STATE)
                        + " ae=" + result.get(CaptureResult.CONTROL_AE_STATE)
                        + " exposureNs=" + result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                        + " iso=" + result.get(CaptureResult.SENSOR_SENSITIVITY));
                lumiaFreshFlashStill = false;
            }

            handleRawCaptureResult(result, exact);

            // actual parsing of image data is done in the imageReader's OnImageAvailableListener()
            // need to cancel the autofocus, and restart the preview after taking the photo
            // Camera2Basic does a capture then sets a repeating request - do the same here just to be safe
            // update: this is also important when we do an expo burst (BURSTTYPE_EXPO) with option
            // use_expo_fast_burst==false, since that changes the exposure of the preview, so we need to
            // reset it here
            if( previewBuilder != null ) {
                previewBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_CANCEL);
                if( MyDebug.LOG )
                    Log.d(TAG, "### reset ae mode");
                String saved_flash_value = camera_settings.flash_value;
                if( use_fake_precapture_mode && fake_precapture_torch_performed ) {
                    // same hack as in setFlashValue() - for fake precapture we need to turn off the torch mode that was set, but
                    // at least on Nexus 6, we need to turn to flash_off to turn off the torch!
                    camera_settings.flash_value = "flash_off";
                }
                // if not using fake precapture, not sure if we need to set the ae mode, but the AE mode is set again in Camera2Basic
                camera_settings.setAEMode(previewBuilder, false);
                // n.b., if capture/setRepeatingRequest throw exception, we don't call the take_picture_error_cb.onError() callback, as the photo should have been taken by this point
                try {
                    capture();
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to cancel autofocus after taking photo", e);
                }
                if( use_fake_precapture_mode && fake_precapture_torch_performed ) {
                    // now set up the request to switch to the correct flash value
                    camera_settings.flash_value = saved_flash_value;
                    camera_settings.setAEMode(previewBuilder, false);
                }
                previewBuilder.set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_IDLE); // ensure set back to idle
                try {
                    setRepeatingRequest();
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to start preview after taking photo", e);
                    // review 23.11 #1: Dispatch the handler on the UI thread for this capture session only.
                    ((Activity) context).runOnUiThread(() -> {
                        synchronized (background_camera_lock) {
                            if (camera == null || captureSession != session) {
                                return;
                            }
                        }
                        preview_error_cb.onError();
                    });
                }
            }
            fake_precapture_torch_performed = false;

            if( burst_type == BurstType.BURSTTYPE_FOCUS && previewBuilder != null ) { // make sure camera wasn't released in the meantime
                if( MyDebug.LOG )
                    Log.d(TAG, "focus bracketing complete, reset manual focus");
                camera_settings.setFocusMode(previewBuilder); // needed if the preview was running in a non-manual mode
                camera_settings.setFocusDistance(previewBuilder);
                try {
                    setRepeatingRequest();
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to set focus distance", e);
                }
            }

            callCheckImagesCompleted(exact);
        }

        private void callCheckImagesCompleted() { callCheckImagesCompleted(null); }

        private void callCheckImagesCompleted(net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            // Important that we only call the picture onCompleted callback after we've received the capture request, so
            // we need to check if we already received all the images.
            // Also needs to be run on UI thread.
            // Needed for testContinuousPictureFocusRepeat on Nexus 7; also testable on other devices via
            // testContinuousPictureFocusRepeatWaitCaptureResult.
            final Activity activity = (Activity)context;
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if( MyDebug.LOG )
                        Log.d(TAG, "processCompleted UI thread call checkImagesCompleted()");
                    synchronized( background_camera_lock ) {
                        if (exact != null && (!currentPrimaryOwner(exact)
                                || !exact.claimCompletionDispatch(primaryIdentity, CameraController2.this,
                                        captureSession, imageReader, imageReaderRaw, picture_cb))) return;
                        done_all_captures = true;
                        if( MyDebug.LOG )
                            Log.d(TAG, "done all captures");
                    }
                    checkImagesCompleted(exact);
                }
            });
        }

        /** Processes a total result.
         */
        private void processCompleted(CameraCaptureSession session, CaptureRequest request, CaptureResult result,
                                      net.sourceforge.opencamera.LumiaPrimaryArcIdentity exact) {
            if (exact != null) synchronized (background_camera_lock) {
                if (!currentPrimaryOwner(exact) || captureSession != session) return;
            }
            /*if( MyDebug.LOG )
                Log.d(TAG, "processCompleted");*/

            if( !has_received_frame ) {
                has_received_frame = true;
                if( MyDebug.LOG )
                    Log.d(TAG, "has_received_frame now set to true");
            }

            if (windowsFastStill) {
                synchronized (background_camera_lock) {
                    if (session == captureSession) {
                        boolean converged = !previewIsVideoMode && !lumiaViewfinderPaused
                                && Integer.valueOf(CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW)
                                    .equals(request.get(CaptureRequest.CONTROL_CAPTURE_INTENT))
                                && Integer.valueOf(CameraMetadata.CONTROL_AE_MODE_ON_AUTO_FLASH)
                                    .equals(result.get(CaptureResult.CONTROL_AE_MODE))
                                && Integer.valueOf(CaptureResult.CONTROL_AE_STATE_CONVERGED)
                                    .equals(result.get(CaptureResult.CONTROL_AE_STATE));
                        fastAutoConvergedMs = converged ? SystemClock.elapsedRealtime() : -1;
                    }
                }
            }
            updateCachedCaptureResult(result);
            handleFaceDetection(result);
            if( "talkman".equals(Build.DEVICE) )
                net.sourceforge.opencamera.LumiaWindowsArc.offerPreviewFaces(cameraIdS, result);

            if( push_repeating_request_when_torch_off && push_repeating_request_when_torch_off_id == request && previewBuilder != null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "received push_repeating_request_when_torch_off");
                Integer flash_state = result.get(CaptureResult.FLASH_STATE);
                if( MyDebug.LOG ) {
                    if( flash_state != null )
                        Log.d(TAG, "flash_state: " + flash_state);
                    else
                        Log.d(TAG, "flash_state is null");
                }
                if( flash_state != null && flash_state == CaptureResult.FLASH_STATE_READY ) {
                    push_repeating_request_when_torch_off = false;
                    push_repeating_request_when_torch_off_id = null;
                    try {
                        setRepeatingRequest();
                    }
                    catch(CameraAccessException e) {
                        MyDebug.logStackTrace(TAG, "failed to set flash [from torch/flash off hack]", e);
                    }
                }
            }
            /*if( push_set_ae_lock && push_set_ae_lock_id == request && previewBuilder != null ) {
                if( MyDebug.LOG )
                    Log.d(TAG, "received push_set_ae_lock");
                // hack - needed to fix bug on Nexus 6 where auto-exposure sometimes locks when taking a photo of bright scene with flash on!
                // this doesn't completely resolve the issue, but seems to make it far less common; also when it does happen, taking another photo usually fixes it
                push_set_ae_lock = false;
                push_set_ae_lock_id = null;
                camera_settings.setAutoExposureLock(previewBuilder);
                try {
                    setRepeatingRequest();
                }
                catch(CameraAccessException e) {
                    MyDebug.logStackTrace(TAG, "failed to set ae lock [from ae lock hack", e);
                }
            }*/

            RequestTagType tag_type = getRequestTagType(request);
            if( tag_type == RequestTagType.CAPTURE ) {
                handleCaptureCompleted(session, result, exact);
            }
            else if( tag_type == RequestTagType.CAPTURE_BURST_IN_PROGRESS ) {
                handleCaptureBurstInProgress(result);
            }
            else if( tag_type == RequestTagType.RUN_POST_CAPTURE ) {
                if( CameraController2.this.run_post_capture != null ) {
                    if( MyDebug.LOG )
                        Log.d(TAG, "take picture after delay for long manual exposure");
                    if( hasCaptureSession() ) { // make sure camera wasn't released in the meantime
                        // need to wait a further ~500ms for Galaxy S10e at least (although on Galaxy S24+, it's fine if we don't do via a postDelayed at all)
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                try {
                                    run_post_capture.call();
                                    run_post_capture = null;
                                    // now put preview back to normal
                                    if( camera_settings.setAEMode(previewBuilder, false) ) {
                                        setRepeatingRequest();
                                    }
                                }
                                catch(CameraAccessException e) {
                                    MyDebug.logStackTrace(TAG, "failed to take picture after delay for long manual exposure", e);
                                    jpeg_todo = false;
                                    raw_todo = false;
                                    picture_cb = null;
                                    if( take_picture_error_cb != null ) {
                                        take_picture_error_cb.onError();
                                        take_picture_error_cb = null;
                                    }
                                }
                            }
                        }, 500);

                        /*try {
                            run_post_capture.call();
                            run_post_capture = null;
                            // now put preview back to normal
                            if( camera_settings.setAEMode(previewBuilder, false) ) {
                                setRepeatingRequest();
                            }
                        }
                        catch(CameraAccessException e) {
                            MyDebug.logStackTrace(TAG, "failed to take picture after delay for long manual exposure", e);
                            jpeg_todo = false;
                            raw_todo = false;
                            picture_cb = null;
                            if( take_picture_error_cb != null ) {
                                take_picture_error_cb.onError();
                                take_picture_error_cb = null;
                            }
                        }*/
                    }
                }
            }
        }
    }
}
