// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;
import android.window.OnBackInvokedDispatcher;

import net.sourceforge.opencamera.R;

import java.io.IOException;
import java.util.Locale;

/** Launch with the source video as Intent data. RESULT_OK carries the new MediaStore URI. */
@SuppressWarnings("deprecation") // Activity back dispatch, retained state, and pre-R insets.
public final class VideoTrimActivity extends Activity {
    private static final String TAG = "LumiaVideoTrim"; // Logcat tag for trim failures.
    private static final String STATE_START = "trim_start_us"; // Saved selection start.
    private static final String STATE_END = "trim_end_us"; // Saved selection end.
    private static final String STATE_SEEK = "trim_seek_us"; // Saved preview position.
    private static final long MINIMUM_US = 1_000_000; // Port minimum; XAML binds the range without a minimum.
    private static final int US_PER_MS = 1000; // Convert MediaPlayer milliseconds to extractor microseconds.
    private static final int UPDATE_MS = 50; // Preview position sampling cadence.
    private static final int PLAY_FADE_MS = 200; // VideoTrimPage.xaml / VideoCapturePreview.xaml fade storyboards.
    private static final float PLAY_BUTTON = 108; // OverlayPlayButton Width and Height in both previews.
    private static final float PLAY_IMAGE = 96; // PlayButtonStyle ImageNormal and ImagePressed dimensions.
    private static final float TIME_MARGIN_X = 40; // VideoTrimPage.xaml PositionText and DurationText horizontal margin.
    private static final float TIME_MARGIN_Y = 10; // VideoTrimPage.xaml PositionText and DurationText vertical margin.
    private static final float TIME_SIZE = 15; // Default Windows TextBlock size for the timeline labels.
    private static final float ACTION_HEIGHT = 48; // Compact AppBarButton fallback for the bottom action bar.
    private static final float ACTION_ICON_SIZE = 20; // AppBarButton icon fallback.
    private static final float ACTION_TEXT_SIZE = 12; // AppBarButton label fallback.
    private static final float ACTION_PADDING = 12; // AppBarButton horizontal touch padding fallback.
    private static final String ACCEPT = "\uE8FB"; // Segoe MDL2 Accept icon in VideoTrimPage.xaml.
    private static final String REDO = "\uE7A6"; // Segoe MDL2 Redo icon in VideoTrimPage.xaml.
    private static final int ACCENT = 0xFF3E65FF; // Lumia port accent for control feedback.
    private static final int SAVING_SCRIM = 0x80000000; // SavingImageText.xaml black rectangle at 0.5 opacity.
    private static final float SAVING_SIZE = 42; // SavingImageText.xaml TextBlock FontSize and LineHeight.

    private final boolean remainingScreens = WindowsScreens.enabled();
    private final Runnable tick = this::updatePlayback;
    private Uri source;
    private VideoTrimModel model;
    private MediaPlayer player;
    private VideoView video;
    private FrameLayout preview;
    private PlayButton play;
    private VideoTrimTimelineView timeline;
    private LinearLayout save;
    private TextView position;
    private TextView duration;
    private FrameLayout saving;
    private ErrorOverlayView error;
    private Export export;
    private Bundle restoredState;
    private boolean playing;
    private boolean seeking;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::cancel);
        }
        if (remainingScreens) WindowsScreens.log("trim opened");
        setTitle(R.string.win_NLNokiaCameraCaptureTrimButtonText);
        source = getIntent().getData();
        restoredState = state;
        export = (Export) getLastNonConfigurationInstance();
        buildView();
        setSaving(export != null);
        if (source == null) {
            showError(R.string.lumia_trim_open_failed);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (export != null) {
            export.attach(this::onExportFinished);
        }
        if (source != null && !isFinishing()) {
            video.setVideoURI(source);
        }
    }

    @Override
    protected void onPause() {
        if (playing) {
            model.setSeekUs((long) video.getCurrentPosition() * US_PER_MS);
            pausePlayback();
            refreshTimeline();
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (export != null) {
            export.attach(null);
        }
        video.stopPlayback();
        player = null;
        seeking = false;
        updateControls();
        super.onStop();
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return export;
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (model != null) {
            state.putLong(STATE_START, model.startUs());
            state.putLong(STATE_END, model.endUs());
            state.putLong(STATE_SEEK, model.seekUs());
        } else if (restoredState != null && restoredState.containsKey(STATE_END)) {
            state.putLong(STATE_START, restoredState.getLong(STATE_START));
            state.putLong(STATE_END, restoredState.getLong(STATE_END));
            state.putLong(STATE_SEEK, restoredState.getLong(STATE_SEEK));
        }
    }

    @Override
    public void onBackPressed() {
        cancel();
    }

    private void cancel() {
        if (error.getVisibility() == View.VISIBLE) {
            error.hide();
        } else if (export == null) {
            finish();
        }
    }

    private void buildView() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK); // VideoCapturePreview.xaml LayoutRoot.Background.
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));

        preview = new FrameLayout(this);
        if (remainingScreens) {
            root.addView(preview, 0, new FrameLayout.LayoutParams(-1, -1));
            page.setGravity(Gravity.BOTTOM);
        } else {
            page.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        video = new VideoView(this);
        video.setFocusable(false);
        video.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        preview.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        video.setOnPreparedListener(this::onPrepared);
        video.setOnCompletionListener(v -> playbackFinished());
        video.setOnErrorListener((v, what, extra) -> {
            pausePlayback();
            player = null;
            seeking = false;
            updateControls();
            if (export == null) {
                showError(R.string.lumia_trim_open_failed);
            }
            return true;
        });

        play = new PlayButton();
        preview.addView(play, new FrameLayout.LayoutParams(px(PLAY_BUTTON), px(PLAY_BUTTON), Gravity.CENTER));
        play.setContentDescription(getText(R.string.win_WindowsCameraAccessibilityTrimVideoPlay));
        play.setOnClickListener(v -> togglePlayback());
        preview.setOnClickListener(v -> togglePlayback());
        preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setBackgroundColor(VideoTrimTimelineView.BAR_BACKGROUND);
        page.addView(bar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout row = new LinearLayout(this);
        row.setBaselineAligned(false);
        bar.addView(row, new LinearLayout.LayoutParams(-1, px(VideoTrimTimelineView.HEIGHT)));
        position = timeLabel(row, true);
        timeline = new VideoTrimTimelineView(this, remainingScreens, timeUs -> {
            pausePlayback();
            seekTo(timeUs);
            refreshTimeline();
        });
        row.addView(timeline, new LinearLayout.LayoutParams(0, -1, 1f));
        duration = timeLabel(row, false);

        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.END);
        bar.addView(actions, new LinearLayout.LayoutParams(-1, px(ACTION_HEIGHT)));
        save = action(actions, ACCEPT, R.string.lumia_trim_save, this::saveClip);
        action(actions, REDO, R.string.win_NLNokiaCameraCaptureCropCancelButtonText, this::cancel);

        saving = new FrameLayout(this);
        saving.setBackgroundColor(SAVING_SCRIM);
        saving.setClickable(true);
        TextView savingText = text(SAVING_SIZE, WinFonts.LIGHT);
        savingText.setText(R.string.win_NLNokiaCameraProcessingText);
        saving.addView(savingText, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        savingText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(saving, new FrameLayout.LayoutParams(-1, -1));

        error = new ErrorOverlayView(this);
        root.addView(error, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
    }

    private TextView timeLabel(LinearLayout row, boolean first) {
        TextView label = text(TIME_SIZE, WinFonts.REGULAR);
        label.setText(formatTime(0));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        int x = px(TIME_MARGIN_X);
        if (remainingScreens) {
            // Retain the XAML margins on ordinary displays and reserve a usable drag target on narrow ones.
            label.setSingleLine();
            label.setMaxWidth(px(44));
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            int inner = Math.round(WindowsScreensState.trimLabelInset(
                    getResources().getDisplayMetrics().widthPixels, x, px(44), px(80), px(20)));
            params.setMargins(first ? x : inner, px(TIME_MARGIN_Y), first ? inner : x, px(TIME_MARGIN_Y));
        } else {
            params.setMargins(x, px(TIME_MARGIN_Y), x, 0);
        }
        if (first) {
            row.addView(label, 0, params);
        } else {
            row.addView(label, params);
        }
        return label;
    }

    private LinearLayout action(LinearLayout row, String glyph, int label, Runnable callback) {
        LinearLayout button = new LinearLayout(this);
        button.setOrientation(LinearLayout.VERTICAL);
        button.setGravity(Gravity.CENTER);
        int padding = px(ACTION_PADDING);
        button.setPadding(padding, 0, padding, 0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ACCENT), null,
                new ColorDrawable(Color.WHITE)));
        TextView icon = text(ACTION_ICON_SIZE, WinFonts.MDL2);
        icon.setText(WinFonts.glyph(WinFonts.MDL2, glyph));
        button.addView(icon);
        TextView caption = text(ACTION_TEXT_SIZE, WinFonts.REGULAR);
        caption.setText(label);
        button.addView(caption);
        button.setContentDescription(getText(label));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        button.setFocusable(true);
        button.setOnClickListener(v -> callback.run());
        row.addView(button, new LinearLayout.LayoutParams(-2, -1));
        return button;
    }

    private void onPrepared(MediaPlayer prepared) {
        int durationMs = prepared.getDuration();
        if (durationMs <= 0) {
            if (export == null) {
                showError(R.string.lumia_trim_open_failed);
            }
            return;
        }
        player = prepared;
        prepared.setOnSeekCompleteListener(p -> {
            if (p == player) {
                seeking = false;
            }
        });
        if (model == null) {
            model = new VideoTrimModel((long) durationMs * US_PER_MS, MINIMUM_US);
            if (restoredState != null && restoredState.containsKey(STATE_END)) {
                model.setEndUs(restoredState.getLong(STATE_END));
                model.setStartUs(restoredState.getLong(STATE_START));
                model.setSeekUs(restoredState.getLong(STATE_SEEK));
            }
            restoredState = null;
            timeline.setModel(model);
        }
        seekTo(model.seekUs());
        refreshTimeline();
        updateControls();
    }

    private void togglePlayback() {
        if (player == null || export != null) {
            return;
        }
        if (playing) {
            pausePlayback();
            return;
        }
        if (model.seekUs() >= model.endUs()) {
            model.setSeekUs(model.startUs());
            seekTo(model.startUs());
            refreshTimeline();
        }
        video.start();
        setPlaying(true);
        video.postDelayed(tick, UPDATE_MS);
    }

    private void pausePlayback() {
        video.removeCallbacks(tick);
        if (playing) {
            video.pause();
            setPlaying(false);
        }
    }

    private void playbackFinished() {
        pausePlayback();
        if (model != null) {
            model.setSeekUs(model.endUs());
            refreshTimeline();
        }
    }

    private void updatePlayback() {
        if (playing && !seeking) {
            long currentUs = (long) video.getCurrentPosition() * US_PER_MS;
            if (currentUs >= model.endUs()) {
                playbackFinished();
                seekTo(model.endUs());
            } else {
                model.setSeekUs(currentUs);
                refreshTimeline();
            }
        }
        if (playing) {
            video.postDelayed(tick, UPDATE_MS);
        }
    }

    private void seekTo(long timeUs) {
        if (player != null) {
            seeking = true;
            long millis = timeUs / US_PER_MS;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                player.seekTo(millis, MediaPlayer.SEEK_CLOSEST);
            } else {
                video.seekTo((int) millis);
            }
        }
    }

    private void setPlaying(boolean playing) {
        this.playing = playing;
        play.setContentDescription(getText(playing ? R.string.lumia_trim_pause
                : R.string.win_WindowsCameraAccessibilityTrimVideoPlay));
        play.fadeIcon(playing ? 0 : 255);
    }

    private void refreshTimeline() {
        timeline.refresh();
        position.setText(formatTime(model.seekUs() - model.startUs()));
        duration.setText(formatTime(model.selectedDurationUs()));
    }

    private static String formatTime(long timeUs) {
        long seconds = timeUs / 1_000_000;
        long hours = seconds / 3600;
        return hours == 0 ? String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60);
    }

    private void saveClip() {
        if (player == null || export != null) {
            return;
        }
        pausePlayback();
        export = new Export();
        export.attach(this::onExportFinished);
        setSaving(true);
        if (remainingScreens) WindowsScreens.log("trim saving");
        export.start(getApplicationContext(), source, model.startUs(), model.endUs());
    }

    private void setSaving(boolean active) {
        saving.setVisibility(active ? View.VISIBLE : View.GONE);
        updateControls();
    }

    private void updateControls() {
        boolean enabled = player != null && export == null;
        play.setEnabled(enabled);
        preview.setEnabled(enabled);
        timeline.setEnabled(enabled);
        save.setEnabled(enabled);
        save.setAlpha(enabled ? 1f : 0.5f);
    }

    private void onExportFinished() {
        Uri output = export.output;
        export.attach(null);
        export = null;
        setSaving(false);
        if (remainingScreens) WindowsScreens.log(output == null ? "trim failed" : "trim saved");
        if (output == null) {
            showError(R.string.win_WindowsCameraVideoCaptureFailedText);
        } else {
            Intent result = new Intent().setDataAndType(output, "video/mp4");
            result.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            setResult(RESULT_OK, result);
            finish();
        }
    }

    private void showError(int message) {
        error.show(getText(R.string.win_NLNokiaCameraCardGenericErrorDialogTitleText), getText(message));
    }

    private TextView text(float size, WinFonts font) {
        TextView text = new TextView(this);
        text.setTypeface(font.get(this));
        text.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(this, size));
        text.setTextColor(WinPalette.GLYPH);
        text.setGravity(Gravity.CENTER);
        text.setIncludeFontPadding(false);
        return text;
    }

    private int px(float epx) {
        return Math.round(Epx.px(this, epx));
    }

    /** Owns a single export across configuration changes, with completion delivered on the main thread. */
    private static final class Export {
        private final Handler main = new Handler(Looper.getMainLooper());
        private Runnable listener;
        private Uri output;
        private boolean finished;

        void start(Context context, Uri source, long startUs, long endUs) {
            new Thread(() -> {
                Uri result = null;
                try {
                    result = VideoTrimmer.trim(context, source, startUs, endUs);
                } catch (IOException | RuntimeException e) {
                    Log.w(TAG, "Trim export failed", e);
                }
                Uri saved = result;
                main.post(() -> {
                    output = saved;
                    finished = true;
                    if (listener != null) {
                        listener.run();
                    }
                });
            }, TAG).start();
        }

        void attach(Runnable callback) {
            listener = callback;
            if (finished && callback != null) {
                callback.run();
            }
        }
    }

    /** The ring and knock-out triangle from the VideoCapturePreview play PNGs, drawn at any scale. */
    private final class PlayButton extends View {
        private static final float RING_RATIO = 9f / 167f; // icon_play_nor.png ring, pixels across source width.
        private static final float TRIANGLE_LEFT = -0.087f; // icon_play_nor.png triangle, relative to center.
        private static final float TRIANGLE_RIGHT = 0.182f; // icon_play_nor.png triangle, relative to center.
        private static final float TRIANGLE_HALF_HEIGHT = 0.206f; // icon_play_nor.png, 69px triangle height.
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path icon = new Path();
        private int iconAlpha = 255;
        private ValueAnimator fade;

        PlayButton() {
            super(VideoTrimActivity.this);
            setFocusable(true);
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return "android.widget.Button";
        }

        void fadeIcon(int target) {
            if (fade != null) {
                fade.cancel();
            }
            fade = ValueAnimator.ofInt(iconAlpha, target);
            fade.setDuration(PLAY_FADE_MS);
            fade.setInterpolator(new LinearInterpolator());
            fade.addUpdateListener(animation -> {
                iconAlpha = (int) animation.getAnimatedValue();
                invalidate();
            });
            fade.start();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float size = px(PLAY_IMAGE);
            float x = getWidth() / 2f;
            float y = getHeight() / 2f;
            float ring = size * RING_RATIO;
            paint.setColor(WinPalette.GLYPH);
            paint.setAlpha(iconAlpha);
            icon.rewind();
            if (isPressed()) {
                icon.setFillType(Path.FillType.EVEN_ODD);
                icon.addCircle(x, y, size / 2f, Path.Direction.CW);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(ring);
                canvas.drawCircle(x, y, (size - ring) / 2f, paint);
            }
            icon.moveTo(x + size * TRIANGLE_LEFT, y - size * TRIANGLE_HALF_HEIGHT);
            icon.lineTo(x + size * TRIANGLE_RIGHT, y);
            icon.lineTo(x + size * TRIANGLE_LEFT, y + size * TRIANGLE_HALF_HEIGHT);
            icon.close();
            paint.setStyle(Paint.Style.FILL);
            canvas.drawPath(icon, paint);
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }
    }
}
