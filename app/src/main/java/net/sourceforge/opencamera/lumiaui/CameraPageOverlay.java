// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.Uri;
import android.preference.PreferenceManager;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;

import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.HashMap;
import java.util.Map;

import net.sourceforge.opencamera.LumiaControls;
import net.sourceforge.opencamera.LumiaWindowsArc;
import net.sourceforge.opencamera.cameracontroller.CameraController2;
import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.MyApplicationInterface;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.R;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class CameraPageOverlay extends FrameLayout {
    private static final String UI_KEY = "lumia_ui";
    private static final String WINDOWS = "windows";
    private static final String[] TIMER_VALUES = {"0", "2", "5", "10"};
    private static final String[] RICH_VALUES = {"off", "auto", "on"};
    private static final int[] RICH_LABELS = {R.string.win_WindowsCameraRichHDROffText,
            R.string.win_WindowsCameraRichHDRAutoText, R.string.win_WindowsCameraRichHDROnText};

    private final MainActivity activity;
    private final SharedPreferences preferences;
    private final RelativeLayout legacyControls;
    private final List<View> originalChildren;
    private boolean windowsUi;
    private final boolean remainingScreens = WindowsScreens.enabled();
    private final Runnable screenTick = this::updateRemainingScreens;
    private long panoramaStoppedAt = -1;
    private boolean panoramaCancelled;
    private TextView panoramaSaving;
    private SdCardIconView sdCard;
    private boolean sdDestination;
    private long reviewClickedAt = -1;
    private boolean returningFromReview;
    private long cameraWaitStarted = -1;
    private WindowsScreensState.CameraPage currentPage = WindowsScreensState.CameraPage.VIEWFINDER;
    private FtuOverlayView ftu;
    private CameraManager availabilityManager;
    private final Map<String, Boolean> availability = new HashMap<>();
    private final CameraManager.AvailabilityCallback availabilityCallback = new CameraManager.AvailabilityCallback() {
        @Override
        public void onCameraAvailable(String id) {
            cameraAvailabilityChanged(id, true);
        }

        @Override
        public void onCameraUnavailable(String id) {
            cameraAvailabilityChanged(id, false);
        }
    };
    private boolean videoOperation;
    private final PanoramaPreviewView panoramaPreview;
    private final OnBackPressedCallback cancelPanorama;
    private final CaptureButtonView capture;
    /** CaptureOverlay.xaml: black shutter blink over the preview, under the controls. */
    private final View blink;
    /** SliderContainer.xaml: a tap on the viewfinder closes the open Pro dial. */
    private final View dialScrim;
    private long slideStarted = -1;
    private long slideReadyAt = -1;
    private int slideSign;
    private final Runnable slideTick = this::slideTick;
    private final int[] overlayLocation = new int[2];
    private android.view.ViewTreeObserver.OnPreDrawListener pendingPadding;
    private final DashboardView dashboard;
    private final DashboardButtonView leftMode;
    private final DashboardButtonView rightMode;
    private final View previewFrame;
    private final DashboardButtonView gallery;
    private final DashboardButtonView settings;
    private final DashboardButtonView pause;
    private final DashboardButtonView front;
    private final ViewfinderInfoView info;
    private final CurvedSliderView dial;
    // Stage 4: FocusIndicator (+ self-timer arc) and ZoomSlider, driven by Preview state in a 33 ms tick.
    private final FocusIndicatorView focus;
    private final ZoomSliderView zoom;
    private final Runnable stage4Tick = this::stage4Tick;
    private FocusIndicatorState.State focusShown = FocusIndicatorState.State.HIDDEN;
    private long focusIdleSince;
    private long lastFocusResult;
    private float lastFocusX = Float.NaN, lastFocusY = Float.NaN;
    private long timerDeadline;
    private int lastZoom = -1;
    private CameraController zoomCamera;
    private int iconRotation = 0;
    private long zoomShownAt;
    private ProItemView openItem;
    private boolean idleControlsVisible = true;
    private int dialAppliedIndex;
    private CameraController dialCamera;
    private MyApplicationInterface.PhotoMode dialPhotoMode;
    private boolean dialVideo;
    private boolean proReady;
    private boolean saveQueueFull;
    private ViewfinderModeState state;
    private ViewfinderModeState.Mode displayedMode;
    private int displayedCameraId = -1;
    private final Runnable tickCounter = this::updateCounter;

    public static CameraPageOverlay attach(MainActivity activity) {
        View preview = activity.findViewById(R.id.preview);
        RelativeLayout root = (RelativeLayout) preview.getParent();
        List<View> children = new ArrayList<>();
        for (int index = 0; index < root.getChildCount(); index++) {
            children.add(root.getChildAt(index));
        }
        CameraPageOverlay overlay = new CameraPageOverlay(activity, preview, children);
        // Put the overlay above the preview and below the screen lock and background cover.
        root.addView(overlay, root.indexOfChild(preview) + 1,
                new RelativeLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        overlay.syncPreference();
        return overlay;
    }

    @SuppressWarnings("deprecation")
    private CameraPageOverlay(MainActivity activity, View previewFrame, List<View> originalChildren) {
        super(activity);
        this.activity = activity;
        this.previewFrame = previewFrame;
        previewFrame.addOnLayoutChangeListener((v, l, t, r, b, oldL, oldT, oldR, oldB) -> placePreview());
        this.originalChildren = originalChildren;
        legacyControls = new RelativeLayout(activity);
        legacyControls.setVisibility(INVISIBLE);
        preferences = PreferenceManager.getDefaultSharedPreferences(activity);

        panoramaPreview = new PanoramaPreviewView(activity, remainingScreens);
        addView(panoramaPreview, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        cancelPanorama = new OnBackPressedCallback(false) {
            @Override
            public void handleOnBackPressed() {
                setEnabled(false);
                if (remainingScreens) panoramaCancelled = true;
                activity.clickedCancelPanorama(panoramaPreview);
            }
        };
        activity.getOnBackPressedDispatcher().addCallback(activity, cancelPanorama);
        if (remainingScreens) {
            activity.getOnBackPressedDispatcher().addCallback(activity, new OnBackPressedCallback(true) {
                @Override
                public void handleOnBackPressed() {
                    if (errorShown()) {
                        errorOverlay.dismiss();
                    } else if (ftu != null && ftu.isShown()) {
                        ftu.dismissHint();
                    } else {
                        setEnabled(false);
                        try {
                            activity.getOnBackPressedDispatcher().onBackPressed();
                        } finally {
                            setEnabled(true);
                        }
                    }
                }
            });
        }

        blink = new View(activity);
        blink.setBackgroundColor(0xFF000000);
        blink.setVisibility(GONE);
        addView(blink, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        dialScrim = new View(activity);
        dialScrim.setVisibility(GONE);
        dialScrim.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        dialScrim.setSoundEffectsEnabled(false);
        dialScrim.setOnClickListener(v -> closeDial());
        addView(dialScrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        // CameraPage.xaml names the slots; placement measured on the Windows screenshot wp_ss_20261120_0015
        // (1440x2560, 1 epx = 4 px, measured from the top of the 48 epx system bar). Windows has no bottom panel:
        // the viewfinder buttons are semi-transparent discs over the preview.
        // CaptureButtonSlot: 72 epx, centred, 20 epx above the bottom.
        capture = new CaptureButtonView(activity);
        addView(capture, slot(CaptureButtonState.DIAMETER, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0, 20));
        capture.setOnClickListener(activity::clickedTakePhoto);

        // Mode buttons: 32 epx discs, centres 60 epx left/right of the shutter axis, 36 epx above the bottom.
        leftMode = addButton(WinGlyphs.PANORAMA, modeButtonLabel(WinGlyphs.PANORAMA),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, -60, 36, ViewfinderGeometry.MODE_FACE, 46, 12);
        rightMode = addButton(WinGlyphs.VIDEO, modeButtonLabel(WinGlyphs.VIDEO),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 60, 36, ViewfinderGeometry.MODE_FACE, 46, 12);
        leftMode.setOnClickListener(v -> selectMode(state.leftGlyph, v));
        rightMode.setOnClickListener(v -> selectMode(state.rightGlyph, v));

        // RollButtonSlot (36 epx square thumbnail) and SettingsButtonSlot (36 epx disc): centres 24 epx from the
        // side edges and 28 epx above the bottom.
        gallery = addButton(WinGlyphs.GALLERY, R.string.gallery,
                Gravity.BOTTOM | Gravity.LEFT, 24, 28, ViewfinderGeometry.VIEWFINDER_FACE,
                ViewfinderGeometry.VIEWFINDER_TARGET, 15);
        settings = addButton(WinGlyphs.SETTINGS, R.string.action_settings,
                Gravity.BOTTOM | Gravity.RIGHT, 24, 28, ViewfinderGeometry.VIEWFINDER_FACE,
                ViewfinderGeometry.VIEWFINDER_TARGET, 15);
        // FrontButton: 36 epx disc mirroring the settings button at the top right, centre 24 epx from the right
        // edge and 28 epx from the top (wp_ss_20261124_0002: glyph centre 336, 28.4 epx). Not part of the rail.
        front = addButton(WinGlyphs.FRONT_CAMERA, R.string.win_NLNokiaCameraDashboardCustomSlotsFrontCameraText,
                Gravity.TOP | Gravity.RIGHT, 24, 28, ViewfinderGeometry.VIEWFINDER_FACE,
                ViewfinderGeometry.VIEWFINDER_TARGET, 15);
        // PauseButtonSlot: 36 epx disc from VideoPauseButton.xaml, position and ink from 24.11/0016–0017.
        pause = addButton(WinGlyphs.PAUSE,
                R.string.win_WindowsCameraAccessibilityCaptureButtonPauseVideoRecording,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, ViewfinderGeometry.PAUSE_X,
                ViewfinderGeometry.PAUSE_BOTTOM, ViewfinderGeometry.VIEWFINDER_FACE, 46,
                ViewfinderGeometry.PAUSE_GLYPH);
        pause.hideNow();
        front.slideUp();
        front.hideNow();
        gallery.setOnClickListener(v -> {
            if (remainingScreens) reviewClickedAt = SystemClock.uptimeMillis();
            activity.clickedLumiaReview(v);
        });
        gallery.setOnLongClickListener(v -> trimLatestVideo());
        settings.setOnClickListener(v -> WinSettingsActivity.start(activity)); // stage 5: Windows settings panel
        pause.setOnClickListener(activity::clickedPauseVideo);

        setClipToPadding(false); // scrims and the focus ring reach the edges of the window
        info = new ViewfinderInfoView(activity);
        addView(info, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        focus = new FocusIndicatorView(activity);
        addView(focus, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        // ZoomSlider: vertical in portrait at the left edge, axis 20 epx from the edge, centre 320 epx from the top,
        // + above - (blok6.mp4 @12 s: plus (14,244)-(36,266), minus (14,542)-(36,548) of 450x800, 1 epx = 1.25 px).
        zoom = new ZoomSliderView(activity);
        zoom.setOrientation(ZoomSliderView.Orientation.VERTICAL);
        LayoutParams zp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP);
        addView(zoom, zp);
        zoom.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            float x = px(20) - (r - l) / 2f, y = px(320) - (b - t) / 2f;
            if (v.getX() != x || v.getY() != y) { v.setX(x); v.setY(y); }
        });
        zoom.setOnZoomChangedListener(value -> {
            Preview p = activity.getPreview();
            // review 23.11 #14: A slider still fading out belongs to the previous camera.
            if (p != null && zoomCamera != null && zoomCamera == p.getCameraController() && p.supportsZoom()) {
                int index = Math.round(value);
                zoomShownAt = android.os.SystemClock.uptimeMillis();
                p.zoomTo(index, false, false);
                lastZoom = zoomCamera.getZoom();
                zoom.setZoom(lastZoom);
            }
        });

        // Pro dial (CurvedSlider): over the preview, under the dashboard rail (wp_ss_20261120_0016, blok5).
        dial = new CurvedSliderView(activity);
        dial.setVisibility(GONE);
        addView(dial, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        dial.setListener(new CurvedSliderView.Listener() {
            @Override
            public void onValueChanged(int index) {
                if (openItem != null) {
                    openItem.setValueIndex(index);
                    applyPro(openItem.spec, index, false);
                }
            }

            @Override
            public void onDragEnd() {
                if (openItem != null) {
                    applyPro(openItem.spec, dial.getValueIndex(), true);
                }
                onDragCancel();
            }

            @Override
            public void onDragCancel() {
                // review 23.11 #6: Discard an unapplied selection and keep any live adjustment.
                if (openItem != null) {
                    dial.setValueIndex(dialAppliedIndex);
                    openItem.setValueIndex(dialAppliedIndex);
                }
            }
        });

        // DashboardSlot. A portrait rail keeps the viewfinder center open.
        dashboard = new DashboardView(activity);
        LayoutParams rail = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL | Gravity.RIGHT);
        // Full-res wp_ss_20261124: pill right edge 2 epx from the screen edge (ui-fullres-20261124).
        rail.rightMargin = px(2);
        addView(dashboard, rail);
        // The rail stays lit during a capture, as in Windows; a tap then does nothing.
        dashboard.flash.setOnClickListener(v -> { if (!capturing()) cycleFlash(); });
        dashboard.rich.setOnClickListener(v -> { if (!capturing()) cycleRichCapture(); });
        dashboard.timer.setOnClickListener(v -> { if (!capturing()) cycleTimer(); });
        dashboard.slowMotion.setOnClickListener(v -> toggleSlowMotion());
        front.setOnClickListener(activity::clickedSwitchCamera);
        // Expanding the dashboard is Windows Pro mode: "Profesjonalny" title (LensTitle), dials per control.
        dashboard.setListener(pro -> {
            if (pro) {
                info.showTitle(R.string.win_NLNokiaCameraProInfoText);
                refreshPro();
            } else {
                closeDial();
                info.showTitle(R.string.win_NLNokiaCameraSceneAutoText);
            }
        });
        for (ProItemView item : dashboard.proItems) {
            item.setOnClickListener(v -> {
                if (openItem == item) {
                    closeDial();
                } else {
                    openDial(item);
                }
            });
        }
        setVisibility(GONE);
    }

    public View getCaptureButton() {
        return capture;
    }

    public boolean isWindowsUi() {
        return windowsUi;
    }

    public void syncPreference() {
        boolean enabled = WINDOWS.equals(preferences.getString(UI_KEY, WINDOWS));
        if (enabled != windowsUi) {
            windowsUi = enabled;
            // review 23.11 #11: Settings may have changed the camera layout preference.
            if (!activity.isCameraInBackground()) {
                activity.applyCameraOrientation();
            }
            moveLegacyControls();
            placePreview();
            if (!enabled) {
                dashboard.collapse();
                closeDial();
            }
        }
        refresh();
    }

    private void moveLegacyControls() {
        RelativeLayout root = (RelativeLayout) getParent();
        int previewIndex = root.indexOfChild(root.findViewById(R.id.preview));
        if (windowsUi) {
            // Leave each legacy child's visibility and RelativeLayout parameters under MainUI's control.
            root.addView(legacyControls, previewIndex + 2,
                    new RelativeLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        } else {
            root.removeView(legacyControls);
        }
        for (int index = 0; index < originalChildren.size(); index++) {
            View child = originalChildren.get(index);
            int id = child.getId();
            if (id == R.id.preview || id == R.id.locker || id == R.id.hide_container) {
                continue;
            }
            if (windowsUi) {
                root.removeView(child);
                legacyControls.addView(child);
            } else {
                legacyControls.removeView(child);
                root.addView(child, index > previewIndex ? index + 1 : index);
            }
        }
    }

    public void animateRotation(int startRotation) {
        if (isShown()) {
            capture.animateIconRotation(startRotation);
            dashboard.animateIconRotation(startRotation);
            info.setOrientation(activity.getSystemOrientation());
            for (DashboardButtonView button : new DashboardButtonView[] {leftMode, rightMode, pause}) {
                button.animateIconRotation(startRotation);
            }
        }
    }

    public void setGalleryThumbnail(Bitmap bitmap) {
        gallery.setThumbnail(bitmap);
    }

    /** Windows: the thumbnail of a new capture pulses in place (blok2.mp4 @8.9 s); nothing flies to it. */
    public void pulseGallery() {
        if (windowsUi) gallery.pulse();
    }

    public void showGuidance(CharSequence text) {
        if (windowsUi) info.showGuidance(text);
    }

    public void shutterBlink() {
        // A panorama takes many frames; Windows does not blink for them.
        if (!windowsUi || !isShown() || activity.getApplicationInterface().getGyroSensor().isRecording()) return;
        blink.animate().cancel();
        blink.setAlpha(0f);
        blink.setVisibility(VISIBLE);
        blink.animate().alpha(1f).setDuration(ViewfinderMotion.BLINK_HALF_MS)
                .withEndAction(() -> blink.animate().alpha(0f).setDuration(ViewfinderMotion.BLINK_HALF_MS)
                        .withEndAction(() -> blink.setVisibility(GONE)).start())
                .start();
    }

    // Mode switch (blok12.mp4 @4.5 s, Viewfinder.xaml SlideStoryboard): the old preview leaves away from the
    // tapped button, the new one comes in from its side. Only the preview view moves.
    private static final long SLIDE_FIRST_FRAME_MS = 100;

    private float slideDistance() {
        // One pixel stays on screen, so the TextureView keeps taking preview frames.
        return (getWidth() + previewFrame.getWidth() * previewFrame.getScaleX()) / 2f - 1f;
    }

    private void startModeSlide(boolean leftButton) {
        Preview preview = activity.getPreview();
        if (getWidth() == 0 || preview == null || !(preview.getView() instanceof TextureView)) return;
        if (android.os.Build.VERSION.SDK_INT >= 26 && !android.animation.ValueAnimator.areAnimatorsEnabled()) return;
        slideSign = ViewfinderMotion.slideDirection(leftButton);
        slideStarted = SystemClock.uptimeMillis();
        slideReadyAt = -1;
        previewFrame.animate().cancel();
        previewFrame.animate().translationX(slideSign * slideDistance()).setDuration(ViewfinderMotion.SLIDE_MS)
                .setInterpolator(new android.view.animation.LinearInterpolator()).start();
        removeCallbacks(slideTick);
        postDelayed(slideTick, ViewfinderMotion.SLIDE_MS);
    }

    private void slideTick() {
        if (slideStarted < 0) return;
        Preview preview = activity.getPreview();
        long now = SystemClock.uptimeMillis();
        boolean ready = preview != null && preview.getCameraController() != null && preview.isPreviewStarted()
                && !preview.isPreviewStarting() && !preview.isOpeningCamera() && !activity.isCameraReconfiguring();
        if (!ready) {
            slideReadyAt = -1;
        } else if (slideReadyAt < 0) {
            slideReadyAt = now;
        }
        boolean firstFrame = ready && now - slideReadyAt >= SLIDE_FIRST_FRAME_MS;
        if (!ViewfinderMotion.slideIn(firstFrame, now - slideStarted)) {
            postDelayed(slideTick, VIEWFINDER_TICK_MS);
            return;
        }
        slideStarted = -1;
        previewFrame.animate().cancel();
        previewFrame.setTranslationX(-slideSign * slideDistance());
        previewFrame.animate().translationX(0f).setDuration(ViewfinderMotion.SLIDE_MS)
                .setInterpolator(new android.view.animation.LinearInterpolator()).start();
    }

    private void cancelModeSlide() {
        removeCallbacks(slideTick);
        slideStarted = -1;
        previewFrame.animate().cancel();
        previewFrame.setTranslationX(0f);
    }

    public void setVideoOperation(boolean inOperation) {
        videoOperation = inOperation;
        refresh();
    }

    public void refresh() {
        boolean visible = windowsUi && !activity.isCameraInBackground();
        if (visible && getVisibility() != VISIBLE) {
            setAlpha(0f);
            setVisibility(VISIBLE);
            animate().alpha(1f).setDuration(CaptureButtonState.VISIBILITY_MS).start();
        } else if (!visible) {
            animate().cancel();
            setVisibility(GONE);
            cancelModeSlide();
            blink.animate().cancel();
            blink.setVisibility(GONE);
        }
        Preview preview = activity.getPreview();
        if (remainingScreens) {
            if (visible && !activity.isAppPaused() && preview != null) {
                observeAvailability(preview);
                scheduleScreenTick(0);
            } else {
                stopRemainingScreens();
            }
        }
        if (!visible || preview == null || activity.isAppPaused()) {
            capture.setEnabled(false);
            panoramaPreview.setState(PanoramaPreviewView.State.HIDDEN);
            disablePro();
            stopOverlayCallbacks();
            info.clear();
            displayedMode = null;
            displayedCameraId = -1;
            return;
        }

        boolean ready = preview.getCameraController() != null;
        if (remainingScreens && ready && (batteryCheckPending || displayedCameraId < 0)) {
            sdDestination = SdCardIconView.removableDestination(activity, preferences);
        }
        if (ready && batteryCheckPending) {
            batteryCheckPending = false;
            checkBatteryState();
        }
        removeCallbacks(suspendedCheck);
        // review 23.11 #9: Give opening/closing cameras time to settle and keep errors in front.
        if (!remainingScreens && suspended != null && (ready || errorShown() || !preview.openCameraFailed())) {
            suspended.hide();
        }
        if (!remainingScreens && !ready && !errorShown() && (preview.isOpeningCamera() || preview.openCameraFailed())) {
            postDelayed(suspendedCheck, SUSPENDED_DELAY_MS);
        }
        removeCallbacks(stage4Tick);
        if (ready) {
            post(stage4Tick);
        } else {
            resetFocus();
            resetZoom(null);
        }
        boolean inVideo = preview.isVideo();
        dashboard.setVideo(inVideo);
        boolean recording = preview.isVideoRecording();
        MyApplicationInterface.PhotoMode photoMode = activity.getApplicationInterface().getPhotoMode();
        boolean panorama = !inVideo && photoMode == MyApplicationInterface.PhotoMode.Panorama;
        boolean panoramaActive = panorama && activity.getApplicationInterface().getGyroSensor().isRecording();
        boolean panoramaReady = ready && preview.isPreviewStarted() && !activity.isCameraReconfiguring();
        ViewfinderModeState.Mode mode = inVideo ? ViewfinderModeState.Mode.VIDEO
                : panorama ? ViewfinderModeState.Mode.PANORAMA : ViewfinderModeState.Mode.PHOTO;
        state = ViewfinderModeState.of(mode, recording, preview.isVideoRecordingPaused(), videoOperation);
        if (panoramaActive && !panoramaPreview.isCapturing()) {
            info.clear();
            resetFocus();
            resetZoom(null);
        }
        if (remainingScreens) {
            if (panoramaActive && !panoramaPreview.isCapturing()) {
                panoramaCancelled = false;
                panoramaStoppedAt = -1;
                WindowsScreens.log("panorama capturing");
            } else if (panorama && !panoramaActive && panoramaPreview.isCapturing()) {
                if (!panoramaCancelled) {
                    panoramaStoppedAt = SystemClock.uptimeMillis();
                    WindowsScreens.log("panorama finishing");
                } else {
                    WindowsScreens.log("panorama cancelled");
                }
            } else if (!panorama) {
                panoramaStoppedAt = -1;
            }
            if (panoramaStoppedAt >= 0 && !WindowsScreensState.panoramaFinishing(
                    SystemClock.uptimeMillis() - panoramaStoppedAt, savesPending())) {
                panoramaStoppedAt = -1;
                WindowsScreens.log("panorama ready");
            }
        }
        boolean finishingPanorama = panoramaStoppedAt >= 0;
        PanoramaPreviewView.State panoramaState = PanoramaPreviewView.State.HIDDEN;
        if (panoramaActive) {
            panoramaState = PanoramaPreviewView.State.CAPTURING;
        } else if (panorama && (panoramaReady || finishingPanorama)) {
            panoramaState = PanoramaPreviewView.State.READY;
        }
        panoramaPreview.setState(panoramaState);
        cancelPanorama.setEnabled(panoramaActive);
        info.setVisibility(panoramaActive || finishingPanorama ? INVISIBLE : VISIBLE);
        dashboard.setVisibility(panorama ? INVISIBLE : VISIBLE);
        capture.setMode(panoramaActive ? CaptureButtonState.Mode.PANORAMA_RECORDING : state.captureMode);
        // Retain the touch target through a timer or burst so the user can cancel it.
        saveQueueFull = saveQueueFull(preview, panoramaActive);
        capture.setEnabled(CaptureButtonState.enabled(
                panorama ? panoramaActive || (panoramaReady && !finishingPanorama) : ready && !state.startingVideo,
                preview.isTakingPhotoOrOnTimer(), saveQueueFull));
        capture.setCountdown(!panoramaActive && ready && preview.isOnTimer());
        if (panoramaActive) {
            capture.setContentDescription(activity.getString(R.string.win_WindowsCameraAccessibilityStopCapture)
                    .replace("{0}", activity.getString(R.string.win_WindowsCameraAccessibilityStopCapturePanorama)));
        } else {
            capture.setContentDescription(activity.getString(recording ? R.string.win_NLNokiaCameraStopVideoText
                    : inVideo ? R.string.win_NLNokiaCameraRecordVideoText : R.string.take_photo));
        }

        boolean showIdleControls = state.showIdleControls && !panoramaActive && !finishingPanorama;
        boolean idle = ready && showIdleControls && (!panorama || panoramaReady)
                && !preview.isTakingPhotoOrOnTimer();
        // blok2.mp4 @8.2 s and wp_ss_20261124_0042: while a photo is taken or the timer runs, the mode
        // buttons disappear and the gallery dims. Windows shows no "processing" text.
        boolean busy = ready && !recording && preview.isTakingPhotoOrOnTimer();
        updateModeButton(leftMode, state.leftGlyph, idle);
        updateModeButton(rightMode, state.rightGlyph, idle);
        leftMode.setSuppressed(busy);
        rightMode.setSuppressed(busy);
        setIdleControlsVisible(showIdleControls, panoramaActive, busy);
        if (remainingScreens) showPanoramaSaving(finishingPanorama && !errorShown());
        pause.setDockVisible(state.pauseGlyph != null);
        if (state.pauseGlyph != null) {
            pause.setGlyph(state.pauseGlyph);
            pause.setSelected(state.showPausedLabel);
            pause.setContentDescription(activity.getString(state.showPausedLabel
                    ? R.string.win_WindowsCameraAccessibilityCaptureButtonResumeVideoRecording
                    : R.string.win_WindowsCameraAccessibilityCaptureButtonPauseVideoRecording));
        }

        info.setOrientation(activity.getSystemOrientation());
        if (ready && displayedMode != state.title) {
            if (displayedMode != null && !recording) {
                info.showTitle(modeTitle(state.title));
            }
            displayedMode = state.title;
        }
        if (ready) {
            CameraController camera = preview.getCameraController();
            int cameraId = camera.getCameraId();
            if (displayedCameraId != -1 && displayedCameraId != cameraId) {
                info.showLensTitle(camera.getFacing() == CameraController.Facing.FACING_FRONT
                        ? R.string.win_NLNokiaCameraFrontCameraInfoText : R.string.win_NLNokiaCameraRearCameraInfoText);
            }
            displayedCameraId = cameraId;
        }
        info.setVideoState(state.showCounter, recording, state.showPausedLabel,
                R.string.win_WindowsCameraVideoRecordingPausedText);
        updateCounter();

        String flash = preview.getCurrentFlashValue();
        boolean held = busy && !preview.isOnTimer(); // capturing: the rail keeps its look
        dashboard.flash.setEnabled((idle || recording || held) && flashValues().size() > 1);
        updateFlashIcon(flash, inVideo);
        // During a capture Windows leaves the front button as it is; a tap does nothing then (canSwitchCamera).
        boolean frontHeld = busy && !preview.isOnTimer() && !preview.canSwitchCamera();
        front.setEnabled(idle && preview.canSwitchCamera() || frontHeld);
        front.setDockVisible(showIdleControls && (preview.canSwitchCamera() || frontHeld));
        refreshPro(); // Values and capabilities belong to the active camera.
        dashboard.timer.setEnabled((idle || held) && !inVideo && !panorama);
        long delay = activity.getApplicationInterface().getTimerPref() / 1000;
        WinGlyphs timerGlyph = delay == 0 ? WinGlyphs.TIMER_OFF : WinGlyphs.TIMER_OTHER;
        if (delay == 2) {
            timerGlyph = WinGlyphs.TIMER_2;
        } else if (delay == 5) {
            timerGlyph = WinGlyphs.TIMER_5;
        } else if (delay == 10) {
            timerGlyph = WinGlyphs.TIMER_10;
        }
        dashboard.timer.setGlyph(timerGlyph);
        dashboard.timer.setContentDescription(delay == 0 ? activity.getString(R.string.win_NLNokiaCameraTimerOffText)
                : activity.getString(R.string.win_WindowsCameraMenuTimerDelayXSecondsText)
                        .replace("{0}", Long.toString(delay)));
        boolean richMode = photoMode == MyApplicationInterface.PhotoMode.Standard
                || photoMode == MyApplicationInterface.PhotoMode.HDR;
        dashboard.rich.setEnabled((idle || held) && !inVideo && richMode
                && (LumiaWindowsArc.enabled(activity) && preview.usingCamera2API() || activity.supportsHDR()));
        int richState = Arrays.asList(RICH_VALUES).indexOf(richValue());
        dashboard.rich.setGlyph(richState == 2 ? WinGlyphs.HDR_ON
                : richState == 1 ? WinGlyphs.HDR_AUTO : WinGlyphs.HDR_OFF);
        dashboard.rich.setContentDescription(activity.getString(RICH_LABELS[Math.max(0, richState)]));
        boolean slowAvailable = inVideo && slowMotionAvailable();
        boolean slowOn = slowAvailable && slowMotionOn();
        dashboard.slowMotion.setEnabled(idle && slowAvailable);
        dashboard.slowMotion.setGlyph(slowOn ? WinGlyphs.SLOW_MOTION_ON : WinGlyphs.SLOW_MOTION_OFF);
        dashboard.slowMotion.setContentDescription(activity.getString(slowOn
                ? R.string.win_NLNokiaCameraSlowMotionOnText : R.string.win_NLNokiaCameraSlowMotionOffText));
    }

    // Windows slow motion (wp_ss_20261124_0014/0015, full-plan/slowmo-20261124/windows-clip.md): rear camera,
    // 1280x720 captured at 120 fps and stored at 30 fps (4x slower), no audio. Open Camera's high-speed path with
    // capture rate factor 1/4 records exactly that (120 fps capture, 30 fps file, audio off for capture-rate video).
    private static final float SLOW_MOTION_RATE = 0.25f;
    private static final int SLOW_MOTION_WIDTH = 1280;
    private static final int SLOW_MOTION_HEIGHT = 720;

    private String captureRateKey() {
        return PreferenceKeys.getVideoCaptureRatePreferenceKey(activity.getPreview().getCameraId(),
                activity.getApplicationInterface().getCameraIdSPhysicalPref());
    }

    private boolean slowMotionOn() {
        return Math.abs(preferences.getFloat(captureRateKey(), 1f) - SLOW_MOTION_RATE) < 1e-5f;
    }

    private boolean slowMotionAvailable() {
        Preview preview = activity.getPreview();
        CameraController camera = preview.getCameraController();
        return camera != null && camera.getFacing() != CameraController.Facing.FACING_FRONT
                && preview.usingCamera2API()
                && activity.getApplicationInterface().getSupportedVideoCaptureRates().contains(SLOW_MOTION_RATE);
    }

    /** Video quality id of 1280x720, as stored by Open Camera for high-speed recording. */
    private String slowMotionQuality() {
        Preview preview = activity.getPreview();
        List<String> qualities = preview.getVideoQualityHander().getSupportedVideoQuality();
        if (qualities == null) {
            return null;
        }
        for (String quality : qualities) {
            android.media.CamcorderProfile profile = preview.getCamcorderProfile(quality);
            if (profile != null && profile.videoFrameWidth == SLOW_MOTION_WIDTH
                    && profile.videoFrameHeight == SLOW_MOTION_HEIGHT) {
                return quality;
            }
        }
        return null;
    }

    private void toggleSlowMotion() {
        if (!slowMotionAvailable()) {
            return;
        }
        boolean on = !slowMotionOn();
        Preview preview = activity.getPreview();
        SharedPreferences.Editor editor = preferences.edit().putFloat(captureRateKey(), on ? SLOW_MOTION_RATE : 1f);
        String quality = on ? slowMotionQuality() : null;
        if (quality != null) {
            editor.putString(PreferenceKeys.getVideoQualityPreferenceKey(preview.getCameraId(),
                    activity.getApplicationInterface().getCameraIdSPhysicalPref(), true), quality);
        }
        editor.apply();
        dashboard.slowMotion.pulse();
        if (on) {
            showHint(FtuOverlayView.Page.SLOW_MOTION);
        }
        activity.updateForSettings(true, activity.getString(on
                ? R.string.win_NLNokiaCameraSlowMotionOnText : R.string.win_NLNokiaCameraSlowMotionOffText));
        refresh();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        info.setOrientation(activity.getSystemOrientation());
        post(this::placeRail);
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        placePreview();
        keepAboveNavigationBar();
        // Scrims and pages cover the whole window, also the part kept free for the navigation bar.
        coverWindow(blink);
        coverWindow(dialScrim);
        coverWindow(errorOverlay);
        coverWindow(suspended);
        coverWindow(panoramaSaving);
        coverWindow(focus); // its points are measured from the corner of the overlay
        placeRail();
    }

    private void coverWindow(View view) {
        if (view == null || view.getVisibility() == GONE
                || (getPaddingBottom() == 0 && getPaddingTop() == 0)) return;
        view.measure(MeasureSpec.makeMeasureSpec(getWidth(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(getHeight(), MeasureSpec.EXACTLY));
        view.layout(0, 0, getWidth(), getHeight());
    }

    @Override
    public android.view.WindowInsets onApplyWindowInsets(android.view.WindowInsets insets) {
        requestLayout();
        return super.onApplyWindowInsets(insets);
    }

    /** Keeps the controls in one place whether the navigation bar is shown or hidden: the window may end at
     *  the bar (Android 12L, bar shown), grow under it (bar hidden) or always cover it (Android 15+). The
     *  preview stays full screen. */
    private void keepAboveNavigationBar() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R) return;
        android.view.WindowInsets insets = getRootWindowInsets();
        if (insets == null) return;
        int type = android.view.WindowInsets.Type.navigationBars();
        android.graphics.Insets window = insets.getInsetsIgnoringVisibility(type);
        android.view.WindowMetrics display = activity.getWindowManager().getMaximumWindowMetrics();
        int navigationBar = Math.max(window.bottom,
                display.getWindowInsets().getInsetsIgnoringVisibility(type).bottom);
        getLocationOnScreen(overlayLocation);
        boolean edgeToEdge = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.VANILLA_ICE_CREAM;
        int left = edgeToEdge ? window.left : 0;
        int top = edgeToEdge ? window.top : 0;
        int right = edgeToEdge ? window.right : 0;
        int bottom = ViewfinderMotion.bottomPadding(overlayLocation[1] + getHeight(),
                display.getBounds().height(), navigationBar);
        if (pendingPadding != null) {
            getViewTreeObserver().removeOnPreDrawListener(pendingPadding);
            pendingPadding = null;
        }
        if (left == getPaddingLeft() && top == getPaddingTop()
                && right == getPaddingRight() && bottom == getPaddingBottom()) return;
        // Apply before the frame is drawn, so the controls never show at the wrong height.
        pendingPadding = new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                getViewTreeObserver().removeOnPreDrawListener(this);
                pendingPadding = null;
                setPadding(left, top, right, bottom);
                return false;
            }
        };
        getViewTreeObserver().addOnPreDrawListener(pendingPadding);
    }

    private void placePreview() {
        Preview preview = activity.getPreview();
        // Scale the presentation and its touch coordinates together. Camera2 retains its preview
        // buffer and the selected capture aspect ratio. The activity root clips the sides.
        float scale = windowsUi && preview != null && preview.getView() instanceof TextureView
                ? ViewfinderGeometry.coverScale(getWidth(), getHeight(), previewFrame.getWidth(), previewFrame.getHeight())
                : 1f;
        previewFrame.setScaleX(scale);
        previewFrame.setScaleY(scale);
    }

    /** Windows centres the rail on the whole display, the area under the system bar included (collapsed, Pro and
     *  video rails all centred at 320 epx of 640: wp_ss_20261124_0002/0020/0010). */
    private void placeRail() {
        int width = getWidth(), height = getHeight();
        if (width > height) {
            dashboard.setTranslationY(-px(36));
            return;
        }
        android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        int[] location = new int[2];
        getLocationOnScreen(location);
        float displayCentre = Math.max(metrics.heightPixels, metrics.widthPixels) / 2f;
        float centre = getPaddingTop() + (height - getPaddingTop() - getPaddingBottom()) / 2f;
        dashboard.setTranslationY(displayCentre - (location[1] + centre));
    }

    private int px(float value) {
        return Math.round(Epx.px(getContext(), value));
    }

    private LayoutParams slot(float size, int gravity, int offset, int bottom) {
        LayoutParams params = new LayoutParams(px(size), px(size), gravity);
        if ((gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP) {
            params.topMargin = px(bottom); // TOP slots: distance from the top edge
        } else {
            params.bottomMargin = px(bottom);
        }
        if ((gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT) {
            params.rightMargin = px(offset);
        } else if ((gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.LEFT) {
            params.leftMargin = px(offset);
        }
        return params;
    }

    /** offset: centre distance from the side edge (LEFT/RIGHT) or from the axis (CENTER); centreBottom: centre
     *  height from the anchored edge; face: disc/thumbnail size. All in epx. */
    private DashboardButtonView addButton(WinGlyphs icon, int label, int gravity, int offset, int centre,
                                          float face, int target, float glyphSize) {
        DashboardButtonView button = new DashboardButtonView(activity, icon, label, glyphSize, face, true);
        int horizontal = gravity & Gravity.HORIZONTAL_GRAVITY_MASK;
        int edge = horizontal == Gravity.CENTER_HORIZONTAL ? 0 : offset - target / 2;
        addView(button, slot(target, gravity, edge, centre - target / 2));
        if (horizontal == Gravity.CENTER_HORIZONTAL) {
            button.setTranslationX(px(offset));
        }
        return button;
    }

    private void selectMode(WinGlyphs glyph, View button) {
        boolean enterPanorama = glyph == WinGlyphs.PANORAMA;
        if (enterPanorama && !activity.supportsPanorama()) {
            info.showGuidance(R.string.win_LumiaPanoramaUnavailable);
            return;
        }
        boolean leavePanorama = !enterPanorama && "preference_photo_mode_panorama".equals(
                preferences.getString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_std"));
        boolean changePhotoMode = enterPanorama || leavePanorama;
        if (changePhotoMode) {
            if (activity.isCameraReconfiguring()) return;
            preferences.edit().putString(PreferenceKeys.PhotoModePreferenceKey,
                    enterPanorama ? "preference_photo_mode_panorama" : "preference_photo_mode_std").apply();
        }
        boolean wasVideo = activity.getPreview().isVideo();
        if (changePhotoMode || wasVideo != (glyph == WinGlyphs.VIDEO)) {
            startModeSlide(button == leftMode);
        }
        if (wasVideo != (glyph == WinGlyphs.VIDEO)) {
            activity.clickedSwitchVideo(button);
        }
        if (changePhotoMode) {
            activity.getApplicationInterface().getDrawPreview().updateSettings();
            // Same refresh as the photo mode popup, including gyro setup. The video switch already reopens the camera.
            activity.updateForSettings(wasVideo == activity.getPreview().isVideo(), null, false, true);
            refresh();
        }
    }

    private void updateModeButton(DashboardButtonView button, WinGlyphs glyph, boolean enabled) {
        button.setGlyph(glyph);
        button.setContentDescription(activity.getString(modeButtonLabel(glyph)));
        button.setEnabled(enabled);
    }

    private static int modeButtonLabel(WinGlyphs glyph) {
        if (glyph == WinGlyphs.PANORAMA) {
            return R.string.win_WindowsCameraAccessibilityCaptureButtonModePanorama;
        }
        return glyph == WinGlyphs.VIDEO ? R.string.win_WindowsCameraAccessibilityCaptureButtonModeVideo
                : R.string.win_WindowsCameraAccessibilityCaptureButtonModePhoto;
    }

    private static int modeTitle(ViewfinderModeState.Mode mode) {
        switch (mode) {
            case VIDEO:
                return R.string.win_NLNokiaCameraModeVideoText;
            case PANORAMA:
                return R.string.win_WindowsCameraModePanoramaText;
            default:
                return R.string.win_NLNokiaCameraModeCameraText;
        }
    }

    private void setIdleControlsVisible(boolean visible, boolean panoramaActive, boolean busy) {
        idleControlsVisible = visible;
        gallery.setEnabled(visible && !busy);
        updateDialDock();
        for (DashboardButtonView button : new DashboardButtonView[] {leftMode, rightMode, settings, gallery}) {
            if (button == gallery) button.setDockVisible(visible);
            if (panoramaActive && button.getVisibility() == VISIBLE) button.setVisibility(INVISIBLE);
        }
    }

    /** With a Pro dial open Windows leaves only the shutter and the last photo (wp_ss_20261124_0021, 0026, 0029). */
    private void updateDialDock() {
        boolean visible = idleControlsVisible && openItem == null;
        settings.setEnabled(visible);
        leftMode.setDockVisible(visible);
        rightMode.setDockVisible(visible);
        settings.setDockVisible(visible);
    }

    private void updateCounter() {
        removeCallbacks(tickCounter);
        Preview preview = activity.getPreview();
        if (activity.isAppPaused() || !isShown() || state == null || !state.showCounter || preview == null) {
            return;
        }
        boolean running = preview.isVideoRecording();
        long elapsed = running ? Math.max(0, preview.getVideoTime(false)) : 0;
        info.setCounterText(state.counterText(elapsed));
        if (running && !preview.isVideoRecordingPaused()) {
            postDelayed(tickCounter, 1000 - elapsed % 1000);
        }
    }

    // review 23.11 #9: Cancel all viewfinder loops when the activity or view leaves the foreground.
    private void stopOverlayCallbacks() {
        cancelModeSlide();
        cancelPanorama.setEnabled(false);
        removeCallbacks(suspendedCheck);
        removeCallbacks(stage4Tick);
        removeCallbacks(tickCounter);
        if (suspended != null) suspended.hide();
    }

    // ---- Subzero: Windows ColdBatteryMonitor (battery temperature, ui-subzero-20261124) ----

    /** Windows LastKnownBatteryState (setting, default Unknown). */
    static final String BATTERY_STATE_KEY = "lumia_battery_state";
    /** FtuOverlayView.Page.SUBZERO flag (Windows IsSubzeroFTUShown). */
    static final String SUBZERO_FTU_KEY = "lumia_ftu_subzero";
    private final Runnable subzeroHint = this::showSubzeroHint;
    private boolean batteryCheckPending;
    private ColdBatteryState.State batteryState = ColdBatteryState.State.UNKNOWN;

    /** Windows reads the battery state once, after the camera initialised (no polling): the check runs on the
     *  first refresh with an open camera after each resume. */
    public void onActivityResumed() {
        batteryCheckPending = true;
        if (remainingScreens && windowsUi) {
            sdDestination = SdCardIconView.removableDestination(activity, preferences);
            if (returningFromReview) WindowsScreens.log("gallery returning");
            scheduleScreenTick(0);
        }
    }

    private void checkBatteryState() {
        // ACTION_BATTERY_CHANGED is sticky: registering a null receiver returns the latest reading.
        Intent battery = activity.registerReceiver(null, new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        int celsiusTenths = battery == null ? ColdBatteryState.UNKNOWN_TEMPERATURE
                : battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, ColdBatteryState.UNKNOWN_TEMPERATURE);
        int level = battery == null ? -1 : battery.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1);
        int scale = battery == null ? -1 : battery.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1);
        int percent = level >= 0 && scale > 0 ? level * 100 / scale : 100;
        ColdBatteryState.State previous = ColdBatteryState.State.fromStored(
                preferences.getInt(BATTERY_STATE_KEY, ColdBatteryState.State.UNKNOWN.stored));
        batteryState = ColdBatteryState.next(previous, ColdBatteryState.kelvinTenths(celsiusTenths), percent);
        SharedPreferences.Editor editor = preferences.edit().putInt(BATTERY_STATE_KEY, batteryState.stored);
        if (!batteryState.subzero()) {
            // Windows CameraConfigState (normal start) writes IsSubzeroFTUShown = false: the next cold start shows it again.
            editor.putBoolean(SUBZERO_FTU_KEY, false);
        }
        editor.apply();
        if (batteryState.subzero()) {
            post(subzeroHint);
        }
    }

    private void showSubzeroHint() {
        if (!activity.isAppPaused() && isShown() && windowsUi) {
            showHint(FtuOverlayView.Page.SUBZERO);
        }
    }

    /** Windows Subzero photo/video states (Cold or Frozen battery). */
    public boolean isCold() {
        return batteryState.subzero();
    }

    private void stopBatteryMonitor() {
        removeCallbacks(subzeroHint);
        batteryCheckPending = false;
    }

    public void onActivityPaused() {
        if (remainingScreens) {
            if (!returningFromReview && reviewClickedAt >= 0
                    && SystemClock.uptimeMillis() - reviewClickedAt < 2000) {
                returningFromReview = true;
                WindowsScreens.log("gallery opened");
            }
            reviewClickedAt = -1;
            stopRemainingScreens();
            panoramaPreview.setState(PanoramaPreviewView.State.HIDDEN);
        }
        stopBatteryMonitor();
        stopOverlayCallbacks();
        disablePro();
        capture.setCountdown(false);
        resetFocus();
        resetZoom(null);
        info.clear();
    }

    @Override
    protected void onDetachedFromWindow() {
        onActivityPaused();
        super.onDetachedFromWindow();
    }

    private List<String> flashValues() {
        Preview preview = activity.getPreview();
        List<String> supported = preview.getSupportedFlashValues();
        List<String> values = new ArrayList<>();
        if (supported != null) {
            for (String value : supported) {
                if (!preview.isVideo() || Preview.isFlashSupportedForVideo(value)) {
                    values.add(value);
                }
            }
        }
        return values;
    }

    // ---- Stage 6: error overlay, first run, video trim ----

    private ErrorOverlayView errorOverlay;
    private SuspendedView suspended;
    private static final long SUSPENDED_DELAY_MS = 1500;
    /** Windows SuspendedPage: black page with the error message while the camera is unloaded (CameraSuspendedState). */
    private final Runnable suspendedCheck = this::checkSuspended;

    private boolean errorShown() {
        return errorOverlay != null && errorOverlay.getVisibility() == VISIBLE;
    }

    private void checkSuspended() {
        Preview p = activity.getPreview();
        if (activity.isAppPaused() || !isShown() || !isAttachedToWindow() || errorShown() || p == null) {
            return;
        }
        if (p.isOpeningCamera()) {
            postDelayed(suspendedCheck, SUSPENDED_DELAY_MS);
        } else if (p.openCameraFailed()) {
            if (suspended == null) {
                suspended = new SuspendedView(activity);
                addView(suspended, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            suspended.setMessage(activity.getText(R.string.win_WindowsCameraAppAlreadyRunningInAnotherWindowText));
            suspended.show();
        }
    }

    private void scheduleScreenTick(long delay) {
        removeCallbacks(screenTick);
        postDelayed(screenTick, delay);
    }

    private boolean savesPending() {
        return activity.getApplicationInterface().getImageSaver().getNRealImagesToSave() > 0;
    }

    private void showPanoramaSaving(boolean show) {
        if (show && panoramaSaving == null) {
            panoramaSaving = new TextView(activity);
            panoramaSaving.setBackgroundColor(0x80000000);
            panoramaSaving.setText(R.string.win_WindowsCameraPanoramaSaving);
            panoramaSaving.setTextColor(WinPalette.GLYPH);
            panoramaSaving.setTypeface(WinFonts.LIGHT.get(activity));
            panoramaSaving.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Epx.px(activity, 22));
            panoramaSaving.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            panoramaSaving.setIncludeFontPadding(false);
            panoramaSaving.setClickable(true);
            panoramaSaving.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
            // Under the capture button, which Windows does not dim.
            addView(panoramaSaving, indexOfChild(capture),
                    new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        if (show) {
            // Baseline 21 epx above the middle of the display.
            android.util.DisplayMetrics metrics = new android.util.DisplayMetrics();
            activity.getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
            getLocationOnScreen(overlayLocation);
            int top = Math.max(0, metrics.heightPixels / 2 - overlayLocation[1] - px(21)
                    + panoramaSaving.getPaint().getFontMetricsInt().ascent);
            if (panoramaSaving.getPaddingTop() != top) panoramaSaving.setPadding(0, top, 0, 0);
        }
        if (panoramaSaving != null) panoramaSaving.setVisibility(show ? VISIBLE : GONE);
    }

    private void observeAvailability(Preview preview) {
        if (availabilityManager != null || !preview.usingCamera2API()) return;
        CameraManager manager = activity.getSystemService(CameraManager.class);
        if (manager == null) return;
        try {
            manager.registerAvailabilityCallback(availabilityCallback, new Handler(Looper.getMainLooper()));
            availabilityManager = manager;
        } catch (RuntimeException e) {
            WindowsScreens.log("camera availability unavailable");
        }
    }

    private String selectedCameraId() {
        if (availabilityManager == null) return null;
        try {
            String[] ids = availabilityManager.getCameraIdList();
            int index = activity.getApplicationInterface().getCameraIdPref();
            return index >= 0 && index < ids.length ? ids[index] : null;
        } catch (CameraAccessException | RuntimeException e) {
            return null;
        }
    }

    private void cameraAvailabilityChanged(String id, boolean available) {
        if (availabilityManager == null || activity.isAppPaused()) return;
        availability.put(id, available);
        Preview preview = activity.getPreview();
        if (available && currentPage == WindowsScreensState.CameraPage.BUSY && preview != null
                && preview.openCameraFailed() && id.equals(selectedCameraId())) {
            WindowsScreens.log("camera retry after busy");
            preview.retryOpenCamera();
        }
    }

    private void updateRemainingScreens() {
        Preview preview = activity.getPreview();
        if (!windowsUi || activity.isCameraInBackground() || !isShown() || !isAttachedToWindow()
                || activity.isAppPaused() || preview == null) return;
        long now = SystemClock.uptimeMillis();
        boolean ready = preview.getCameraController() != null && preview.isPreviewStarted();
        if (ready && returningFromReview) {
            returningFromReview = false;
            WindowsScreens.log("gallery preview ready");
        }
        boolean failed = preview.openCameraFailed() && preview.hasPermissions();
        if (errorShown()) errorOverlay.setContentRotation(-preview.getDeviceOrientationDegrees());
        boolean waiting = !ready && (returningFromReview || preview.isOpeningCamera() || preview.isPreviewStarting());
        if ((waiting || failed) && cameraWaitStarted < 0) cameraWaitStarted = now;
        if (!waiting && !failed) cameraWaitStarted = -1;
        WindowsScreensState.CameraPage page = WindowsScreensState.cameraPage(errorShown(), failed,
                failed ? availability.get(selectedCameraId()) : null, waiting, now - cameraWaitStarted);
        if (page != currentPage) {
            WindowsScreens.log("camera page=" + page);
            currentPage = page;
        }
        if (page == WindowsScreensState.CameraPage.ERROR && !errorShown()) {
            showCameraError(R.string.win_WindowsCameraCameraInitExhaustedAllRetriesTitleText,
                    R.string.win_WindowsCameraCameraInitExhaustedAllRetriesMobileText);
        }
        if (page == WindowsScreensState.CameraPage.SUSPENDED || page == WindowsScreensState.CameraPage.BUSY) {
            if (suspended == null) {
                suspended = new SuspendedView(activity);
                addView(suspended, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
            }
            int message = page == WindowsScreensState.CameraPage.BUSY
                    ? R.string.win_WindowsCameraAppAlreadyRunningInAnotherWindowText
                    : R.string.win_WindowsCameraCameraUnavailableTitleText;
            if (suspended.getVisibility() != VISIBLE || suspendedMessage != message) {
                if (ftu != null) ftu.remove();
                suspendedMessage = message;
                suspended.setMessage(activity.getText(message));
                suspended.bringToFront();
                suspended.show();
            }
        } else if (suspended != null) {
            suspended.hide();
        }

        boolean queued = savesPending();
        if (panoramaStoppedAt >= 0 && !WindowsScreensState.panoramaFinishing(now - panoramaStoppedAt, queued)) {
            refresh();
            return;
        }
        boolean writing = sdDestination && (queued || preview.isVideoRecording());
        if (writing && sdCard == null) {
            sdCard = new SdCardIconView(activity);
            LayoutParams params = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                    Gravity.LEFT | Gravity.BOTTOM);
            params.leftMargin = Math.round(Epx.px(activity, 12));
            params.bottomMargin = Math.round(Epx.px(activity, 8));
            addView(sdCard, params);
        }
        if (sdCard != null) {
            sdCard.setRotation(iconRotation);
            sdCard.setWriting(writing && page == WindowsScreensState.CameraPage.VIEWFINDER);
        }
        if ((!ready && preview.hasPermissions()) || sdDestination || panoramaStoppedAt >= 0 || errorShown()) {
            scheduleScreenTick(100);
        }
    }

    private int suspendedMessage;

    private void stopRemainingScreens() {
        removeCallbacks(screenTick);
        if (availabilityManager != null) {
            availabilityManager.unregisterAvailabilityCallback(availabilityCallback);
            availabilityManager = null;
        }
        availability.clear();
        if (sdCard != null) sdCard.setWriting(false);
        if (ftu != null) ftu.remove();
        if (errorOverlay != null) errorOverlay.hide();
        if (suspended != null) suspended.hide();
        currentPage = WindowsScreensState.CameraPage.VIEWFINDER;
        cameraWaitStarted = -1;
        panoramaStoppedAt = -1;
        showPanoramaSaving(false);
    }

    /** Windows ErrorOverlay over the camera page; returns false when the Windows interface is off. */
    public boolean showError(int title, int text) {
        if (!windowsUi) {
            return false;
        }
        if (remainingScreens) {
            activity.runOnUiThread(() -> {
                if (!activity.isAppPaused() && isShown()) showCameraError(title, text);
            });
            return true;
        }
        showCameraError(title, text);
        return true;
    }

    private void showCameraError(int title, int text) {
        if (remainingScreens) {
            if (ftu != null) ftu.remove();
            showPanoramaSaving(false);
            WindowsScreens.log("camera error overlay");
        }
        if (errorOverlay == null) {
            errorOverlay = new ErrorOverlayView(activity);
            addView(errorOverlay, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
        // review 23.11 #9: An actual camera error takes priority over the suspended page.
        removeCallbacks(suspendedCheck);
        if (suspended != null) suspended.hide();
        errorOverlay.bringToFront();
        disablePro();
        errorOverlay.show(activity.getText(title), activity.getText(text));
        if (remainingScreens) {
            errorOverlay.setContentRotation(iconRotation);
            errorOverlay.setOnDismiss(() -> {
                Preview preview = activity.getPreview();
                cameraWaitStarted = -1;
                if (preview != null && !preview.isOpeningCamera() && !preview.isPreviewStarted()) {
                    if (preview.getCameraController() == null) preview.retryOpenCamera();
                    else activity.reopenCamera(true);
                }
                refresh();
            });
        }
    }

    /** Windows contextual first-use hint (FTUScreen), each kind shown once (ui-ftu-20261123). */
    public void showHint(FtuOverlayView.Page page) {
        if (windowsUi && getParent() instanceof android.view.ViewGroup) {
            if (!remainingScreens) {
                new FtuOverlayView(activity).show((ViewGroup) getParent(), page);
                return;
            }
            if (activity.isAppPaused() || errorShown() || (ftu != null && ftu.isShown())
                    || (suspended != null && suspended.getVisibility() == VISIBLE)) return;
            ftu = new FtuOverlayView(activity, true);
            if (ftu.show(this, page)) WindowsScreens.log("ftu show " + page.name());
        }
    }

    /** review 23.11 #8: Trim the app's last completed recording, including SAF videos. */
    private boolean trimLatestVideo() {
        Uri uri = activity.getApplicationInterface().getLastRecordedVideoUri();
        if (uri == null) {
            if (windowsUi) {
                info.showGuidance(R.string.lumia_trim_no_video);
            } else {
                Toast.makeText(activity, R.string.lumia_trim_no_video, Toast.LENGTH_SHORT).show();
            }
        } else {
            Intent intent = new Intent(activity, VideoTrimActivity.class).setData(uri);
            if ("content".equals(uri.getScheme())) {
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            activity.startActivity(intent);
        }
        return true;
    }

    // ---- Stage 4: focus indicator, self-timer arc, zoom slider ----

    private static final long FOCUS_HOLD_MS = 1000;   // Display a transient result for one second.
    private static final long VIEWFINDER_TICK_MS = 33; // Existing viewfinder cadence, also used for wp_ss_20261124_0059–0062.

    private void stage4Tick() {
        removeCallbacks(stage4Tick);
        Preview preview = activity.getPreview();
        if (activity.isAppPaused() || !isShown() || !isAttachedToWindow() || preview == null
                || preview.getCameraController() == null) {
            return;
        }
        if (panoramaPreview.isCapturing()) {
            if (remainingScreens && !activity.getApplicationInterface().getGyroSensor().isRecording()) {
                refresh();
                return;
            }
            panoramaPreview.invalidate();
            postDelayed(stage4Tick, VIEWFINDER_TICK_MS);
            return;
        }
        boolean onTimer = preview.isOnTimer();
        // Saves finish in the background: give the shutter back as soon as there is room again.
        if (saveQueueFull != saveQueueFull(preview,
                activity.getApplicationInterface().getGyroSensor().isRecording())) {
            refresh();
            return;
        }
        if (proReady != canUsePro(preview) || (timerDeadline != 0) != onTimer
                || (openItem != null && !dialMatchesCamera(preview))) {
            refreshPro();
        }
        capture.setCountdown(onTimer);
        if (zoomCamera != preview.getCameraController()) {
            resetFocus();
            resetZoom(preview.getCameraController());
        }
        long now = android.os.SystemClock.uptimeMillis();
        float ox = previewFrame.getX() - getX();
        float oy = previewFrame.getY() - getY();
        float scale = previewFrame.getScaleX();
        // A repeated shot can start a new countdown between two ticks.
        if (onTimer) {
            long deadline = preview.getCaptureTimerDeadlineUptimeMs();
            if (timerDeadline != deadline) {
                timerDeadline = deadline;
                boolean atFocus = preview.hasFocusArea();
                float x, y;
                if (atFocus) {
                    android.util.Pair<Integer, Integer> p = preview.getFocusPos();
                    x = ox + ViewfinderGeometry.scaleFromCenter(p.first, previewFrame.getWidth(), scale);
                    y = oy + ViewfinderGeometry.scaleFromCenter(p.second, previewFrame.getHeight(), scale);
                } else {
                    android.graphics.Point display = new android.graphics.Point();
                    activity.getWindowManager().getDefaultDisplay().getRealSize(display);
                    int[] location = new int[2];
                    getLocationOnScreen(location);
                    x = display.x / 2f - location[0];
                    y = display.y / 2f - location[1];
                }
                boolean samePoint = x == lastFocusX && y == lastFocusY;
                boolean recentSuccess = preview.isFocusRecentSuccess();
                boolean showLock = FocusIndicatorState.showCountdownLock(atFocus, recentSuccess, focusShown, samePoint);
                if (showLock && (focusShown != FocusIndicatorState.State.FOCUSED || !samePoint
                        || (recentSuccess && preview.getFocusCompleteTime() != lastFocusResult))) {
                    focus.show(x, y);
                    focus.setState(FocusIndicatorState.State.FOCUSED);
                    focusShown = FocusIndicatorState.State.FOCUSED;
                    lastFocusX = x;
                    lastFocusY = y;
                    lastFocusResult = preview.getFocusCompleteTime();
                    focusIdleSince = now;
                }
                focus.startTimer(x, y, deadline, preview.getCaptureTimerDurationMs(), showLock);
            }
        } else if (timerDeadline != 0) {
            timerDeadline = 0;
            focus.cancelTimer();
        }
        // Focus after a touch (Preview keeps the focus area).
        if (!onTimer) {
            FocusIndicatorState.State want = preview.isFocusWaiting() ? FocusIndicatorState.State.SEARCHING
                    : preview.isFocusRecentSuccess() ? FocusIndicatorState.State.FOCUSED
                    : preview.isFocusRecentFailure() ? FocusIndicatorState.State.FAILED : FocusIndicatorState.State.HIDDEN;
            if (want != FocusIndicatorState.State.HIDDEN) {
                float x = getWidth() / 2f, y = getHeight() / 2f;
                if (preview.hasFocusArea()) {
                    android.util.Pair<Integer, Integer> p = preview.getFocusPos();
                    x = ox + ViewfinderGeometry.scaleFromCenter(p.first, previewFrame.getWidth(), scale);
                    y = oy + ViewfinderGeometry.scaleFromCenter(p.second, previewFrame.getHeight(), scale);
                }
                // review 23.11 #14: A fast new result may arrive between ticks without SEARCHING.
                long result = preview.getFocusCompleteTime();
                boolean newResult = want != FocusIndicatorState.State.SEARCHING && result != lastFocusResult;
                boolean movePoint = x != lastFocusX || y != lastFocusY;
                if (movePoint || focusShown == FocusIndicatorState.State.HIDDEN
                        || (want == FocusIndicatorState.State.SEARCHING && want != focusShown)
                        || (newResult && want == focusShown)) {
                    focus.show(x, y);
                    lastFocusX = x;
                    lastFocusY = y;
                }
                if (want != focusShown || newResult || movePoint) {
                    focus.setState(want);
                    if (want == FocusIndicatorState.State.FOCUSED && focusShown == FocusIndicatorState.State.SEARCHING) {
                        activity.playWindowsSound(net.sourceforge.opencamera.WinSound.AF_LOCK);
                    }
                    focusIdleSince = now;
                    lastFocusResult = result;
                }
                focusShown = want;
            } else if (focusShown != FocusIndicatorState.State.HIDDEN
                    && !FocusIndicatorState.holdAfterResult(focusShown, preview.hasFocusArea())
                    && now - focusIdleSince >= FOCUS_HOLD_MS) {
                focus.hide();
                focusShown = FocusIndicatorState.State.HIDDEN;
            }
        }
        // device turned: rotate the icons in place, layout stays portrait (Windows; DAOrientation 500 ms)
        int target = -preview.getDeviceOrientationDegrees();
        if (target < -180) target += 360;
        if (target != iconRotation) {
            iconRotation = target;
            rotateIcons(target);
        }
        // review 23.11 #14: Reset the previous camera's slider and visibility on a module change.
        if (!preview.supportsZoom() && lastZoom != -1) {
            resetZoom(preview.getCameraController());
        }
        // zoom slider: shows while the zoom changes (pinch or slider), hides after 2 s
        if (preview.supportsZoom()) {
            int current = preview.getCameraController().getZoom();
            if (lastZoom == -1) {
                lastZoom = current;
                zoom.setRange(0, preview.getMaxZoom());
                zoom.setZoom(current);
            } else if (current != lastZoom) {
                lastZoom = current;
                zoomShownAt = now;
                zoom.setRange(0, preview.getMaxZoom());
                zoom.setZoom(current);
                if (zoom.getVisibility() != VISIBLE || zoom.getAlpha() < 1f) zoom.show();
            }
            boolean interacting = zoom.isInteracting();
            if (interacting) zoomShownAt = now;
            if (zoomShownAt > 0 && ZoomSliderState.shouldHide(interacting, now - zoomShownAt)) {
                zoomShownAt = 0;
                zoom.hide();
            }
        }
        postDelayed(stage4Tick, VIEWFINDER_TICK_MS);
    }

    private void resetFocus() {
        focus.hide();
        focusShown = FocusIndicatorState.State.HIDDEN;
        timerDeadline = 0;
    }

    private void resetZoom(CameraController camera) {
        zoomCamera = camera;
        lastZoom = -1;
        zoomShownAt = 0;
        zoom.hide();
    }

    private void rotateIcons(int degrees) {
        List<View> views = new ArrayList<>(Arrays.asList(capture, leftMode, rightMode, gallery, settings, pause,
                dashboard.flash, dashboard.rich, dashboard.timer, dashboard.slowMotion, front));
        views.addAll(Arrays.asList(dashboard.proItems));
        for (View v : views) {
            // review 23.11 #12: Animate to the nearest equivalent rotation.
            float current = v.getRotation();
            float delta = ((degrees - current) % 360f + 540f) % 360f - 180f;
            // DashboardButton.xaml: 0.5 s ExponentialEase EaseInOut.
            v.animate().rotation(current + delta).setDuration(ViewfinderMotion.ROTATION_MS)
                    .setInterpolator(ViewfinderMotion::easeInOut).start();
        }
        zoom.setGlyphRotation(degrees);
        info.setReadingRotation(degrees);
        dial.setLabelOrientation(degrees, true); // labels upright like the icons (clockwise degrees)
    }

    // ---- Pro mode ----

    private java.util.Map<String, String> storedPro(int id) {
        java.util.Map<String, String> stored = new java.util.HashMap<>();
        for (String key : new String[]{"wb", "iso", "shutter", "ev", "focus", "focus_position"}) {
            String value = preferences.getString(LumiaControls.key(id, key), null);
            if (value != null) {
                stored.put(key, value);
            }
        }
        return stored;
    }

    // review 23.11 #2: Neither an open dial nor a stale click may modify a busy camera.
    private boolean canUsePro(Preview preview) {
        return windowsUi && !activity.isAppPaused() && !activity.isCameraInBackground()
                && (!videoOperation || preview.isVideoRecording())
                && !errorShown() && ProCameraControls.supportsProMode(preview)
                && !activity.isCameraReconfiguring() && preview.isPreviewStarted() && !preview.isPreviewPaused()
                && !preview.isTakingPhotoOrOnTimer()
                && (preview.isVideo()
                        || activity.getApplicationInterface().getPhotoMode() != MyApplicationInterface.PhotoMode.Panorama)
                && !activity.getApplicationInterface().getGyroSensor().isRecording();
    }

    private boolean supportsProControl(Preview preview, ProDialSpec spec) {
        switch (spec) {
            case WHITE_BALANCE:
                List<String> whiteBalances = preview.getSupportedWhiteBalances();
                if (whiteBalances != null) {
                    for (int index = 1; index < spec.values.size(); index++) {
                        if (whiteBalances.contains(ProControlMapping.whiteBalance(index))) {
                            return true;
                        }
                    }
                }
                return false;
            case ISO:
                return !preview.isVideo() && preview.supportsISORange();
            case SHUTTER_SPEED:
                return !preview.isVideo() && preview.supportsISORange() && preview.supportsExposureTime();
            case EV:
                return preview.supportsExposures() && !preview.getCameraController().isManualISO();
            case FOCUS:
                List<String> focusModes = preview.getSupportedFocusValues();
                return preview.getCameraController().getFacing() != CameraController.Facing.FACING_FRONT
                        && focusModes != null && focusModes.contains(ProControlMapping.MANUAL_FOCUS)
                        && (!preview.isVideo() || ProControlMapping.videoAutoFocusMode(focusModes) != null)
                        && preview.getMinimumFocusDistance() > 0;
            default:
                return false;
        }
    }

    private void disablePro() {
        disablePro(false);
    }

    private void disablePro(boolean countdown) {
        proReady = false;
        closeDial();
        for (ProItemView item : dashboard.proItems) {
            item.setCountdown(countdown);
            item.setEnabled(false);
        }
    }

    private boolean capturing() {
        Preview preview = activity.getPreview();
        return preview != null && preview.isTakingPhoto();
    }

    /** True while a new photo would be refused because earlier ones are still being saved. */
    private boolean saveQueueFull(Preview preview, boolean panoramaActive) {
        return preview.getCameraController() != null && !preview.isVideo() && !panoramaActive
                && !preview.isTakingPhotoOrOnTimer() && !activity.getApplicationInterface().canTakeNewPhoto();
    }

    /** The save queue changed. */
    public void queueChanged() {
        Preview preview = activity.getPreview();
        if (preview != null && isShown() && !activity.isAppPaused() && saveQueueFull != saveQueueFull(preview,
                activity.getApplicationInterface().getGyroSensor().isRecording())) {
            refresh();
        }
    }

    private void refreshPro() {
        Preview preview = activity.getPreview();
        if (capturing() && preview.getCameraController() != null) {
            // Windows leaves the Pro rail as it is during a capture; openDial refuses meanwhile.
            proReady = false;
            closeDial();
            for (ProItemView item : dashboard.proItems) {
                item.setCountdown(false);
                item.setEnabled(supportsProControl(preview, item.spec));
            }
            return;
        }
        if (preview == null || !canUsePro(preview)) {
            disablePro(preview != null && preview.isOnTimer());
            return;
        }
        proReady = true;
        if (openItem != null && (!dialMatchesCamera(preview) || !supportsProControl(preview, openItem.spec))) {
            closeDial();
        }
        java.util.Map<String, String> stored = storedPro(preview.getCameraController().getCameraId());
        for (ProItemView item : dashboard.proItems) {
            if (item != openItem) {
                item.setValueIndex(ProDialBinding.index(item.spec, stored));
            }
            item.setCountdown(false);
            item.setEnabled(supportsProControl(preview, item.spec));
        }
    }

    // review 23.11 #7: Keep the dial tied to the controller and mode that opened it.
    private boolean dialMatchesCamera(Preview preview) {
        return dialCamera == preview.getCameraController() && dialVideo == preview.isVideo()
                && (dialVideo || dialPhotoMode == activity.getApplicationInterface().getPhotoMode());
    }

    private void openDial(ProItemView item) {
        Preview preview = activity.getPreview();
        if (preview == null || !canUsePro(preview) || !supportsProControl(preview, item.spec)) {
            return;
        }
        closeDial();
        dial.setSpec(item.spec);
        dialCamera = preview.getCameraController();
        dialVideo = preview.isVideo();
        dialPhotoMode = activity.getApplicationInterface().getPhotoMode();
        openItem = item;
        dialScrim.setVisibility(VISIBLE);
        dashboard.setActiveDial(item);
        dialAppliedIndex = ProDialBinding.index(item.spec, storedPro(dialCamera.getCameraId()));
        dial.setValueIndex(dialAppliedIndex);
        dial.setEnabled(true);
        dial.setVisibility(VISIBLE);
        dial.playVisibility(CurvedSliderState.Storyboard.BRING_IN);
        updateDialDock();
    }

    private void closeDial() {
        dialScrim.setVisibility(GONE);
        if (openItem != null) {
            openItem.setValueIndex(dialAppliedIndex);
            dashboard.setActiveDial(null);
            openItem = null;
            dialCamera = null;
            dial.setEnabled(false);
            dial.playVisibility(CurvedSliderState.Storyboard.BRING_OUT);
            updateDialDock();
        }
    }

    /** Apply live adjustments immediately. Photo mode changes use camera setup after release. */
    private void applyPro(ProDialSpec spec, int index, boolean commit) {
        Preview preview = activity.getPreview();
        if (preview == null || !canUsePro(preview) || !dialMatchesCamera(preview)
                || !supportsProControl(preview, spec)) {
            closeDial();
            return;
        }
        // review 23.11 #6: An unchanged release has no work to commit.
        if (index == dialAppliedIndex) {
            return;
        }
        boolean bothManual = index != 0 && dialAppliedIndex != 0;
        boolean live = spec == ProDialSpec.EV || (bothManual && spec != ProDialSpec.WHITE_BALANCE);
        // NOT 1:1 with Windows. Reapply a priority selection on release. The live
        // setters would turn the repeating request into a fully manual exposure.
        if ((spec == ProDialSpec.ISO || spec == ProDialSpec.SHUTTER_SPEED)
                && dialCamera instanceof CameraController2 && ((CameraController2) dialCamera).hasProExposure()) {
            live = false;
        }
        if (!live && !commit) {
            return;
        }
        java.util.Map<String, String> options = ProDialBinding.options(spec, index);
        if (spec == ProDialSpec.WHITE_BALANCE && !preview.getSupportedWhiteBalances().contains(options.get("wb"))) {
            return;
        }
        SharedPreferences.Editor editor = preferences.edit();
        for (java.util.Map.Entry<String, String> e : options.entrySet()) {
            editor.putString(LumiaControls.key(dialCamera.getCameraId(), e.getKey()), e.getValue());
        }
        editor.apply();
        dialAppliedIndex = index;
        if (live || (preview.isVideo() && spec == ProDialSpec.FOCUS)) {
            switch (spec) {
                case EV:
                    // review 23.11 #5: The native preference is an index at the active camera's step.
                    int nativeIndex = ProControlMapping.evIndex(Integer.parseInt(options.get("ev")),
                            preview.getExposureStep(), preview.getMinimumExposure(), preview.getMaximumExposure());
                    preview.setExposure(nativeIndex);
                    preferences.edit().putString(PreferenceKeys.ExposurePreferenceKey, String.valueOf(nativeIndex)).apply();
                    break;
                case ISO:
                    preview.setISO(ProControlMapping.iso(options.get("iso")));
                    break;
                case SHUTTER_SPEED:
                    preview.setExposureTime(ProControlMapping.shutterFromOption(options.get("shutter")));
                    break;
                case FOCUS:
                    if (!bothManual) {
                        String mode = index == 0
                                ? ProControlMapping.videoAutoFocusMode(preview.getSupportedFocusValues())
                                : ProControlMapping.MANUAL_FOCUS;
                        preview.updateFocus(mode, true, false);
                        if ("focus_mode_auto".equals(mode)) {
                            preview.requestAutoFocus();
                        }
                    }
                    if (index != 0) {
                        int percent = options.containsKey("focus_position")
                                ? Integer.parseInt(options.get("focus_position")) : 100;
                        preview.setFocusDistance(ProControlMapping.focusDistance(percent, preview.getMinimumFocusDistance()),
                                false, false);
                    }
                    break;
            }
        } else if (preview.isVideo()) {
            // Video dials update the active repeating request, including while recording.
            CameraController.SupportedValues balance = dialCamera.setWhiteBalance(options.get("wb"));
            if (balance != null) {
                activity.getApplicationInterface().setWhiteBalancePref(balance.selected_value);
            }
        } else {
            disablePro();
            activity.updateForSettings(true, "");
        }
    }

    private void cycleFlash() {
        List<String> values = flashValues();
        if (values.size() > 1) {
            Preview preview = activity.getPreview();
            int next = (values.indexOf(preview.getCurrentFlashValue()) + 1) % values.size();
            preview.updateFlash(values.get(next));
            dashboard.flash.pulse();
            // Windows caption (LensTitle) for the new flash state
            String v = values.get(next);
            info.showTitle(v.equals("flash_auto") ? R.string.win_NLNokiaCameraFlashAutoInfoText
                    : v.equals("flash_on") || v.equals("flash_torch") ? R.string.win_NLNokiaCameraFlashOnInfoText
                    : R.string.win_NLNokiaCameraFlashOffInfoText);
            activity.getMainUI().setPopupIcon();
            activity.getMainUI().destroyPopup();
            refresh();
        }
    }

    private void updateFlashIcon(String flash, boolean inVideo) {
        String[] values = getResources().getStringArray(R.array.flash_values);
        String[] descriptions = getResources().getStringArray(R.array.flash_entries);
        int index = Arrays.asList(values).indexOf(flash);
        if ("flash_auto".equals(flash) || "flash_frontscreen_auto".equals(flash)
                || "flash_red_eye".equals(flash)) {
            dashboard.flash.setGlyph(WinGlyphs.FLASH_AUTO);
        } else if ("flash_on".equals(flash) || "flash_torch".equals(flash)
                || "flash_frontscreen_on".equals(flash) || "flash_frontscreen_torch".equals(flash)) {
            dashboard.flash.setGlyph(WinGlyphs.FLASH_ON);
        } else {
            dashboard.flash.setGlyph(inVideo ? WinGlyphs.VIDEO_LIGHT_OFF : WinGlyphs.FLASH_OFF);
        }
        dashboard.flash.setContentDescription(index >= 0 ? descriptions[index]
                : activity.getString(R.string.win_NLNokiaCameraDashboardCustomSlotsFlashText));
    }

    private void cycleTimer() {
        String current = preferences.getString(PreferenceKeys.TimerPreferenceKey, "0");
        preferences.edit().putString(PreferenceKeys.TimerPreferenceKey, next(TIMER_VALUES, current)).apply();
        dashboard.timer.pulse();
        refresh();
        info.showTitle(dashboard.timer.getContentDescription());
    }

    private String richValue() {
        if (activity.getApplicationInterface().getPhotoMode() == MyApplicationInterface.PhotoMode.HDR) {
            return "on";
        }
        if (!preferences.getBoolean(LumiaWindowsArc.PREF_RICH_CAPTURE, true)
                || !LumiaWindowsArc.enabled(activity) || !activity.getPreview().usingCamera2API()) {
            return "off";
        }
        return LumiaControls.value(activity.getPreview().getCameraId(), "rich_capture", "auto");
    }

    private void cycleRichCapture() {
        Preview preview = activity.getPreview();
        boolean supportsAuto = LumiaWindowsArc.enabled(activity) && preview.usingCamera2API();
        boolean supportsHdr = activity.supportsHDR();
        String current = richValue();
        String value;
        if (supportsAuto && supportsHdr) {
            value = next(RICH_VALUES, current);
        } else {
            value = "off".equals(current) ? (supportsAuto ? "auto" : "on") : "off";
        }
        String oldMode = preferences.getString(PreferenceKeys.PhotoModePreferenceKey, "preference_photo_mode_std");
        // With re16.richon "on" is the Windows Rich Capture On: the 3A decides per scene in the
        // standard photo mode. Without it "on" stays the forced HDR photo mode.
        boolean richOn = "on".equals(value) && supportsAuto && LumiaWindowsArc.richOn();
        String newMode = "on".equals(value) && !richOn ? "preference_photo_mode_hdr" : "preference_photo_mode_std";
        SharedPreferences.Editor editor = preferences.edit()
                .putString(LumiaControls.key(preview.getCameraId(), "rich_capture"), value)
                .putString(PreferenceKeys.PhotoModePreferenceKey, newMode);
        if ("auto".equals(value) || richOn) {
            editor.putBoolean(LumiaWindowsArc.PREF_RICH_CAPTURE, true);
        }
        editor.apply();

        if (!"off".equals(value)) {
            // Windows ShowRichCaptureFtu: HDR text or Rich HDR text with jit_rich_capture.png
            showHint("on".equals(value) ? FtuOverlayView.Page.HDR : FtuOverlayView.Page.RICH_HDR);
        }
        dashboard.rich.pulse();
        int label = RICH_LABELS[Arrays.asList(RICH_VALUES).indexOf(value)];
        if (!oldMode.equals(newMode)) {
            activity.updateForSettings(true, activity.getString(label));
        } else {
            info.showTitle(label);
        }
        refresh();
    }

    private static String next(String[] values, String current) {
        return values[(Arrays.asList(values).indexOf(current) + 1) % values.length];
    }
}
