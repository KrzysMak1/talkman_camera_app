/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.List;

/** Rear talkman still autofocus, using preview contrast and the existing guarded scale API.
 *  Deliberately does not write firmware, raw I2C registers or calibration data.
 *  Camera callbacks and lens changes run serially. Close/cancel invalidates late callbacks.
 */
@SuppressWarnings("deprecation")
public final class LumiaContrastFocus {
    public interface Callback { void complete(boolean success); }
    private static final String TAG="LumiaContrastAF";
    private static final int[] COARSE={0,12,25,37,50,62,75,87,100};
    private final Camera camera;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private Callback callback;
    private boolean running, closed, ownsLens, oldAeLock, aeSupported, changedAeLock;
    private String oldMode;
    private int generation, width, height, position, index, stage, frames;
    private int[] roi, positions;
    private double best, worst, verification;
    private int bestPosition;
    private final double[] scores=new double[3];
    private final boolean[] usable=new boolean[3];
    private long started, acceptAfter, moveStarted;
    private double reportedScale=Double.NaN;
    private JSONArray samples;
    private JSONObject report;

    public LumiaContrastFocus(Camera camera) { this.camera=camera; }

    public static boolean requested(int cameraId) {
        // Retained as an opt-in diagnostic. Native AF uses the corrected module calibration.
        if(cameraId!=0 || !"talkman".equals(android.os.Build.DEVICE) || LumiaControls.prefs()==null ||
            !LumiaControls.prefs().getBoolean("lumia_rear_contrast_af_enabled",false) ||
            LumiaControls.prefs().getBoolean(PreferenceKeys.IsVideoPreferenceKey,false)) return false;
        String mode=LumiaControls.prefs().getString(PreferenceKeys.getFocusPreferenceKey(0,false),"focus_mode_auto");
        return "focus_mode_auto".equals(mode) || "focus_mode_macro".equals(mode);
    }
    public synchronized boolean ownsLens() { return ownsLens; }

    /** False means unsupported; the caller may use the ordinary native AF implementation. */
    public synchronized boolean start(Callback cb) {
        if(closed) return false;
        Camera.Parameters p;
        try {
            p=camera.getParameters();
            String modes=p.get("manual-focus-modes");
            if(modes==null || !java.util.Arrays.asList(modes.split(",")).contains("scale-mode") ||
                p.getPreviewFormat()!=ImageFormat.NV21) return false;
            if(!ownsLens && !Camera.Parameters.FOCUS_MODE_AUTO.equals(p.getFocusMode()) &&
                !Camera.Parameters.FOCUS_MODE_MACRO.equals(p.getFocusMode())) return false;
        } catch(RuntimeException e) { return false; }
        cancel(true);
        try {
            p=camera.getParameters();
            oldMode=p.getFocusMode(); aeSupported=p.isAutoExposureLockSupported();
            oldAeLock=aeSupported && p.getAutoExposureLock();
            Camera.Size size=p.getPreviewSize(); width=size.width; height=size.height;
            roi=focusRoi(p,width,height);
            camera.cancelAutoFocus();
            changedAeLock=false;
            callback=cb; running=true; ownsLens=false; generation++;
            started=SystemClock.elapsedRealtime(); samples=new JSONArray(); report=new JSONObject();
            report.put("engine","preview-contrast-v2").put("preview_width",width).put("preview_height",height)
                .put("roi",new JSONArray(roi)).put("safe_scale_min",0).put("safe_scale_max",100);
            best=-1; worst=Double.POSITIVE_INFINITY; bestPosition=0; position=-1; stage=-1; index=0; positions=COARSE;
            int token=generation;
            handler.postDelayed(()->timeout(token),18000);
            // Let exposure settle before judging the scene or locking AE. A dark initial
            // frame must not freeze exposure for the entire search.
            frames=-1; acceptAfter=SystemClock.elapsedRealtime()+450;
            int bytes=(int)(((long)width*height*ImageFormat.getBitsPerPixel(ImageFormat.NV21)+7)/8);
            camera.setPreviewCallbackWithBuffer((data,cam)-> {
                if(Looper.myLooper()==Looper.getMainLooper()) receive(data,token);
                else handler.post(()->receive(data,token));
            });
            camera.addCallbackBuffer(new byte[bytes]); camera.addCallbackBuffer(new byte[bytes]);
        } catch(Exception e) {
            Log.e(TAG,"Cannot begin contrast AF",e);
            if(callback==null) callback=cb;
            running=true; finish(false,"start-error");
        }
        return true;
    }
    private static int[] focusRoi(Camera.Parameters p,int w,int h) {
        // Stock Windows EACA default AF window: 20% wide, 35% high.
        int cx=w/2, cy=h/2, rw=Math.max(32,w/5), rh=Math.max(32,h*35/100);
        List<Camera.Area> areas=p.getFocusAreas();
        if(areas!=null && !areas.isEmpty()) {
            android.graphics.Rect r=areas.get(0).rect;
            cx=(r.centerX()+1000)*w/2000; cy=(r.centerY()+1000)*h/2000;
        }
        cx=Math.max(rw/2,Math.min(w-rw/2,cx)); cy=Math.max(rh/2,Math.min(h-rh/2,cy));
        return new int[]{cx-rw/2,cy-rh/2,cx+rw/2,cy+rh/2};
    }
    private synchronized void timeout(int token) {
        if(running && token==generation) finish(false,"timeout");
    }
    private void move(int target) {
        if(target<0 || target>100) throw new IllegalArgumentException("focus scale");
        position=target; frames=-2; // drain queued frames before measuring three independent frames
        reportedScale=Double.NaN;
        try {
            Camera.Parameters p=camera.getParameters();
            p.setFocusMode("manual"); p.set("manual-focus-pos-type","2");
            p.set("manual-focus-position",target); camera.setParameters(p);
            ownsLens=true;
            // Stock lens settle is 20 ms; HAL commands and preview buffers are asynchronous.
            // Wait beyond the actuator delay and drain two frames, then check HAL readback.
            moveStarted=SystemClock.elapsedRealtime(); acceptAfter=moveStarted+80;
            Log.i(TAG,"request scale="+target+" stage="+stage);
        } catch(RuntimeException e) { Log.e(TAG,"Lens command rejected",e); finish(false,"lens-error"); }
    }
    private synchronized void receive(byte[] data,int token) {
        if(!running || token!=generation || closed) return;
        if(data==null) { finish(false,"preview-buffer-error"); return; }
        onFrame(data,token);
        if(running && token==generation && !closed) {
            try { camera.addCallbackBuffer(data); }
            catch(RuntimeException e) { finish(false,"preview-error"); }
        }
    }
    private synchronized void onFrame(byte[] data,int token) {
        if(!running || token!=generation || closed) return;
        if(SystemClock.elapsedRealtime()<acceptAfter) return;
        if(frames<0) { frames++; return; }
        if(stage>=0) {
            try {
                String value=camera.getParameters().get("cur-focus-scale");
                reportedScale=value==null?Double.NaN:Double.parseDouble(value);
            } catch(RuntimeException e) { reportedScale=Double.NaN; }
            if(Double.isFinite(reportedScale) && Math.abs(reportedScale-position)>2) {
                frames=0;
                if(SystemClock.elapsedRealtime()-moveStarted>1200) finish(false,"lens-readback-timeout");
                return;
            }
        }
        LumiaFocusMetric.Sample sample=LumiaFocusMetric.measure(data,width,height,roi);
        scores[frames]=sample.score; usable[frames]=sample.usable; frames++;
        if(frames<3) return;
        double score=LumiaFocusMetric.median(scores[0],scores[1],scores[2]);
        boolean valid=(usable[0]?1:0)+(usable[1]?1:0)+(usable[2]?1:0)>=2;
        try {
            JSONObject row=new JSONObject().put("scale",position).put("stage",stage)
                .put("score",score).put("usable",valid).put("mean",sample.mean)
                .put("variance",sample.variance).put("clipped",sample.clipped);
            row.put("reported_scale",Double.isFinite(reportedScale)?reportedScale:JSONObject.NULL);
            samples.put(row);
        } catch(Exception e) { Log.w(TAG,"Diagnostic sample unavailable",e); }
        if(stage==-1) {
            if(!valid) { finish(false,"insufficient-contrast-before-search"); return; }
            try {
                if(aeSupported && !oldAeLock) {
                    Camera.Parameters p=camera.getParameters(); p.setAutoExposureLock(true);
                    camera.setParameters(p); changedAeLock=true;
                }
            } catch(RuntimeException e) { finish(false,"ae-lock-error"); return; }
            stage=0; move(positions[0]); return;
        }
        if(stage==2) {
            verification=score;
            boolean success=valid && LumiaFocusMetric.confident(best,worst,verification);
            finish(success,success?"complete":(valid?"ambiguous-peak":"unusable-verification")); return;
        }
        if(valid) {
            if(score>best) { best=score; bestPosition=position; }
            worst=Math.min(worst,score);
        }
        index++;
        if(index<positions.length) { move(positions[index]); return; }
        if(best<0) { finish(false,"insufficient-contrast"); return; }
        if(stage==0) {
            stage=1; index=0; positions=LumiaFocusMetric.refine(bestPosition);
            // Choose from fresh refinement measurements, not an older coarse outlier.
            best=-1; move(positions[0]);
        } else {
            stage=2; move(bestPosition); // validate after returning to the actual selected lens position
        }
    }
    private void restoreExposure() {
        if(!changedAeLock) return;
        try {
            Camera.Parameters p=camera.getParameters();
            p.setAutoExposureLock(oldAeLock); camera.setParameters(p);
            changedAeLock=false;
        } catch(RuntimeException e) { Log.w(TAG,"Could not restore AE lock",e); }
    }
    private void finish(boolean success,String reason) {
        if(!running) return;
        running=false; generation++; handler.removeCallbacksAndMessages(null);
        try { camera.setPreviewCallbackWithBuffer(null); } catch(RuntimeException ignored) { }
        if(ownsLens && best<0 && oldMode!=null) {
            // A dark/flat scene supplies no lens estimate; do not leave the last search endpoint selected.
            try { Camera.Parameters p=camera.getParameters(); p.setFocusMode(oldMode); camera.setParameters(p); ownsLens=false; }
            catch(RuntimeException ignored) { }
        }
        // Do not cancel native AF here: that can reset the selected lens before the JPEG.
        restoreExposure();
        try {
            if(report==null) report=new JSONObject();
            report.put("success",success).put("reason",reason).put("elapsed_ms",SystemClock.elapsedRealtime()-started)
                .put("selected_scale",ownsLens?(stage==2?bestPosition:position):JSONObject.NULL)
                .put("holding_manual_lens",ownsLens).put("samples",samples==null?new JSONArray():samples);
            LumiaControls.prefs().edit().putString("lumia_rear_af_last",report.toString()).apply();
            Log.i(TAG,report.toString());
        } catch(Exception e) { Log.w(TAG,"Could not save AF diagnostic",e); }
        Callback cb=callback; callback=null;
        if(cb!=null) cb.complete(success);
    }
    /** Cancelling never delivers a stale AF callback that might trigger a photo. */
    public synchronized void cancel(boolean restoreMode) {
        generation++; handler.removeCallbacksAndMessages(null);
        if(running || ownsLens) {
            boolean wasRunning=running;
            running=false; callback=null;
            try { camera.setPreviewCallbackWithBuffer(null); } catch(RuntimeException ignored) { }
            if(wasRunning) restoreExposure();
            if(restoreMode && ownsLens && oldMode!=null) {
                try { Camera.Parameters p=camera.getParameters(); p.setFocusMode(oldMode); camera.setParameters(p); }
                catch(RuntimeException e) { Log.w(TAG,"Could not restore focus mode",e); }
            }
        }
        ownsLens=false;
    }
    public synchronized void close() { cancel(false); closed=true; }
}
