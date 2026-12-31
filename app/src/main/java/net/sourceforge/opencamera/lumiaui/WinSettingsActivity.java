// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Size;
import android.view.MenuItem;
import android.view.View;
import android.window.OnBackInvokedDispatcher;

import net.sourceforge.opencamera.LumiaControls;
import net.sourceforge.opencamera.MainActivity;
import net.sourceforge.opencamera.PreferenceKeys;
import net.sourceforge.opencamera.R;
import net.sourceforge.opencamera.cameracontroller.CameraController;
import net.sourceforge.opencamera.preview.Preview;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.function.Function;

/** The Lumia settings stack for the active camera. */
@SuppressWarnings("deprecation")
public final class WinSettingsActivity extends Activity {
    private static final String UI = "lumia_ui";
    private static final String CAMERA = "camera", PHYSICAL = "physical", SIZES = "sizes";
    private static final String STABILIZATION = "stabilization";
    private static final String ANTIBANDING = "antibanding";
    private static final String ISSUES_URL = "https://github.com/KrzysMak1/talkman_camera_app/issues";
    // SettingsMenuControl.xaml SlideInOut storyboards; the length is read from blok8.mp4 (about 6 frames).
    private static final long SLIDE_MS = 250;
    private static final int SELECT_FOLDER = 70;
    private static final float LANDSCAPE_PANEL_WIDTH = 320f; // wp_ss_20261124_0051

    private final Map<String, JSONObject> features = new LinkedHashMap<>();
    private SharedPreferences prefs;
    private int camera;
    private String physical;
    private List<String> pictureSizes;
    private WinSettingsView panel;
    private boolean slideIn;
    private boolean closing;

    public static void start(Activity activity) {
        Intent intent = new Intent(activity, WinSettingsActivity.class);
        if (activity instanceof MainActivity) {
            MainActivity main = (MainActivity) activity;
            Preview preview = main.getPreview();
            intent.putExtra(CAMERA, main.getApplicationInterface().getCameraIdPref());
            intent.putExtra(PHYSICAL, main.getApplicationInterface().getCameraIdSPhysicalPref());
            if (preview != null && preview.getCameraController() != null) {
                intent.putExtra(CAMERA, preview.getCameraId());
                intent.putExtra(STABILIZATION, preview.supportsVideoStabilization());
                List<String> antibanding = preview.getSupportedAntiBanding();
                if (antibanding != null) intent.putStringArrayListExtra(ANTIBANDING, new ArrayList<>(antibanding));
                List<CameraController.Size> sizes = preview.getSupportedPictureSizes(false);
                if (sizes != null) {
                    ArrayList<String> dimensions = new ArrayList<>();
                    for (CameraController.Size size : sizes) dimensions.add(size.width + " " + size.height);
                    intent.putStringArrayListExtra(SIZES, dimensions);
                }
            }
        }
        activity.startActivity(intent);
        activity.overridePendingTransition(0, 0); // the panel slides in by itself
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = LumiaControls.prefs();
        camera = getIntent().getIntExtra(CAMERA,
                state == null ? prefs.getInt("lumia_last_camera", 0) : state.getInt(CAMERA));
        physical = getIntent().getStringExtra(PHYSICAL);
        pictureSizes = getIntent().getStringArrayListExtra(SIZES);
        if (pictureSizes == null) pictureSizes = Collections.emptyList();
        JSONArray list = LumiaControls.features();
        for (int i = 0; i < list.length(); i++) {
            JSONObject feature = list.optJSONObject(i);
            if (feature != null) features.put(feature.optString("id"), feature);
        }
        setTitle(R.string.win_NLNokiaCameraMenuSettingsLabelText);
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::finish);
        }
        slideIn = state == null;
        render(state == null ? 0 : state.getInt("scroll"));
    }

    /** Slide the panel out first; the portrait panel leaves downwards, the landscape one to the right. */
    @Override public void finish() {
        if (closing) return;
        if (panel == null || !panel.isAttachedToWindow()) {
            super.finish();
            overridePendingTransition(0, 0);
            return;
        }
        closing = true;
        panel.dismissPopup();
        boolean landscape = landscape();
        panel.animate().cancel();
        panel.animate().translationX(landscape ? panel.getWidth() : 0)
                .translationY(landscape ? 0 : panel.getHeight())
                .setInterpolator(WinSettingsModel::easeOut).setDuration(SLIDE_MS)
                .withEndAction(() -> {
                    super.finish();
                    overridePendingTransition(0, 0);
                });
    }

    private boolean landscape() {
        return getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    private void slideIn(boolean landscape) {
        final View shown = panel;
        shown.setVisibility(View.INVISIBLE);
        shown.post(() -> {
            shown.setTranslationX(landscape ? shown.getWidth() : 0);
            shown.setTranslationY(landscape ? 0 : shown.getHeight());
            shown.setVisibility(View.VISIBLE);
            shown.animate().translationX(0).translationY(0)
                    .setInterpolator(WinSettingsModel::easeOut).setDuration(SLIDE_MS);
        });
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt(CAMERA, camera);
        state.putInt("scroll", panel.scrollPosition());
    }

    @Override protected void onStop() {
        panel.dismissPopup();
        if (closing) super.finish(); // left while the panel was still sliding out
        super.onStop();
    }

    private void reload() {
        render(panel.scrollPosition());
    }

    private void render(int scrollPosition) {
        boolean landscape = landscape();
        panel = new WinSettingsView(this);
        android.widget.FrameLayout host = new android.widget.FrameLayout(this);
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                landscape ? Math.round(Epx.px(this, LANDSCAPE_PANEL_WIDTH)) : android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT, android.view.Gravity.RIGHT);
        host.addView(panel, lp);
        // SettingsMenuControl CloseButton: a tap beside the landscape panel closes the settings.
        host.setOnClickListener(v -> finish());
        panel.setClickable(true);
        if (slideIn) {
            slideIn = false;
            slideIn(landscape);
        }
        net.sourceforge.opencamera.LumiaSystemBars.pad(host);
        setContentView(host);
        panel.body(getText(R.string.win_NLNokiaCameraMenuLensesText), 20, 0, false, false);
        panel.body(getText(R.string.win_WindowsCameraMenuLensesDescriptionText), 0, 0, true, false);
        panel.link(getString(R.string.win_NLNokiaCameraMenuLensesLinkText),
                v -> message(R.string.lumia_settings_destination_unavailable));
        windowsCombo("camera_button_hold", R.string.win_NLNokiaCameraHWKeyBehaviourTitleText, 12,
                Arrays.asList("video", "burst", "off"),
                R.string.win_NLNokiaCameraHWKeyBehaviourLongPressVideoText,
                R.string.win_NLNokiaCameraHWKeyBehaviourLongPressBurstText,
                R.string.win_NLNokiaCameraHWKeyBehaviourLongPressSingleText);

        panel.heading(getText(R.string.win_NLNokiaCameraSettingsPhotosTitleText));
        List<String> aspects = Arrays.asList("16:9", "4:3");
        combo(R.string.win_NLNokiaCameraAspectRatioText, 0, aspect(), aspects, s -> s, this::setAspect);
        windowsCombo("grid", R.string.win_NLNokiaCameraViewfindGridText, WinSettingsView.CONTROL_GAP,
                Arrays.asList("preference_grid_none", "preference_grid_3x3", "preference_grid_phi_3x3",
                        "preference_grid_crosshair", "preference_grid_lumia_square"),
                R.string.win_NLNokiaCameraViewfindGridOffText, R.string.win_NLNokiaCameraRuleOfThirdsText,
                R.string.win_NLNokiaCameraGoldenRatioText, R.string.win_NLNokiaCameraCrosshairsText,
                R.string.win_NLNokiaCameraSquareText);
        if (camera == 0) {
            combo(R.string.win_NLNokiaCameraDualCaptureText, WinSettingsView.CONTROL_GAP,
                    WinSettingsModel.photoSelection(value("resolution"), value("format")),
                    WinSettingsModel.PHOTO_CHOICES, this::photoLabel, this::setPhotoSize);
            windowsCombo("focus_light", R.string.win_NLNokiaCameraFocusLightDropdownTitleText,
                    WinSettingsView.CONTROL_GAP, Arrays.asList("flash", "auto", "off"),
                    R.string.win_NLNokiaCameraFocusLightFollowFlashText,
                    R.string.win_NLNokiaCameraFocusLightAutoText, R.string.win_NLNokiaCameraFocusLightOffText);
            if ("flash".equals(value("focus_light"))) {
                panel.body(getText(R.string.win_NLNokiaCameraFocusLightHelpText), 12, 0, true, false);
            }
        }
        toggle("interval", R.string.win_WindowsCameraMenuTimeLapseText,
                getString(R.string.win_WindowsCameraMenuTimeLapseDescriptionText), "true", "false");
        toggle("living_images", R.string.win_NLNokiaCameraLivingImagesTitleText, null, "on", "off");

        panel.heading(getText(R.string.win_NLNokiaCameraSettingsVideosTitleText));
        String fps = prefs.getString(PreferenceKeys.getVideoFPSPreferenceKey(camera, physical), value("video_fps"));
        String quality = prefs.getString(PreferenceKeys.getVideoQualityPreferenceKey(camera, physical, false),
                value("video_resolution"));
        List<String> videoChoices = WinSettingsModel.videoChoices(camera == 0);
        List<String> videoLabels = new ArrayList<>(videoChoices.size());
        for (String choice : videoChoices) videoLabels.add(videoLabel(choice));
        String video = WinSettingsModel.videoSelection(quality, fps);
        panel.videoResolutionCombo(getString(R.string.win_NLNokiaCameraResolutionText), videoLabel(video),
                videoLabels, videoChoices.indexOf(video),
                index -> setVideo(videoChoices.get(index)));
        boolean stabilizes = prefs.getBoolean(PreferenceKeys.VideoStabilizationPreferenceKey,
                Boolean.parseBoolean(value("video_stabilization")));
        panel.toggle(getString(R.string.win_NLNokiaCameraDigitalStabilisationText), null,
                WinSettingsView.CONTROL_GAP, stabilizes,
                getString(R.string.win_NLNokiaCameraDigitalStabilisationAutoText),
                getString(R.string.win_NLNokiaCameraDigitalStabilisationOffText), (button, enabled) -> {
                    prefs.edit().putString(LumiaControls.key(camera, "video_stabilization"), String.valueOf(enabled))
                            .putBoolean(PreferenceKeys.VideoStabilizationPreferenceKey, enabled).apply();
                    if (enabled && !getIntent().getBooleanExtra(STABILIZATION, false))
                        message(R.string.lumia_settings_saved_inactive);
                });

        renderLinks();
        panel.heading(getText(R.string.lumia_settings_extras));
        boolean first = true;
        for (Map.Entry<String, JSONObject> feature : features.entrySet()) {
            if (WinSettingsModel.isExtra(feature.getKey())) {
                extra(feature.getKey(), feature.getValue(), first ? 0 : WinSettingsView.CONTROL_GAP);
                first = false;
            }
        }
        flickerReduction();
        panel.toggle(getString(R.string.lumia_settings_fastshot), getString(R.string.lumia_settings_fastshot_summary),
                WinSettingsView.CONTROL_GAP, prefs.getBoolean("lumia_fastshot", false),
                on(), off(), (button, enabled) -> prefs.edit().putBoolean("lumia_fastshot", enabled).apply());
        String zsl = net.sourceforge.opencamera.LumiaWindowsArc.PREF_ZSL;
        panel.toggle(getString(R.string.lumia_settings_zsl), getString(R.string.lumia_settings_zsl_summary),
                WinSettingsView.CONTROL_GAP, prefs.getBoolean(zsl, false),
                on(), off(), (button, enabled) -> prefs.edit().putBoolean(zsl, enabled).apply());
        panel.toggle(getString(R.string.preference_strict_manual_focus_metadata),
                getString(R.string.preference_strict_manual_focus_metadata_summary),
                WinSettingsView.CONTROL_GAP,
                prefs.getBoolean(PreferenceKeys.StrictManualFocusMetadataPreferenceKey, false),
                on(), off(), (button, enabled) -> prefs.edit()
                        .putBoolean(PreferenceKeys.StrictManualFocusMetadataPreferenceKey, enabled).apply());
        panel.toggle(getString(R.string.lumia_settings_windows_interface), null,
                WinSettingsView.CONTROL_GAP, "windows".equals(prefs.getString(UI, "windows")),
                on(), off(), (button, enabled) -> prefs.edit()
                        .putString(UI, enabled ? "windows" : "opencamera").apply());
        panel.restoreScroll(scrollPosition);
    }

    private void renderLinks() {
        panel.heading(getText(R.string.win_NLNokiaCameraSettingsGeneralTitleText));
        panel.link(getString(R.string.win_NLNokiaCameraOneDriveLinkText), v -> openOneDrive());
        panel.link(getString(R.string.win_NLNokiaCameraSaveLocationLinkText), v ->
                panel.choices(getString(R.string.win_NLNokiaCameraSaveLocationLinkText),
                        Arrays.asList(getString(R.string.lumia_settings_internal),
                        getString(R.string.lumia_settings_sdcard)), "sdcard".equals(value("storage")) ? 1 : 0,
                        selection -> { if (selection == 0) internalStorage(); else chooseFolder(); }));
        panel.link(getString(R.string.win_NLNokiaCameraGPSLocationLinkText), v ->
                panel.choices(getString(R.string.win_NLNokiaCameraGPSLocationLinkText), Arrays.asList(off(), on()), "true".equals(value("location")) ? 1 : 0,
                        selection -> store("location", selection == 0 ? "false" : "true")));
        panel.link(getString(R.string.win_NLNokiaCameraPrivacySettingsLinkText),
                v -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null))));
        panel.heading(getText(R.string.win_NLCommonAboutAppNameText));
        panel.body(installedVersion(), 0, 14, false, false);
        panel.body(getText(R.string.lumia_about_project_attribution), 0, 14, false, true);
        panel.link(getString(R.string.lumia_about_licence), v -> showProjectLicence());
        panel.link(getString(R.string.lumia_about_project_source),
                v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/KrzysMak1/talkman_camera_app"))));
        panel.button(getString(R.string.win_WindowsCameraSendFeedbackButtonText), 34, 14,
                v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse(ISSUES_URL))));
    }

    /** SettingsControl.xaml PowerlineFrequencyCombo. The real Lumia 950 does not show it, so it is a port setting.
     *  The value is the app's antibanding preference, applied when the camera is opened again. */
    private void flickerReduction() {
        String selected = prefs.getString(PreferenceKeys.AntiBandingPreferenceKey,
                CameraController.ANTIBANDING_DEFAULT);
        List<String> choices = WinSettingsModel.antibandingChoices(
                getIntent().getStringArrayListExtra(ANTIBANDING), selected);
        if (choices.isEmpty()) return;
        combo(R.string.win_NLNokiaCameraFlickerReductionText, WinSettingsView.CONTROL_GAP, selected, choices,
                choice -> {
                    switch (choice) {
                        case "50hz": return getString(R.string.win_NLNokiaCameraPowerline50HzText);
                        case "60hz": return getString(R.string.win_NLNokiaCameraPowerline60HzText);
                        case "off": return getString(R.string.win_NLNokiaCameraHWKeyBehaviourLongPressSingleText);
                        default: return getString(R.string.win_WindowsCameraPowerlineAutoText);
                    }
                }, choice -> {
                    prefs.edit().putString(PreferenceKeys.AntiBandingPreferenceKey, choice).apply();
                    reload();
                });
    }

    private String installedVersion() {
        try {
            String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (version != null && !version.isEmpty()) return version;
        } catch (PackageManager.NameNotFoundException ignored) {
            // Own package metadata may not be available in a test environment.
        }
        return getString(R.string.lumia_about_version_unavailable);
    }

    private void showProjectLicence() {
        try (InputStream stream = getAssets().open("gpl-3.0.txt");
             Scanner scanner = new Scanner(stream, "UTF-8").useDelimiter("\\A")) {
            if (!scanner.hasNext()) {
                message(R.string.lumia_about_licence_unavailable);
                return;
            }
            WinDialog.show(this, getText(R.string.lumia_about_licence), scanner.next(),
                    getText(android.R.string.ok), null, null);
        } catch (IOException e) {
            message(R.string.lumia_about_licence_unavailable);
        }
    }

    private String value(String id) {
        JSONObject feature = features.get(id);
        String fallback = LumiaControls.value(camera, feature);
        switch (id) {
            case "grid":
                return prefs.getString(PreferenceKeys.ShowGridPreferenceKey, fallback);
            case "location":
                return String.valueOf(prefs.getBoolean(PreferenceKeys.LocationPreferenceKey,
                        Boolean.parseBoolean(fallback)));
            default:
                return fallback;
        }
    }

    private String on() { return getString(R.string.win_NLNokiaCameraMenuListOnText); }
    private String off() { return getString(R.string.win_NLNokiaCameraMenuListOffText); }

    private void windowsCombo(String id, int title, int top, List<String> choices, int... labels) {
        combo(title, top, value(id), choices, selection -> {
            int index = choices.indexOf(selection);
            return index < 0 ? LumiaControls.label(features.get(id), selection) : getString(labels[index]);
        }, selection -> {
            store(id, selection);
            reload();
        });
    }

    private void combo(int title, int top, String selected, List<String> choices,
                       Function<String, String> label, java.util.function.Consumer<String> select) {
        List<String> labels = new ArrayList<>(choices.size());
        for (String choice : choices) labels.add(label.apply(choice));
        panel.combo(getString(title), top, label.apply(selected), labels, choices.indexOf(selected),
                index -> select.accept(choices.get(index)));
    }

    private void toggle(String id, int title, String description, String enabled, String disabled) {
        String selected = value(id);
        panel.toggle(getString(title), description, WinSettingsView.CONTROL_GAP,
                enabled.equals(selected), on(), off(),
                (button, checked) -> store(id, checked ? enabled : disabled));
    }

    private void store(String id, String selection) {
        JSONObject feature = features.get(id);
        prefs.edit().putString(LumiaControls.key(camera, id), selection).apply();
        LumiaControls.onSelection(camera, feature, selection);
        if (LumiaControls.unavailable(feature, camera, selection) != null)
            message(R.string.lumia_settings_saved_inactive);
    }

    private String aspect() {
        if (!prefs.contains(LumiaControls.key(camera, "aspect"))) {
            String nativeSize = prefs.getString(PreferenceKeys.getResolutionPreferenceKey(camera, physical), "");
            String[] dimensions = nativeSize.split(" ");
            if (dimensions.length == 2) {
                try {
                    if (Math.abs(Double.parseDouble(dimensions[0]) / Double.parseDouble(dimensions[1])
                            - 16.0 / 9) < 0.03) return "16:9";
                } catch (NumberFormatException ignored) {
                    // Fall back to the catalogue default for an old or malformed value.
                }
            }
        }
        return value("aspect");
    }

    private void setAspect(String selection) {
        SharedPreferences.Editor edit = prefs.edit().putString(LumiaControls.key(camera, "aspect"), selection);
        putPictureSize(edit, selection, value("resolution"), !"jpeg".equals(value("format")));
        edit.apply();
        LumiaControls.onSelection(camera, features.get("aspect"), selection);
        reload();
    }

    private String photoLabel(String choice) {
        int full = "16:9".equals(aspect()) ? 16 : 19;
        String[] settings = choice.split("/", 2);
        String mp = "full".equals(settings[0]) ? String.valueOf(full) : settings[0];
        if ("dng".equals(settings[1])) return "DNG (" + full + " MP)";
        if ("jpeg-dng".equals(settings[1]))
            return format(R.string.win_NLNokiaCameraDualCaptureJPG40DNGText, mp, full);
        return format(R.string.win_NLNokiaCameraDualCaptureOffText, mp);
    }

    private void setPhotoSize(String choice) {
        String[] values = choice.split("/", 2);
        String resolution = values[0], format = values[1];
        JSONObject raw = features.get("format");
        if (LumiaControls.unavailable(raw, camera, format) != null) {
            message(R.string.lumia_settings_unavailable);
            return;
        }
        String aspect = aspect();
        SharedPreferences.Editor edit = prefs.edit().putString(LumiaControls.key(camera, "resolution"), resolution)
                .putString(LumiaControls.key(camera, "format"), format)
                .putString(LumiaControls.key(camera, "aspect"), aspect);
        putPictureSize(edit, aspect, resolution, "jpeg-dng".equals(format));
        edit.apply();
        LumiaControls.onSelection(camera, features.get("resolution"), resolution);
        LumiaControls.onSelection(camera, raw, format);
        reload();
    }

    private void putPictureSize(SharedPreferences.Editor edit, String aspect, String resolution, boolean raw) {
        List<String> sizes = raw ? camera2JpegSizes() : pictureSizes;
        if (sizes.isEmpty()) sizes = camera2JpegSizes();
        String size = WinSettingsModel.pictureSize(aspect, resolution, sizes);
        if (size == null) message(R.string.lumia_settings_saved_inactive);
        else edit.putString(PreferenceKeys.getResolutionPreferenceKey(camera, physical), size);
    }

    private List<String> camera2JpegSizes() {
        List<String> sizes = new ArrayList<>();
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            StreamConfigurationMap map = manager.getCameraCharacteristics(String.valueOf(camera))
                    .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                for (Size[] group : Arrays.asList(map.getOutputSizes(ImageFormat.JPEG),
                        map.getHighResolutionOutputSizes(ImageFormat.JPEG))) {
                    if (group != null) for (Size size : group) sizes.add(size.getWidth() + " " + size.getHeight());
                }
            }
        } catch (android.hardware.camera2.CameraAccessException | IllegalArgumentException | SecurityException ignored) {
            // The setting is stored for the next camera open even if no native size can be enumerated.
        }
        return sizes;
    }

    private String videoLabel(String choice) {
        String[] values = choice.split("/", 2);
        switch (values[0]) {
            case "8": return format(R.string.win_NTNokiaCameraFrameRateText, 3840, 2160, values[1]).trim();
            case "6": return format(R.string.win_NTNokiaCameraFrameRateText, 1920, 1080, values[1]).trim();
            case "5": return format(R.string.win_NTNokiaCameraFrameRateText, 1280, 720, values[1]).trim();
            default: return LumiaControls.label(features.get("video_resolution"), values[0]);
        }
    }

    private void setVideo(String choice) {
        String[] values = choice.split("/", 2);
        String quality = values[0], fps = values[1];
        JSONObject resolution = features.get("video_resolution"), frameRate = features.get("video_fps");
        if (LumiaControls.unavailable(resolution, camera, quality) != null
                || LumiaControls.unavailable(frameRate, camera, fps) != null) {
            message(R.string.lumia_settings_unavailable);
            return;
        }
        prefs.edit().putString(LumiaControls.key(camera, "video_resolution"), quality)
                .putString(LumiaControls.key(camera, "video_fps"), fps)
                .putString(PreferenceKeys.getVideoQualityPreferenceKey(camera, physical, false), quality)
                .putString(PreferenceKeys.getVideoFPSPreferenceKey(camera, physical), fps).apply();
        LumiaControls.onSelection(camera, resolution, quality);
        LumiaControls.onSelection(camera, frameRate, fps);
        reload();
    }

    private String format(int id, Object... arguments) {
        String result = getString(id);
        for (int i = 0; i < arguments.length; i++)
            result = result.replace("{" + i + "}", String.valueOf(arguments[i]));
        return result;
    }

    private void extra(String id, JSONObject feature, int top) {
        String title = WinSettingsTexts.title(this, id, feature.optString("title"));
        JSONArray options = feature.optJSONArray("values");
        String selected = value(id);
        if ("gallery".equals(id)) {
            panel.button(title, top, 0, v -> open(new Intent(Intent.ACTION_VIEW,
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI)));
        } else if ("reset".equals(id)) {
            panel.button(title, top, 0, v -> WinDialog.show(this, title,
                    getText(R.string.lumia_settings_confirm_reset), getText(R.string.lumia_settings_reset),
                    this::reset, getText(R.string.win_NLNokiaCameraCaptureCropCancelButtonText)));
        } else if (options.length() == 1 && "device".equals(feature.optString("implementation"))) {
            panel.body(title, top, 0, false, false);
            panel.body(extraLabel(id, feature, selected), 0, 0, true, false);
        } else if (options.length() == 2 && "false".equals(options.optJSONObject(0).optString("value"))
                && "true".equals(options.optJSONObject(1).optString("value")) && !"capture_mode".equals(id)) {
            panel.toggle(title, null, top, "true".equals(selected), on(), off(),
                    (button, enabled) -> store(id, String.valueOf(enabled)));
        } else {
            List<String> values = new ArrayList<>(), labels = new ArrayList<>();
            for (int i = 0; i < options.length(); i++) {
                String option = options.optJSONObject(i).optString("value");
                values.add(option);
                labels.add(extraLabel(id, feature, option));
            }
            panel.combo(title, top, extraLabel(id, feature, selected), labels, values.indexOf(selected), i -> {
                String choice = values.get(i);
                if ("pro".equals(id) && "auto".equals(choice)) clearManualSettings();
                store(id, choice);
                reload();
            });
        }
    }

    private String extraLabel(String id, JSONObject feature, String selection) {
        return WinSettingsTexts.option(this, id, selection, LumiaControls.label(feature, selection));
    }

    private void clearManualSettings() {
        prefs.edit().remove(LumiaControls.key(camera, "ev"))
                .putString(PreferenceKeys.ExposurePreferenceKey, "0")
                .putString(LumiaControls.key(camera, "iso"), "auto")
                .putString(LumiaControls.key(camera, "shutter"), "0")
                .putString(LumiaControls.key(camera, "wb"), "auto")
                .putString(LumiaControls.key(camera, "focus"), "auto")
                .putString(LumiaControls.key(camera, "ae_lock"), "false")
                .putString(LumiaControls.key(camera, "awb_lock"), "false").apply();
    }

    private void reset() {
        prefs.edit().clear().apply();
        LumiaControls.init(this);
        reload();
    }

    private void internalStorage() {
        prefs.edit().putBoolean(PreferenceKeys.UsingSAFPreferenceKey, false)
                .putString(LumiaControls.key(0, "storage"), "internal")
                .putString(LumiaControls.key(1, "storage"), "internal").apply();
    }

    private void chooseFolder() {
        if (!LumiaControls.hasPortableCard()) {
            message(R.string.lumia_settings_sdcard_unavailable);
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        android.os.storage.StorageManager manager = (android.os.storage.StorageManager) getSystemService(STORAGE_SERVICE);
        for (android.os.storage.StorageVolume volume : manager.getStorageVolumes()) {
            if (volume.isRemovable() && volume.getUuid() != null) {
                intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents", volume.getUuid() + ":DCIM/LumiaCamera"));
                break;
            }
        }
        try {
            startActivityForResult(intent, SELECT_FOLDER);
        } catch (ActivityNotFoundException e) {
            message(R.string.lumia_settings_destination_unavailable);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != SELECT_FOLDER || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        int flags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
            getContentResolver().takePersistableUriPermission(tree, flags);
            String location = DocumentsContract.getTreeDocumentId(tree).startsWith("primary:") ? "internal" : "sdcard";
            prefs.edit().putBoolean(PreferenceKeys.UsingSAFPreferenceKey, true)
                    .putString(PreferenceKeys.SaveLocationSAFPreferenceKey, tree.toString())
                    .putString(LumiaControls.key(0, "storage"), location)
                    .putString(LumiaControls.key(1, "storage"), location).apply();
        } catch (SecurityException | IllegalArgumentException e) {
            message(R.string.lumia_settings_folder_permission);
        }
    }

    private void openOneDrive() {
        String oneDrive = "com.microsoft.skydrive";
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                startIntentSender(getPackageManager().getLaunchIntentSenderForPackage(oneDrive),
                        null, 0, 0, 0);
                return;
            } catch (IntentSender.SendIntentException | SecurityException e) {
                // Android may have no OneDrive handler.
            }
        } else {
            Intent launcher = getPackageManager().getLaunchIntentForPackage(oneDrive);
            if (launcher != null) {
                open(launcher);
                return;
            }
        }
        message(R.string.lumia_settings_destination_unavailable);
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            message(R.string.lumia_settings_destination_unavailable);
        }
    }

    private void message(int id) {
        WinNotice.show(this, getText(id));
    }
}
