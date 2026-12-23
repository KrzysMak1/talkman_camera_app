/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.hardware.Camera;
import android.os.Handler;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Arrays;
import java.util.List;

/** Lumia controls are applied only when backed by a real, safe Camera1 path. */
@SuppressWarnings("deprecation")
public final class LumiaControls {
    private static Context context;
    private static SharedPreferences prefs;
    private static JSONArray catalogue;
    private static final String TAG = "LumiaControls";
    public static void init(Context c) {
        context = c.getApplicationContext();
        prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (!prefs.getBoolean("lumia_initialised", false))
            prefs.edit().putBoolean("lumia_initialised", true)
                .putString(PreferenceKeys.CameraAPIPreferenceKey, PreferenceKeys.CameraAPIPreferenceDefault)
                .putString(PreferenceKeys.SaveLocationPreferenceKey, "LumiaCamera")
                .putString("preference_grid", "preference_grid_none").apply();
        /* Windows processes every still with the original ARC; that path needs
         * Camera2 (same-frame RAW). One-time switch of the JPEG format. */
        if (!prefs.getBoolean("lumia_windows_arc_migrated", false)) {
            SharedPreferences.Editor e = prefs.edit().putBoolean("lumia_windows_arc_migrated", true);
            if (LumiaWindowsArc.enabled(context))
                e.putString(PreferenceKeys.CameraAPIPreferenceKey, "preference_camera_api_camera2");
            e.apply();
        }
        applyFocusLight();
    }

    /** R20 "Ostrość — oświetlenie" -> CameraController2 (rear module only has the LED). */
    static void applyFocusLight() {
        net.sourceforge.opencamera.cameracontroller.CameraController2.lumiaFocusLight = value(0, "focus_light", "flash");
    }
    public static SharedPreferences prefs() { return prefs; }
    private static final Object nativeCameraOpenLock = new Object();
    private static volatile boolean nativeCameraOpenFailed;

    private static final boolean hasOpenLegacy = findOpenLegacy() != null;

    private static java.lang.reflect.Method findOpenLegacy() {
        try {
            return Camera.class.getMethod("openLegacy", int.class, int.class);
        } catch (NoSuchMethodException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    /** True on talkman when "Camera1" could only be the platform shim without the vendor parameters:
     *  Camera.openLegacy is missing, or it failed while the camera itself was free. Always false up to
     *  Android 12L (19.1): there a failed open must not switch the app to the Android 17 code. */
    public static boolean nativeHal1Unavailable() {
        return "talkman".equals(android.os.Build.DEVICE)
                && android.os.Build.VERSION.SDK_INT > android.os.Build.VERSION_CODES.S_V2
                && (!hasOpenLegacy || nativeCameraOpenFailed);
    }

    /** Prefer native HAL1 on talkman while the ROM supports it. */
    public static Camera openCamera(int id) {
        if ("talkman".equals(android.os.Build.DEVICE)) {
            synchronized (nativeCameraOpenLock) {
                if (!nativeCameraOpenFailed) {
                    java.lang.reflect.Method openLegacy = findOpenLegacy();
                    Exception failure = null;
                    // A second attempt: the camera may just have been released by another client.
                    for (int attempt = 0; openLegacy != null && attempt < 2; attempt++) {
                        try {
                            Camera camera = (Camera) openLegacy.invoke(null, id, 0x100);
                            if (camera == null) {
                                throw new IllegalStateException("Camera.openLegacy returned null");
                            }
                            Log.i(TAG, "Native Camera1 opened id=" + id);
                            return camera;
                        } catch (ReflectiveOperationException | RuntimeException e) {
                            failure = e;
                        }
                    }
                    Log.w(TAG, "Native Camera1 open failed, using Camera.open", failure);
                    // Throws when the camera is not available at all; native HAL1 is tried again then.
                    Camera camera = Camera.open(id);
                    nativeCameraOpenFailed = true;
                    return camera;
                }
            }
        }
        return Camera.open(id);
    }
    public static boolean nativeRawAvailable(int id) {
        try {
            android.hardware.camera2.CameraManager m=(android.hardware.camera2.CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
            android.hardware.camera2.CameraCharacteristics c=m.getCameraCharacteristics(String.valueOf(id));
            if(c.get(android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)==android.hardware.camera2.CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY)return false;
            int[] caps=c.get(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);boolean raw=false;
            for(int cap:caps)if(cap==android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)raw=true;
            if(!raw)return false;
            android.hardware.camera2.params.StreamConfigurationMap map=c.get(android.hardware.camera2.CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            android.util.Size[] normal=map.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR),high=map.getHighResolutionOutputSizes(android.graphics.ImageFormat.RAW_SENSOR);
            return normal!=null&&normal.length>0||high!=null&&high.length>0;
        } catch(Exception e){return false;}
    }
    /** True when Camera2 has to apply the options which otherwise only the native Camera1 path applies.
     *  Off while native HAL1 works (19.1), unless persist.debug.lumia.c2_controls is set. */
    public static boolean camera2Controls() {
        return "talkman".equals(android.os.Build.DEVICE)
                && (nativeHal1Unavailable() || LumiaWindowsArc.flag("persist.debug.lumia.c2_controls"));
    }

    public static void noteCamera2Open(int id) {
        if(prefs==null)return;
        prefs.edit().putInt("lumia_last_camera",id).apply();
        if(camera2Controls())storeCamera2Capabilities(id);
    }

    private static void storeCamera2Capabilities(int id) {
        try {
            android.hardware.camera2.CameraManager m=(android.hardware.camera2.CameraManager)context.getSystemService(Context.CAMERA_SERVICE);
            android.hardware.camera2.CameraCharacteristics c=m.getCameraCharacteristics(String.valueOf(id));
            android.util.Range<Long> time=c.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE);
            android.util.Range<Integer> ev=c.get(android.hardware.camera2.CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE);
            android.util.Range<Integer> iso=c.get(android.hardware.camera2.CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);
            boolean kelvin=false;
            for(android.hardware.camera2.CaptureRequest.Key<?> key:c.getAvailableCaptureRequestKeys())
                if("org.lineageos.lumia.camera.kelvin".equals(key.getName()))kelvin=true;
            boolean off=false,post=false;
            int[] awb=c.get(android.hardware.camera2.CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES);
            if(awb!=null)for(int mode:awb)off|=mode==android.hardware.camera2.CameraCharacteristics.CONTROL_AWB_MODE_OFF;
            int[] abilities=c.get(android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
            if(abilities!=null)for(int a:abilities)post|=a==android.hardware.camera2.CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING;
            prefs.edit().putString("lumia_caps_"+id,new JSONObject(LumiaCameraApi.capabilities(
                    time==null?null:time.getLower(),time==null?null:time.getUpper(),
                    ev==null?null:ev.getLower(),ev==null?null:ev.getUpper(),
                    iso==null?null:iso.getLower(),iso==null?null:iso.getUpper(),
                    c.get(android.hardware.camera2.CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM),
                    kelvin,off&&post)).toString()).apply();
        } catch(Exception e) { Log.w(TAG,"Camera2 capabilities unavailable",e); }
    }

    /** True if the stored driver capabilities list this manual white balance mode. */
    public static boolean manualWhiteBalance(int id, String mode) {
        return csv(caps(id).optString("manual-wb-modes"),mode);
    }

    public static boolean rearStillAutoMode(int id) {
        if(id!=0 || !"talkman".equals(android.os.Build.DEVICE) || prefs==null ||
            prefs.getBoolean(PreferenceKeys.IsVideoPreferenceKey,false)) return false;
        String mode=prefs.getString(PreferenceKeys.getFocusPreferenceKey(0,false),"focus_mode_auto");
        return "focus_mode_auto".equals(mode) || "focus_mode_macro".equals(mode);
    }
    public static void recordNativeAutoFocus(int id, boolean success, long elapsed) {
        if(id!=0 || !"talkman".equals(android.os.Build.DEVICE) || prefs==null) return;
        try {
            JSONObject result=new JSONObject().put("engine","native-CAF")
                .put("success",success).put("elapsed_ms",elapsed)
                .put("completed_uptime_ms",android.os.SystemClock.elapsedRealtime())
                .put("timestamp_ms",System.currentTimeMillis());
            prefs.edit().putString("lumia_rear_native_af_last",result.toString()).apply();
            Log.i("LumiaNativeAF",result.toString());
        } catch(Exception e) { Log.w(TAG,"AF diagnostic unavailable",e); }
    }
    public static void recordRearCapture(Camera camera, int id) {
        if(id!=0 || !"talkman".equals(android.os.Build.DEVICE) || prefs==null) return;
        try {
            Camera.Parameters p=camera.getParameters();
            JSONObject entry=new JSONObject().put("timestamp_ms",System.currentTimeMillis())
                .put("requested_uptime_ms",android.os.SystemClock.elapsedRealtime())
                .put("focus_mode",p.getFocusMode()).put("EV_index",p.getExposureCompensation())
                .put("native_AF_last",new JSONObject(prefs.getString("lumia_rear_native_af_last","{}")));
            for(String key:new String[]{"cur-focus-scale","cur-focus-diopter","cur-exposure-time","cur-iso","iso","denoise","sharpness"})
                entry.put(key,p.get(key)==null?JSONObject.NULL:p.get(key));
            JSONArray history=new JSONArray(prefs.getString("lumia_rear_capture_history","[]"));
            JSONArray kept=new JSONArray();
            for(int n=Math.max(0,history.length()-19);n<history.length();n++) kept.put(history.get(n));
            kept.put(entry);prefs.edit().putString("lumia_rear_capture_history",kept.toString()).apply();
            Log.i("LumiaRearCapture",entry.toString());
        } catch(Exception e) { Log.w(TAG,"Capture diagnostic unavailable",e); }
    }
    public static String key(int id, String name) { return "lumia_" + id + "_" + name; }
    public static String value(int id, JSONObject f) {
        if("format".equals(f.optString("id"))) {
            String raw=prefs.getString(PreferenceKeys.RawPreferenceKey,"preference_raw_no");
            return "preference_raw_only".equals(raw)?"dng":"preference_raw_yes".equals(raw)?"jpeg-dng":"jpeg";
        }
        String own=key(id,f.optString("id"));
        if(prefs.contains(own))return prefs.getString(own,f.optString("default"));
        String nativeKey=f.optString("native_key","").replace("{cam}",String.valueOf(id));
        if("iso".equals(f.optString("id")))nativeKey=PreferenceKeys.ISOPreferenceKey;
        if("ev".equals(f.optString("id")))nativeKey=PreferenceKeys.ExposurePreferenceKey;
        if("wb".equals(f.optString("id")))nativeKey=PreferenceKeys.WhiteBalancePreferenceKey;
        Object nativeValue=prefs.getAll().get(nativeKey);
        if(nativeValue!=null){
            String v=nativeValue.toString();JSONArray options=f.optJSONArray("values");
            for(int n=0;n<options.length();n++)if(v.equals(options.optJSONObject(n).optString("value")))return v;
        }
        return f.optString("default");
    }
    public static String value(int id, String name, String def) { return prefs.getString(key(id, name), def); }
    public static JSONArray features() {
        if (catalogue == null) {
            try (InputStream in = context.getAssets().open("lumia_features.json")) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
                while ((n = in.read(b)) != -1) out.write(b, 0, n);
                catalogue = new JSONArray(out.toString("UTF-8"));
            } catch (Exception e) { throw new IllegalStateException("Lumia catalogue unavailable", e); }
        }
        return catalogue;
    }
    private static JSONObject caps(int id) {
        try { return new JSONObject(prefs.getString("lumia_caps_" + id, "{}")); }
        catch (Exception e) { return new JSONObject(); }
    }
    private static boolean csv(String source, String wanted) {
        return source != null && Arrays.asList(source.split(",")).contains(wanted);
    }
    /** null means a usable path exists; it is not a claim of Windows image quality. */
    public static String unavailable(JSONObject f, int id, String v) {
        String scope=f.optString("scope"), name=f.optString("id"), impl=f.optString("implementation");
        if (("rear".equals(scope) && id!=0) || ("front".equals(scope) && id!=1))
            return "Nie dotyczy tego modułu aparatu";
        String status = LumiaFeatureStatus.forImplementation(impl);
        if (status != null) return status;
        if ("storage".equals(name) && "sdcard".equals(v) && !hasPortableCard())
            return "Android nie udostępnia obecnie przenośnej karty SD";
        if ("format".equals(name) && !"jpeg".equals(v) && !nativeRawAvailable(id)) return "System nie udostępnia obecnie natywnego zapisu RAW";
        if ("video_fps".equals(name) && !"default".equals(v) && Integer.parseInt(v)>30)
            return "Wymaga integracji szybkiego nagrywania";
        if ("video_resolution".equals(name) && id==1 && "8".equals(v)) return "Przedni aparat nie obsługuje 4K";
        if ("resolution".equals(name) && id==1 && ("8".equals(v)||"20".equals(v))) return "Przedni moduł ma maksymalnie 5 MP";
        if ("metering".equals(name) && !"frame-average".equals(v) && camera2Controls() && nativeHal1Unavailable())
            return "Ten system nie pozwala wybrać trybu pomiaru światła (wymaga natywnego Camera1)";
        JSONObject c=caps(id);
        if ("iso".equals(name) && c.has("iso-values") && !csv(c.optString("iso-values"), v))
            return "Ta wartość ISO nie jest udostępniona przez sterownik";
        if ("shutter".equals(name)) {
            double ms=Double.parseDouble(v);
            if (ms>(id==0?4000:1000)) return "Czas poza zweryfikowanym zakresem tego modułu";
            if (ms>0 && (ms<c.optDouble("min-exposure-time",0) || ms>c.optDouble("max-exposure-time",1000)))
                return "Czas poza zakresem zgłaszanym dla tego modułu";
        }
        if ("ev".equals(name) && c.has("max-exposure-compensation")) {
            int n=Integer.parseInt(v);
            if (n<c.optInt("min-exposure-compensation") || n>c.optInt("max-exposure-compensation")) return "EV poza zakresem tego sterownika";
        }
        if ("zoom".equals(name) && c.has("zoom-ratios")) {
            String[] ratios=c.optString("zoom-ratios").split(",");
            if (Double.parseDouble(v)*100>Integer.parseInt(ratios[ratios.length-1])) return "Zoom poza zakresem modułu";
        }
        if (("kelvin".equals(name)||("wb".equals(name)&&"kelvin".equals(v))) && !csv(c.optString("manual-wb-modes"),"color-temperature"))
            return "Sterownik tego modułu nie udostępnia obecnie oryginalnego trybu Kelvin";
        if ("touch_focus".equals(name) && id==1) return "Przedni moduł ma stałą ostrość";
        return null;
    }
    public static boolean hasPortableCard() {
        android.os.storage.StorageManager storage=(android.os.storage.StorageManager)context.getSystemService(Context.STORAGE_SERVICE);
        for(android.os.storage.StorageVolume volume:storage.getStorageVolumes())
            if(volume.isRemovable()&&volume.getUuid()!=null&&android.os.Environment.MEDIA_MOUNTED.equals(volume.getState()))return true;
        return false;
    }
    public static String label(JSONObject f, String value) {
        JSONArray values=f.optJSONArray("values");
        for(int i=0;i<values.length();i++) {JSONObject x=values.optJSONObject(i);if(value.equals(x.optString("value")))return x.optString("label");}
        return value;
    }
    private static String nativeWhiteBalance(String value) {
        if("kelvin".equals(value))return camera2Selected(prefs.getString(PreferenceKeys.CameraAPIPreferenceKey,"preference_camera_api_old"))?"manual":"auto";
        return "rgb-unity".equals(value)?"auto":value;
    }
    private static boolean camera2Selected(String stored) {
        return LumiaCameraApi.useCamera2(true, stored, nativeHal1Unavailable());
    }
    /** Apply native UI preferences before Preview reads them, never send inactive choices. */
    public static void onSelection(int id, JSONObject f, String v) {
        if(unavailable(f,id,v)!=null)return;
        String name=f.optString("id"), nativeKey=f.optString("native_key","");
        SharedPreferences.Editor e=prefs.edit();
        if("native".equals(f.optString("implementation"))&&!nativeKey.isEmpty()&&!"null".equals(nativeKey)) {
            nativeKey=nativeKey.replace("{cam}",String.valueOf(id));
            if("boolean".equals(f.optString("kind")))e.putBoolean(nativeKey,Boolean.parseBoolean(v));else e.putString(nativeKey,v);
        }
        if("format".equals(name)) {
            e.putString(PreferenceKeys.CameraAPIPreferenceKey,"jpeg".equals(v)&&!LumiaWindowsArc.enabled(context)?"preference_camera_api_old":"preference_camera_api_camera2");
            e.putString(PreferenceKeys.RawPreferenceKey,"dng".equals(v)?"preference_raw_only":"jpeg-dng".equals(v)?"preference_raw_yes":"preference_raw_no");
            if("kelvin".equals(value(id,"wb","auto")))e.putString(PreferenceKeys.WhiteBalancePreferenceKey,"jpeg".equals(v)&&!nativeHal1Unavailable()?"auto":"manual");
        }
        if("iso".equals(name))e.putString(PreferenceKeys.ISOPreferenceKey,v);
        if("ev".equals(name))e.putString(PreferenceKeys.ExposurePreferenceKey,v);
        if("wb".equals(name))e.putString(PreferenceKeys.WhiteBalancePreferenceKey,nativeWhiteBalance(v));
        if("kelvin".equals(name)){e.putString(key(id,"wb"),"kelvin");e.putString(PreferenceKeys.WhiteBalancePreferenceKey,nativeWhiteBalance("kelvin"));e.putInt(PreferenceKeys.WhiteBalanceTemperaturePreferenceKey,Integer.parseInt(v));}
        if("video_fps".equals(name))e.putString(PreferenceKeys.getVideoFPSPreferenceKey(id,null),v);
        if("focus_light".equals(name))net.sourceforge.opencamera.cameracontroller.CameraController2.lumiaFocusLight=v;
        if(id==0&&("focus".equals(name)||"video_focus".equals(name)))
            e.putString(PreferenceKeys.getFocusPreferenceKey(id,"video_focus".equals(name)),"focus_mode_"+("manual".equals(v)?"locked":v.replace('-','_')));
        e.apply();
    }
    public static void onCameraOpen(Camera camera, int id) {
        try {
            Camera.Parameters p=camera.getParameters(); JSONObject c=new JSONObject();
            for(String name:new String[]{"iso-values","manual-exposure-modes","manual-focus-modes","manual-wb-modes","min-exposure-time","max-exposure-time","min-exposure-compensation","max-exposure-compensation","picture-size-values","video-size-values","zoom-ratios"})
                if(p.get(name)!=null)c.put(name,p.get(name));
            prefs.edit().putString("lumia_caps_"+id,c.toString()).putInt("lumia_last_camera",id).apply();
            List<int[]> sizes=new java.util.ArrayList<>();
            for(Camera.Size size:p.getSupportedPictureSizes())sizes.add(new int[]{size.width,size.height});
            applyStoredSelections(id,sizes);
        }catch(Exception error){Log.e(TAG,"Failed to prepare real camera controls",error);}
    }
    /** Writes the stored per-module selections into the preferences which Preview reads.
     *  sizes: {width, height} of the still sizes the camera offers. */
    public static void applyStoredSelections(int id, List<int[]> sizes) {
        SharedPreferences.Editor e=prefs.edit();
        JSONArray list=features();
        for(int i=0;i<list.length();i++) {
            JSONObject f=list.optJSONObject(i); String v=value(id,f), name=f.optString("id"), nativeKey=f.optString("native_key","");
            if(prefs.contains(key(id,name)) && "native".equals(f.optString("implementation")) && !nativeKey.isEmpty() && !"null".equals(nativeKey) && !"touch".equals(f.optString("kind")) && unavailable(f,id,v)==null) {
                nativeKey=nativeKey.replace("{cam}",String.valueOf(id));
                if("boolean".equals(f.optString("kind")))e.putBoolean(nativeKey,Boolean.parseBoolean(v));else e.putString(nativeKey,v);
            }
            if(prefs.contains(key(id,name))){
                if("iso".equals(name))e.putString(PreferenceKeys.ISOPreferenceKey, unavailable(f,id,v)==null?v:"auto");
                if("ev".equals(name))e.putString(PreferenceKeys.ExposurePreferenceKey,unavailable(f,id,v)==null?v:"0");
                if("wb".equals(name))e.putString(PreferenceKeys.WhiteBalancePreferenceKey,nativeWhiteBalance(v));
                if("video_fps".equals(name))e.putString(PreferenceKeys.getVideoFPSPreferenceKey(id,null),unavailable(f,id,v)==null?v:"default");
            }
        }
        String focus=value(id,"focus","auto");
        String mode="manual".equals(focus)?"focus_mode_locked":"focus_mode_"+focus.replace('-','_');
        if(id==0) {
            if(prefs.contains(key(id,"focus")))e.putString(PreferenceKeys.getFocusPreferenceKey(id,false),mode);
            String video=value(id,"video_focus","continuous-video");
            if(prefs.contains(key(id,"video_focus")))e.putString(PreferenceKeys.getFocusPreferenceKey(id,true),"focus_mode_"+("manual".equals(video)?"locked":video.replace('-','_')));
        }
        int[] best=LumiaCameraApi.pictureSize(value(id,"aspect","4:3"),value(id,"resolution","full"),id,sizes);
        if(best!=null&&(prefs.contains(key(id,"aspect"))||prefs.contains(key(id,"resolution"))||!prefs.contains(PreferenceKeys.getResolutionPreferenceKey(id,null))))e.putString(PreferenceKeys.getResolutionPreferenceKey(id,null),best[0]+" "+best[1]);
        e.apply();
    }
    public static void beforePreview(Camera camera, int id) {
        if(!"talkman".equals(android.os.Build.DEVICE))return;
        try {
            Camera.Parameters p=camera.getParameters();boolean changed=false;
            String ms=value(id,"shutter","0");double time=Double.parseDouble(ms);
            if(prefs.contains(key(id,"shutter"))&&time>=0&&time<=(id==0?4000:1000)&&csv(p.get("manual-exposure-modes"),"exp-time-priority")){p.set("exposure-time",ms);changed=true;}
            String meter=value(id,"metering","frame-average");if(prefs.contains(key(id,"metering"))&&csv(p.get("auto-exposure-values"),meter)){p.set("auto-exposure",meter);changed=true;}
            if(prefs.contains(key(id,"ae_lock"))&&p.isAutoExposureLockSupported()){p.setAutoExposureLock(Boolean.parseBoolean(value(id,"ae_lock","false")));changed=true;}
            if(prefs.contains(key(id,"awb_lock"))&&p.isAutoWhiteBalanceLockSupported()){p.setAutoWhiteBalanceLock(Boolean.parseBoolean(value(id,"awb_lock","false")));changed=true;}
            double zoom=Double.parseDouble(value(id,"zoom","1"));
            if(prefs.contains(key(id,"zoom"))&&p.isZoomSupported()) {
                List<Integer> ratios=p.getZoomRatios();int best=0;
                for(int i=1;i<ratios.size();i++)if(Math.abs(ratios.get(i)-zoom*100)<Math.abs(ratios.get(best)-zoom*100))best=i;
                if(zoom*100<=ratios.get(ratios.size()-1)){p.setZoom(best);changed=true;}
            }
            if(!changed)return;
            camera.setParameters(p);
            prefs.edit().putString("lumia_apply_"+id,"Podstawowe ustawienia przyjęte przez sterownik").apply();
        }catch(RuntimeException error){prefs.edit().putString("lumia_apply_"+id,"Sterownik odrzucił część ustawień; wróć do Auto").apply();Log.e(TAG,"Camera rejected controls",error);}
    }
    public static void afterPreview(final Camera camera, final int id) {
        if(!"talkman".equals(android.os.Build.DEVICE))return;
        final boolean rgb="rgb-unity".equals(value(id,"wb","auto"));
        final boolean kelvin="kelvin".equals(value(id,"wb","auto"));
        final boolean focus=id==0&&"manual".equals(value(id,"focus","auto"));
        final boolean videoFocus=id==0&&prefs.getBoolean(PreferenceKeys.IsVideoPreferenceKey,false)&&"manual".equals(value(id,"video_focus","continuous-video"));
        if(!rgb&&!kelvin&&!focus&&!videoFocus)return;
        // These controls must follow the first real frame and actuator initialisation.
        camera.setOneShotPreviewCallback((data, cam)-> {
            if(data==null)return;
            try {
                Camera.Parameters p=cam.getParameters();
                if(rgb&&csv(p.get("manual-wb-modes"),"rbgb-gains")) {
                    p.setWhiteBalance("manual");p.set("manual-wb-type","1");p.set("manual-wb-value","1,1,1");
                }
                if(kelvin&&csv(p.get("manual-wb-modes"),"color-temperature")) {
                    int temperature=Integer.parseInt(value(id,"kelvin","5500"));
                    temperature=Math.max(2300,Math.min(7500,temperature)); // Windows driver range
                    p.setWhiteBalance("manual");p.set("manual-wb-type","0");p.set("manual-wb-value",Integer.toString(temperature));
                }
                if((focus||videoFocus)&&csv(p.get("manual-focus-modes"),"scale-mode")) {
                    int position=Integer.parseInt(value(id,"focus_position","50"));
                    if(position<0||position>100)throw new IllegalArgumentException("focus range");
                    p.setFocusMode("manual");p.set("manual-focus-pos-type","2");p.set("manual-focus-position",position);
                }
                cam.setParameters(p);
                prefs.edit().putString("lumia_apply_"+id,"Ustawienia ręczne przyjęte po pierwszej klatce").apply();
            }catch(RuntimeException error){prefs.edit().putString("lumia_apply_"+id,"Sterownik odrzucił ustawienie ręczne").apply();Log.e(TAG,"Manual control rejected",error);}
        });
    }
    public static void addSettingsEntry(PreferenceFragment fragment) {
        Preference p=new Preference(fragment.getActivity());p.setTitle("Lumia 950 — wszystkie opcje Windows");
        p.setSummary("Tylny i przedni aparat · dostępne ustawienia i funkcje do przywrócenia");p.setOrder(-1000);
        p.setOnPreferenceClickListener(x->{fragment.startActivity(new Intent(fragment.getActivity(),LumiaOptionsActivity.class));return true;});
        fragment.getPreferenceScreen().addPreference(p);
    }
    public static void installShortcut(Activity activity) {
        ViewGroup content=activity.findViewById(android.R.id.content);
        if(content==null||content.findViewWithTag("lumia-shortcut")!=null)return;
        // Windows UI: no extra button on the viewfinder (options stay in Settings, first entry)
        if("windows".equals(prefs().getString("lumia_ui","windows")))return;
        Button b=new Button(activity);b.setTag("lumia-shortcut");b.setText("LUMIA • OPCJE");b.setTextSize(12);b.setTextColor(0xffffffff);b.setBackgroundColor(0xc80067a3);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,ViewGroup.LayoutParams.WRAP_CONTENT,Gravity.TOP|Gravity.RIGHT);
        lp.topMargin=(int)(80*activity.getResources().getDisplayMetrics().density);
        lp.rightMargin=(int)(8*activity.getResources().getDisplayMetrics().density);
        b.setOnClickListener(v->activity.startActivity(new Intent(activity,LumiaOptionsActivity.class)));
        content.addView(b,lp);
    }
}
