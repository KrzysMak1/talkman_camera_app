/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.preference.PreferenceManager;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;

/** Living Image viewer (R16, catalogue living_export): plays the second of motion
 *  and then shows the photo, as the Windows Photos app did; "Zapisz film" exports
 *  formats/living/living.mp4 as a video, "Wybierz klatkę" saves a chosen frame as a
 *  photo. Works for Aparat files and for WP_*_LI.jpg files from Windows. */
@SuppressWarnings("deprecation")
public final class LumiaLivingViewerActivity extends Activity {
    private static final String TAG = "LumiaLivingViewer";
    private Uri uri;
    private File clip;
    private VideoView video;
    private ImageView photo;
    private SeekBar seek;
    private TextView status;
    private int degrees;
    private boolean secure;
    public static final String EXTRA_SECURE = "lumia_secure";
    /** Start of the camera session launched over the lock screen (0 = not locked). */
    public static volatile long secureSessionStartMs;

    /** Media saved during the current lock-screen camera session. */
    public static boolean inSecureSession(Context context, Uri uri) {
        if (secureSessionStartMs == 0) return false;
        try (android.database.Cursor c = context.getContentResolver().query(uri, new String[]{MediaStore.MediaColumns.DATE_ADDED}, null, null, null)) {
            return c != null && c.moveToFirst() && c.getLong(0) * 1000L >= secureSessionStartMs - 2000;
        } catch (Exception e) {
            return false;
        }
    }

    /** True when this media item is a Living Image (reads the 22-byte file tail only). */
    public static boolean isLivingImage(Context context, Uri uri) {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r");
             FileInputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            FileChannel ch = in.getChannel();
            long n = ch.size();
            if (n < 22) return false;
            ByteBuffer b = ByteBuffer.allocate(22);
            ch.read(b, n - 22);
            byte[] t = b.array();
            return t[0] == 'P' && t[1] == 'K' && t[2] == 5 && t[3] == 6;
        } catch (Exception e) {
            return false;
        }
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this); b.setText(label); b.setTextColor(Color.WHITE); b.setAllCaps(false);
        b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff006da8)); b.setOnClickListener(l); return b;
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        uri = getIntent().getData();
        secure = getIntent().getBooleanExtra(EXTRA_SECURE, false);
        if (secure) {
            if (!inSecureSession(this, uri)) { finish(); return; }
            setShowWhenLocked(true); // like the camera itself: this session's photos over the lock screen
        }
        FrameLayout stage = new FrameLayout(this);
        stage.setBackgroundColor(Color.BLACK);
        photo = new ImageView(this); photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        video = new VideoView(this);
        stage.addView(photo, new FrameLayout.LayoutParams(-1, -1));
        stage.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        stage.setOnClickListener(v -> play());
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(0xff10151b);
        status = new TextView(this); status.setTextColor(0xffbac7d5); status.setPadding(dp(12), dp(8), dp(12), dp(4));
        status.setText(R.string.lumia_review_living_idle);
        root.addView(status);
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
        seek = new SeekBar(this); seek.setVisibility(View.GONE); seek.setPadding(dp(16), dp(8), dp(16), dp(8));
        root.addView(seek);
        LinearLayout bar = new LinearLayout(this); bar.setPadding(dp(4), dp(4), dp(4), dp(8));
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(0, dp(48), 1); w.setMargins(dp(4), 0, dp(4), 0);
        bar.addView(button(getString(R.string.lumia_review_play), v -> play()), w);
        bar.addView(button(getString(R.string.lumia_review_save_video), v -> exportVideo()), new LinearLayout.LayoutParams(w));
        bar.addView(button(getString(R.string.lumia_review_pick_frame), v -> { if (frameSaver != null) frameSaver.run(); else pickFrame(); }), new LinearLayout.LayoutParams(w));
        bar.addView(button(getString(R.string.gallery), v -> openGallery()), new LinearLayout.LayoutParams(w));
        root.addView(bar);
        rich = secure ? null : loadRich(this, uri); // over the lock screen: view only, like Windows
        if (rich != null) { // R14: Rich Capture versions of this HDR photo, like the Windows Rich Capture editor
            LinearLayout bar2 = new LinearLayout(this); bar2.setPadding(dp(4), 0, dp(4), dp(8));
            for (Map.Entry<String, byte[]> e : rich.entrySet()) {
                final String k = e.getKey();
                bar2.addView(button(richLabel(k), v -> showVersion(k)), new LinearLayout.LayoutParams(w));
            }
            bar2.addView(button(getString(R.string.lumia_review_save_version), v -> saveVersion()), new LinearLayout.LayoutParams(w));
            root.addView(bar2);
        }
        LumiaSystemBars.pad(root);
        setContentView(root);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            // onBackPressed() is no longer called with predictive back (targetSdk 36 on Android 16+).
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
        }
        try {
            load();
            if (stillOnly) status.setText(R.string.lumia_review_living_still);
            else play();
        } catch (Exception e) {
            Log.w(TAG, "LIVING_VIEWER_LOAD_FAILED " + e);
            if (secure || rich != null) { // plain photo (of this session / with Rich Capture versions): show it, no motion
                try { showPhotoOnly(); } catch (Exception e2) { finish(); }
            } else openGallery();
        }
    }

    private void showPhotoOnly() throws Exception {
        clip = null;
        loadPhoto();
        status.setText(rich != null ? getString(R.string.lumia_review_choose_version, String.join(" / ", labels()))
                : getString(R.string.lumia_review_session_photo));
    }

    private void load() throws Exception {
        try (ParcelFileDescriptor pfd = getContentResolver().openFileDescriptor(uri, "r");
             FileInputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            final FileChannel ch = in.getChannel();
            Map<String, LumiaOpcPackage.Part> parts = LumiaOpcPackage.parts(ch.size(), (o, l) -> {
                ByteBuffer b = ByteBuffer.allocate(l); ch.read(b, o); return b.array();
            });
            LumiaOpcPackage.Part mp4 = parts.get("formats/living/living.mp4");
            if (mp4 == null || mp4.deflated) throw new IllegalStateException("no living.mp4");
            ByteBuffer head = ByteBuffer.allocate((int) Math.min(ch.size(), 65536)); ch.read(head, 0);
            String subType = LumiaOpcPackage.subTypeOf(head.array());
            stillOnly = LumiaLivingMotion.isDisabled(subType);
            Log.i(TAG, "LIVING_VIEWER_SUBTYPE " + subType);
            clip = new File(getCacheDir(), "living-view.mp4");
            try (FileOutputStream out = new FileOutputStream(clip)) {
                ch.transferTo(mp4.offset, mp4.length, out.getChannel());
            }
        }
        loadPhoto();
        Log.i(TAG, "LIVING_VIEWER_OPEN " + uri + " clip=" + clip.length() + " secure=" + secure);
    }

    private void loadPhoto() throws Exception {
        // photo (downsampled) with its EXIF orientation
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inSampleSize = 4;
        Bitmap b;
        try (java.io.InputStream s = getContentResolver().openInputStream(uri)) { b = BitmapFactory.decodeStream(s, null, o); }
        try (java.io.InputStream s = getContentResolver().openInputStream(uri)) {
            int or = new ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            degrees = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180 : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        }
        if (b != null && degrees != 0) { Matrix m = new Matrix(); m.postRotate(degrees); b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); }
        photo.setImageBitmap(b);
    }

    // ---- R14 Rich Capture (.nar kept in the app's storage under the photo's name) ----
    private java.util.LinkedHashMap<String, byte[]> rich;
    private String richShown;

    static String displayName(Context c, Uri u) {
        try (android.database.Cursor cur = c.getContentResolver().query(u, new String[]{MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            return cur != null && cur.moveToFirst() ? cur.getString(0) : null;
        } catch (Exception e) { return null; }
    }

    /** True if a Rich Capture archive was saved for this photo. */
    public static boolean hasRich(Context c, Uri u) {
        File f = LumiaRichNar.fileFor(c, displayName(c, u));
        return f != null && f.isFile();
    }

    static java.util.LinkedHashMap<String, byte[]> loadRich(Context c, Uri u) {
        try {
            File f = LumiaRichNar.fileFor(c, displayName(c, u));
            if (f == null || !f.isFile()) return null;
            java.util.LinkedHashMap<String, byte[]> m = LumiaRichNar.read(java.nio.file.Files.readAllBytes(f.toPath()));
            Log.i(TAG, "RICH_VIEWER_OPEN " + f.getName() + " versions=" + m.keySet());
            return m.size() > 1 ? m : null;
        } catch (Exception e) { Log.w(TAG, "RICH_VIEWER_FAILED " + e); return null; }
    }

    private String richLabel(String k) {
        if (k.startsWith("Natural")) return getString(R.string.lumia_review_rich_natural);
        if (k.startsWith("Artistic")) return getString(R.string.lumia_review_rich_artistic);
        return getString(R.string.lumia_review_rich_original);
    }

    private java.util.List<String> labels() {
        java.util.List<String> l = new java.util.ArrayList<>();
        for (String k : rich.keySet()) l.add(richLabel(k));
        return l;
    }

    private void showVersion(String k) {
        byte[] j = rich.get(k);
        if (j == null) return;
        video.stopPlayback(); video.setVisibility(View.INVISIBLE); seek.setVisibility(View.GONE); frameSaver = null;
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inSampleSize = 4;
        Bitmap b = BitmapFactory.decodeByteArray(j, 0, j.length, o);
        int deg = 0;
        try {
            int or = new ExifInterface(new java.io.ByteArrayInputStream(j)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            deg = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180 : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (Exception ignored) {}
        if (b != null && deg != 0) { Matrix m = new Matrix(); m.postRotate(deg); b = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); }
        photo.setImageBitmap(b);
        richShown = k;
        status.setText(getString(R.string.lumia_review_rich_version, richLabel(k)));
        Log.i(TAG, "RICH_VIEWER_SHOW " + k);
    }

    private void saveVersion() {
        if (richShown == null) { Toast.makeText(this, R.string.lumia_review_rich_select_first, Toast.LENGTH_SHORT).show(); return; }
        ContentResolver cr = getContentResolver();
        Uri item = null;
        try {
            String base = displayName(this, uri);
            base = base == null ? "WP_" + stamp() : base.replaceFirst("\\.[^.]*$", "");
            item = insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    base + "_" + richShown.replace("HDR.jpg", "").replace(".jpg", "") + ".jpg", "image/jpeg", folder());
            try (OutputStream out = cr.openOutputStream(item)) { out.write(rich.get(richShown)); }
            publish(item);
            Log.i(TAG, "RICH_EXPORT " + richShown + " " + item);
            Toast.makeText(this, getString(R.string.lumia_review_rich_saved, richLabel(richShown), folder()), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            if (item != null) cr.delete(item, null, null);
            Log.w(TAG, "RICH_EXPORT_FAILED " + e);
        }
    }

    /** Subtype ends with .Disabled: Windows shows such an image as a still, so no automatic playback. */
    private boolean stillOnly;

    private void play() {
        if (clip == null) return;
        seek.setVisibility(View.GONE);
        video.setVisibility(View.VISIBLE);
        video.setVideoPath(clip.getPath());
        video.setOnCompletionListener(mp -> { video.setVisibility(View.INVISIBLE); status.setText(R.string.lumia_review_living_idle); });
        video.setOnErrorListener((mp, what, extra) -> { Log.w(TAG, "LIVING_VIEWER_PLAY_ERROR " + what + "/" + extra); video.setVisibility(View.INVISIBLE); return true; });
        video.start();
        status.setText(R.string.lumia_review_living_playing);
        Log.i(TAG, "LIVING_VIEWER_PLAY");
    }

    private String folder() {
        String loc = PreferenceManager.getDefaultSharedPreferences(this).getString(PreferenceKeys.SaveLocationPreferenceKey, "LumiaCamera");
        if (loc.startsWith("/") || loc.contains(":")) loc = "LumiaCamera";
        return "DCIM/" + loc;
    }

    private Uri insert(Uri collection, String name, String mime, String relPath) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        return getContentResolver().insert(collection, v);
    }

    private void publish(Uri item) {
        ContentValues v = new ContentValues(); v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        getContentResolver().update(item, v, null, null);
    }

    private String stamp() { return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()); }

    private void exportVideo() {
        if (clip == null) return;
        ContentResolver cr = getContentResolver();
        Uri item = null;
        try {
            item = insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "LI_" + stamp() + ".mp4", "video/mp4", folder());
            try (OutputStream out = cr.openOutputStream(item); FileInputStream in = new FileInputStream(clip)) {
                byte[] b = new byte[1 << 16]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
            publish(item);
            Log.i(TAG, "LIVING_EXPORT_VIDEO " + item + " bytes=" + clip.length());
            Toast.makeText(this, getString(R.string.lumia_review_video_saved, folder()), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            if (item != null) cr.delete(item, null, null);
            Log.w(TAG, "LIVING_EXPORT_VIDEO_FAILED " + e);
            Toast.makeText(this, R.string.lumia_review_video_save_failed, Toast.LENGTH_LONG).show();
        }
    }

    private void pickFrame() {
        if (clip == null) return;
        video.stopPlayback(); video.setVisibility(View.INVISIBLE);
        final MediaMetadataRetriever r = new MediaMetadataRetriever();
        r.setDataSource(clip.getPath());
        String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
        final long durMs = d == null ? 1000 : Long.parseLong(d);
        seek.setMax((int) durMs); seek.setProgress((int) durMs); seek.setVisibility(View.VISIBLE);
        status.setText(R.string.lumia_review_seek_frame);
        final Bitmap[] current = {null};
        SeekBar.OnSeekBarChangeListener l = new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                Bitmap f = r.getFrameAtTime(p * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
                if (f != null) { current[0] = f; photo.setImageBitmap(f); }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {}
            @Override public void onStopTrackingTouch(SeekBar s) {}
        };
        seek.setOnSeekBarChangeListener(l);
        l.onProgressChanged(seek, (int) durMs, false);
        retriever = r;
        frameSaver = () -> saveFrame(current[0]); // second press of "Wybierz klatkę" saves the chosen frame
    }

    private Runnable frameSaver;
    private MediaMetadataRetriever retriever;

    @Override public void onBackPressed() {
        if (seek.getVisibility() == View.VISIBLE) { seek.setVisibility(View.GONE); frameSaver = null; releaseRetriever(); play(); return; }
        super.onBackPressed();
    }

    private void saveFrame(Bitmap frame) {
        if (frame == null) return;
        ContentResolver cr = getContentResolver();
        Uri item = null;
        try {
            item = insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "LI_" + stamp() + "_frame.jpg", "image/jpeg", folder());
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            frame.compress(Bitmap.CompressFormat.JPEG, 95, o);
            try (OutputStream out = cr.openOutputStream(item)) { out.write(o.toByteArray()); }
            publish(item);
            Log.i(TAG, "LIVING_EXPORT_FRAME " + item + " " + frame.getWidth() + "x" + frame.getHeight());
            Toast.makeText(this, getString(R.string.lumia_review_frame_saved, folder()), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            if (item != null) cr.delete(item, null, null);
            Log.w(TAG, "LIVING_EXPORT_FRAME_FAILED " + e);
        }
    }

    private void openGallery() {
        if (secure) {
            // the gallery shows every photo: Windows asks to unlock first
            android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isKeyguardLocked()) {
                km.requestDismissKeyguard(this, new android.app.KeyguardManager.KeyguardDismissCallback() {
                    @Override public void onDismissSucceeded() { secure = false; openGallery(); }
                });
                return;
            }
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/jpeg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            Toast.makeText(this, R.string.no_gallery_app, Toast.LENGTH_LONG).show();
        }
        finish();
    }

    private void releaseRetriever() { if (retriever != null) { try { retriever.release(); } catch (Exception ignored) {} retriever = null; } }

    @Override protected void onDestroy() {
        releaseRetriever();
        if (clip != null) //noinspection ResultOfMethodCallIgnored
            clip.delete();
        super.onDestroy();
    }
}
