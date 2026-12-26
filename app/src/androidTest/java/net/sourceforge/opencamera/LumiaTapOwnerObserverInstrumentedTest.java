// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.app.Activity;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.util.Log;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.cameracontroller.CameraController2;
import net.sourceforge.opencamera.preview.ApplicationInterface;
import net.sourceforge.opencamera.preview.Preview;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Collection;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

/** Owner-deliberate observation only. Never opens an Activity, injects a tap/key,
 * sets a preference/property, triggers a capture, reads an image, or saves data. */
@RunWith(AndroidJUnit4.class)
public final class LumiaTapOwnerObserverInstrumentedTest {
    private static final String TAG = "LumiaTapOwner";
    private static final long FOREGROUND_WAIT_MS=45000, BASELINE_STABLE_MS=500;
    private static final long SAMPLE_MS=100, MAIN_SAMPLE_TIMEOUT_MS=1000;
    private static final String FLAG="persist.debug.lumia.tap_roi_release";
    private static final String CAF="focus_mode_continuous_picture", AUTO="focus_mode_auto";

    /** Read actual currently resumed app and existing request-builder accessors on the main thread.
     * Only region presence is retained; no coordinates, images, or exposure values. */
    private static LumiaTapObservation.Sample sample(boolean releaseExpected) {
        Collection<Activity> activities=ActivityLifecycleMonitorRegistry.getInstance()
                .getActivitiesInStage(Stage.RESUMED);
        if (activities.size()!=1) return null;
        Activity resumed=activities.iterator().next();
        if (!(resumed instanceof MainActivity) || !resumed.hasWindowFocus() ||
                resumed.isFinishing() || resumed.isDestroyed()) return null;
        MainActivity activity=(MainActivity)resumed;
        Preview preview=activity.getPreview();
        MyApplicationInterface app=activity.getApplicationInterface();
        if (preview==null || app==null || !preview.isPreviewStarted()) return null;
        CameraController controller=preview.getCameraController();
        if (!(controller instanceof CameraController2)) return null;
        boolean scope="talkman".equals(Build.DEVICE) &&
                LumiaWindowsArc.flag(FLAG)==releaseExpected &&
                controller.getCameraId()==0 && app.getCameraIdSPhysicalPref()==null &&
                !controller.isCameraExtension() && !activity.isCameraInBackground() &&
                !preview.isVideo() && !preview.isPreviewPaused() &&
                !app.isPreviewInBackground() && !preview.isTakingPhotoOrOnTimer() &&
                !app.getFaceDetectionPref() && preview.getMaxNumFocusAreas()>0 &&
                !preview.isExposureLocked() && !preview.isWhiteBalanceLocked() &&
                CameraController.ISO_DEFAULT.equals(app.getISOPref()) &&
                "flash_off".equals(controller.getFlashValue()) &&
                CAF.equals(preview.getCurrentFocusValue()) &&
                preview.getSupportedFocusValues()!=null && preview.getSupportedFocusValues().contains(AUTO) &&
                !app.getTouchCapturePref() && !app.getDoubleTapCapturePref() &&
                app.getRawPref()==ApplicationInterface.RawPref.RAWPREF_JPEG_ONLY &&
                "preference_image_format_jpeg".equals(PreferenceManager.getDefaultSharedPreferences(activity)
                    .getString(PreferenceKeys.ImageFormatPreferenceKey,"preference_image_format_jpeg")) &&
                app.getPhotoMode()==MyApplicationInterface.PhotoMode.Standard &&
                !activity.isWindowsCameraUi() && !LumiaWindowsArc.enabled(activity) &&
                !LumiaWindowsArc.richCaptureActive && !LumiaWindowsArc.fnfActive;
        if (!scope) return null;
        List<CameraController.Area> af=controller.getFocusAreas();
        List<CameraController.Area> ae=controller.getMeteringAreas();
        String mode=controller.getFocusValue();
        return new LumiaTapObservation.Sample(activity,controller,true,
                preview.count_cameraAutoFocus,preview.count_cameraTakePicture,
                preview.getFocusCompleteTime(),SystemClock.elapsedRealtime(),
                preview.isFocusWaiting(),preview.isFocusRecentSuccess(),preview.isFocusRecentFailure(),
                preview.hasFocusArea(),af!=null&&!af.isEmpty(),ae!=null&&!ae.isEmpty(),
                AUTO.equals(mode),CAF.equals(mode));
    }

    /** Bounded main-thread read; no UI action and no unbounded runOnMainSync wait. */
    private static LumiaTapObservation.Sample boundedSample(boolean expected) throws InterruptedException {
        AtomicReference<LumiaTapObservation.Sample> value=new AtomicReference<>();
        AtomicReference<Boolean> failed=new AtomicReference<>(false);
        CountDownLatch done=new CountDownLatch(1);
        Handler handler=new Handler(Looper.getMainLooper());
        Runnable read=() -> {
            try { value.set(sample(expected)); }
            catch (RuntimeException e) { failed.set(true); } // no device/private exception text
            finally { done.countDown(); }
        };
        assertTrue("main-thread read not scheduled",handler.post(read));
        if (!done.await(MAIN_SAMPLE_TIMEOUT_MS,TimeUnit.MILLISECONDS)) {
            handler.removeCallbacks(read);
            fail("main-thread observation deadline");
        }
        assertFalse("ordinary app state could not be read",failed.get());
        return value.get();
    }

    @Test public void observeOwnerTapBuilderRelease() throws InterruptedException {
        String arg=InstrumentationRegistry.getArguments().getString("lumiaTapObserver");
        // Default connected suites must not begin observation or access the app.
        Assume.assumeTrue("explicit owner tap observation only",arg!=null);
        assertTrue("lumiaTapObserver must be on or off","on".equals(arg)||"off".equals(arg));
        boolean expected="on".equals(arg);
        assertEquals("requires Talkman","talkman",Build.DEVICE);
        // OFF is the getter's effective false, including its read-failure fallback.
        assertEquals("effective app flag does not match intended A/B mode",
                expected,LumiaWindowsArc.flag(FLAG));

        Log.i(TAG,"WAIT: owner's foreground ordinary stock preview; do not tap yet");
        long deadline=SystemClock.elapsedRealtime()+FOREGROUND_WAIT_MS;
        LumiaTapObservation.Sample first=null,baseline=null;
        while (SystemClock.elapsedRealtime()<=deadline) {
            LumiaTapObservation.Sample s=boundedSample(expected);
            if (s!=null && s.baselineReady()) {
                if (first==null || !s.stableBaseline(first)) first=s;
                else if (s.observed-first.observed>=BASELINE_STABLE_MS) { baseline=s; break; }
            } else first=null;
            Thread.sleep(SAMPLE_MS);
        }
        assertNotNull("no eligible stable owner-foreground ordinary preview before deadline",baseline);
        Log.i(TAG,"READY: owner single tap only on neutral target; do not use shutter or keys");

        LumiaTapObservation observation=new LumiaTapObservation(baseline,expected);
        long end=SystemClock.elapsedRealtime()+LumiaTapObservation.TAP_WAIT_MS+
                LumiaTapObservation.AF_WAIT_MS+2*LumiaTapObservation.RESET_WAIT_MS;
        while (!observation.terminal() && SystemClock.elapsedRealtime()<=end) {
            observation.observe(boundedSample(expected));
            if (!observation.terminal()) Thread.sleep(SAMPLE_MS);
        }
        assertEquals("owner observation not accepted: "+observation.reason(),
                LumiaTapObservation.State.PASS,observation.state());
        Log.i(TAG,"PASS: one fresh successful AF and stable expected CAF/ROI request-builder state");
    }
}
