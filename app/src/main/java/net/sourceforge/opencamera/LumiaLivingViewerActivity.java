/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.preference.PreferenceManager;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Map;

/** Entry of the viewer for Living Images and Rich Capture photos (R16/R14) and for the photos of a
 *  lock-screen session, plus the file operations on them. The screen itself is the common viewer of
 *  {@link LumiaMediaReviewActivity}: the motion plays and then the photo stays, "save video" exports
 *  formats/living/living.mp4 and "choose frame" saves a frame as a photo. Works for Aparat files and for
 *  WP_*_LI.jpg files from Windows. */
public final class LumiaLivingViewerActivity extends LumiaMediaReviewActivity {
    private static final String TAG = "LumiaLivingViewer";
    public static final String EXTRA_SECURE = "lumia_secure";
    /** Start of the camera session launched over the lock screen (0 = not locked). */
    public static volatile long secureSessionStartMs;

    /** Media saved during the current lock-screen camera session. */
    public static boolean inSecureSession(Context context, Uri uri) {
        if (secureSessionStartMs == 0 || uri == null) return false;
        try (android.database.Cursor c = context.getContentResolver().query(uri, new String[]{MediaStore.MediaColumns.DATE_ADDED}, null, null, null)) {
            return c != null && c.moveToFirst() && addedInSession(c.getLong(0));
        } catch (Exception e) {
            return false;
        }
    }

    static boolean addedInSession(long dateAddedSeconds) {
        return secureSessionStartMs != 0 && dateAddedSeconds * 1000L >= secureSessionStartMs - 2000;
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

    /** Copies the motion of a Living Image into {@code clip}.
     *  @return true if the subtype ends with .Disabled: Windows shows such an image as a still. */
    static boolean extractMotion(Context context, Uri uri, File clip) throws Exception {
        try (ParcelFileDescriptor pfd = context.getContentResolver().openFileDescriptor(uri, "r");
             FileInputStream in = new FileInputStream(pfd.getFileDescriptor())) {
            final FileChannel ch = in.getChannel();
            Map<String, LumiaOpcPackage.Part> parts = LumiaOpcPackage.parts(ch.size(), (o, l) -> {
                ByteBuffer b = ByteBuffer.allocate(l); ch.read(b, o); return b.array();
            });
            LumiaOpcPackage.Part mp4 = parts.get("formats/living/living.mp4");
            if (mp4 == null || mp4.deflated) throw new IllegalStateException("no living.mp4");
            ByteBuffer head = ByteBuffer.allocate((int) Math.min(ch.size(), 65536)); ch.read(head, 0);
            String subType = LumiaOpcPackage.subTypeOf(head.array());
            Log.i(TAG, "LIVING_VIEWER_SUBTYPE " + subType);
            try (FileOutputStream out = new FileOutputStream(clip)) {
                ch.transferTo(mp4.offset, mp4.length, out.getChannel());
            }
            Log.i(TAG, "LIVING_VIEWER_OPEN " + uri + " clip=" + clip.length());
            return LumiaLivingMotion.isDisabled(subType);
        }
    }

    // ---- R14 Rich Capture (.nar kept in the app's storage under the photo's name) ----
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

    static String richLabel(Context c, String key) {
        if (key.startsWith("Natural")) return c.getString(R.string.lumia_review_rich_natural);
        if (key.startsWith("Artistic")) return c.getString(R.string.lumia_review_rich_artistic);
        return c.getString(R.string.lumia_review_rich_original);
    }

    // ---- exports: always a new media item, never a change of the viewed file ----
    static String folder(Context c) {
        String loc = PreferenceManager.getDefaultSharedPreferences(c).getString(PreferenceKeys.SaveLocationPreferenceKey, "LumiaCamera");
        if (loc.startsWith("/") || loc.contains(":")) loc = "LumiaCamera";
        return "DCIM/" + loc;
    }

    /** Publishes a new photo or video in the camera folder; the pending row is removed on failure. */
    static Uri saveNew(Context c, boolean video, String name, InputStream content) throws IOException {
        ContentResolver cr = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, video ? "video/mp4" : "image/jpeg");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, folder(c));
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri item = cr.insert(video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
        if (item == null) throw new IOException("no media row");
        boolean done = false;
        try {
            try (OutputStream out = cr.openOutputStream(item)) {
                if (out == null) throw new IOException("no stream");
                byte[] b = new byte[1 << 16]; int n; while ((n = content.read(b)) > 0) out.write(b, 0, n);
            }
            ContentValues publish = new ContentValues(); publish.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(item, publish, null, null);
            done = true;
            return item;
        } finally {
            if (!done) cr.delete(item, null, null);
        }
    }
}
