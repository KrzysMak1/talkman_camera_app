// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

/** R27: Windows Lumia Camera video limits and stop dialogs (texts from the Windows app, PL/EN).
 *
 * Windows (Microsoft.CameraApp.WP.dll): MediaCapture RecordLimitationExceeded -> CaptureLimitErrorState with
 * WindowsCameraVideoCaptureExceeded{Time,FileSize}Limit; PhoneCallManager -> ...InterruptedByPhoneCall and
 * ...RecordingDuringCallError; MediaCapture thermal state -> NLNokiaCameraThermalDialog; critical battery
 * (Windows.Phone.Devices.Power.Battery) -> NLNokiaCameraLowBatteryDialog. Videos are limited to 3 hours.
 *
 * Android side: a 1 s tick while recording checks the call state (AudioManager mode, no phone permission needed),
 * PowerManager thermal status (>= SEVERE) and the battery (<= 5 %, the AOSP critical level, not charging).
 */
public class LumiaVideoLimits {
    private static final String TAG = "LumiaVideoLimits";
    public static final long WINDOWS_MAX_DURATION_MS = 3L * 3600 * 1000;
    static final int CRITICAL_BATTERY_PERCENT = 5;          // AOSP config_criticalBatteryWarningLevel
    static final int THERMAL_STATUS_SEVERE = 3;              // PowerManager.THERMAL_STATUS_SEVERE
    static final int MODE_IN_CALL = 2;                       // AudioManager.MODE_IN_CALL

    public enum Reason { NONE, PHONE_CALL, THERMAL, LOW_BATTERY }

    /** Max video duration for the preference value; "0" (Open Camera: unlimited) is the Windows 3 h limit. */
    public static long maxDurationMs(String pref) {
        long s;
        try {
            s = Long.parseLong(pref);
        }
        catch(NumberFormatException e) {
            s = 0;
        }
        return s > 0 ? s * 1000 : WINDOWS_MAX_DURATION_MS;
    }

    public static boolean usesWindowsDuration(String pref) {
        return maxDurationMs(pref) == WINDOWS_MAX_DURATION_MS && !"10800".equals(pref);
    }

    /** Why recording has to stop now (Windows order: call, thermal, battery). batteryPercent < 0 = unknown. */
    public static Reason stopReason(int audioMode, int batteryPercent, boolean charging, int thermalStatus) {
        if( audioMode == MODE_IN_CALL )
            return Reason.PHONE_CALL;
        if( thermalStatus >= THERMAL_STATUS_SEVERE )
            return Reason.THERMAL;
        if( batteryPercent >= 0 && batteryPercent <= CRITICAL_BATTERY_PERCENT && !charging )
            return Reason.LOW_BATTERY;
        return Reason.NONE;
    }

    // ---- dialogs ----

    public static void show(Activity a, int titleRes, int textRes) {
        if( a == null || a.isFinishing() )
            return;
        a.runOnUiThread(() -> {
            try {
                new AlertDialog.Builder(a)
                        .setTitle(titleRes)
                        .setMessage(a.getString(textRes).trim())
                        .setPositiveButton(R.string.win_WindowsCameraVideoCaptureInterruptedByPhoneCallCloseButtonText, null)
                        .show();
            }
            catch(RuntimeException e) {
                Log.e(TAG, "dialog failed", e);
            }
        });
    }

    public static void showTimeLimit(Activity a) {
        show(a, R.string.win_WindowsCameraVideoCaptureExceededTimeLimitTitleText, R.string.win_WindowsCameraVideoCaptureExceededTimeLimitText);
    }

    public static void showFileSizeLimit(Activity a) {
        show(a, R.string.win_WindowsCameraVideoCaptureExceededFileSizeLimitTitleText, R.string.win_WindowsCameraVideoCaptureExceededFileSizeLimitText);
    }

    public static void showCallBlocksStart(Activity a) {
        show(a, R.string.win_WindowsCameraVideoRecordingDuringCallErrorTitleText, R.string.win_WindowsCameraVideoRecordingDuringCallErrorText);
    }

    public static void showFailed(Activity a) {
        show(a, R.string.win_WindowsCameraVideoCaptureInterruptedByPhoneCallTitleText, R.string.win_WindowsCameraVideoCaptureFailedText);
    }

    static void showStop(Activity a, Reason r) {
        switch( r ) {
            case PHONE_CALL:
                show(a, R.string.win_WindowsCameraVideoCaptureInterruptedByPhoneCallTitleText, R.string.win_WindowsCameraVideoCaptureInterruptedByPhoneCallText);
                break;
            case THERMAL:
                show(a, R.string.win_NLNokiaCameraThermalDialogTitleText, R.string.win_NLNokiaCameraThermalDialogText);
                break;
            case LOW_BATTERY:
                show(a, R.string.win_NLNokiaCameraLowBatteryDialogTitleText, R.string.win_NLNokiaCameraLowBatteryDialogText);
                break;
            default:
                break;
        }
    }

    // ---- device state ----

    public static boolean inCall(Context c) {
        AudioManager am = (AudioManager)c.getSystemService(Context.AUDIO_SERVICE);
        return am != null && am.getMode() == MODE_IN_CALL;
    }

    static Reason currentReason(Context c) {
        int mode = 0;
        AudioManager am = (AudioManager)c.getSystemService(Context.AUDIO_SERVICE);
        if( am != null )
            mode = am.getMode();
        int thermal = 0;
        if( Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ) {
            PowerManager pm = (PowerManager)c.getSystemService(Context.POWER_SERVICE);
            if( pm != null )
                thermal = pm.getCurrentThermalStatus();
        }
        int pct = -1;
        boolean charging = false;
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if( b != null ) {
            int level = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), scale = b.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            if( level >= 0 && scale > 0 )
                pct = level * 100 / scale;
            charging = b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0;
        }
        return stopReason(mode, pct, charging, thermal);
    }

    // ---- guard while recording ----

    private static Handler handler;
    private static Runnable tick;

    /** Starts the 1 s check; stops the recording and shows the Windows dialog when a stop reason appears. */
    public static void startGuard(MainActivity a) {
        stopGuard();
        if( handler == null )
            handler = new Handler(Looper.getMainLooper());
        tick = new Runnable() {
            @Override
            public void run() {
                if( a.isFinishing() || a.getPreview() == null || !a.getPreview().isVideoRecording() ) {
                    tick = null;
                    return;
                }
                Reason r;
                try {
                    r = currentReason(a);
                }
                catch(RuntimeException e) {
                    Log.e(TAG, "state check failed", e);
                    r = Reason.NONE;
                }
                if( r != Reason.NONE ) {
                    Log.d(TAG, "stopping video: " + r);
                    tick = null;
                    a.getPreview().stopVideo(false);
                    showStop(a, r);
                    return;
                }
                handler.postDelayed(this, 1000);
            }
        };
        handler.postDelayed(tick, 1000);
    }

    public static void stopGuard() {
        if( tick != null && handler != null ) {
            handler.removeCallbacks(tick);
            tick = null;
        }
    }
}
