// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;

import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/** Downsampled, upright bitmaps for the viewer. Call off the UI thread. */
public final class ViewerBitmaps {
    private interface Opener {
        InputStream open() throws IOException;
    }

    private ViewerBitmaps() {}

    public static Bitmap photo(ContentResolver resolver, Uri uri, int limit) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return decode(ImageDecoder.createSource(resolver, uri), limit);
        }
        return legacy(() -> {
            InputStream stream = resolver.openInputStream(uri);
            if (stream == null) throw new IOException("Missing image");
            return stream;
        }, limit);
    }

    public static Bitmap bytes(byte[] jpeg, int limit) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return decode(ImageDecoder.createSource(ByteBuffer.wrap(jpeg)), limit);
        }
        return legacy(() -> new ByteArrayInputStream(jpeg), limit);
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private static Bitmap decode(ImageDecoder.Source source, int limit) throws IOException {
        return ImageDecoder.decodeBitmap(source, (decoder, info, ignored) -> {
            int width = info.getSize().getWidth();
            int height = info.getSize().getHeight();
            int longest = Math.max(width, height);
            if (longest > limit) {
                float scale = (float) limit / longest;
                decoder.setTargetSize(Math.max(1, Math.round(width * scale)),
                        Math.max(1, Math.round(height * scale)));
            }
        });
    }

    private static Bitmap legacy(Opener source, int limit) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream stream = source.open()) {
            BitmapFactory.decodeStream(stream, null, options);
        }
        options.inJustDecodeBounds = false;
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > limit) {
            options.inSampleSize *= 2;
        }
        Bitmap bitmap;
        try (InputStream stream = source.open()) {
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        }
        if (bitmap == null) throw new IOException("Invalid image");
        try (InputStream stream = source.open()) {
            ExifInterface exif = new ExifInterface(stream);
            Matrix transform = new Matrix();
            if (exif.isFlipped()) transform.setScale(-1f, 1f);
            transform.postRotate(exif.getRotationDegrees());
            if (!transform.isIdentity()) {
                return Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
            }
        } catch (IOException ignored) {
            // A photo without readable orientation is shown as stored.
        }
        return bitmap;
    }

    /** The frame at {@code microseconds}, at most {@code limit} pixels on its longer side. */
    public static Bitmap frame(MediaMetadataRetriever retriever, long microseconds, int limit) {
        Bitmap frame = retriever.getFrameAtTime(microseconds, MediaMetadataRetriever.OPTION_CLOSEST);
        if (frame == null || Math.max(frame.getWidth(), frame.getHeight()) <= limit) return frame;
        float scale = (float) limit / Math.max(frame.getWidth(), frame.getHeight());
        return Bitmap.createScaledBitmap(frame, Math.max(1, Math.round(frame.getWidth() * scale)),
                Math.max(1, Math.round(frame.getHeight() * scale)), true);
    }

    public static long duration(MediaMetadataRetriever retriever) {
        String value = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
        try {
            return value == null ? 0 : Long.parseLong(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public static MediaMetadataRetriever open(Context context, Uri uri) {
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(context, uri);
            return retriever;
        } catch (RuntimeException e) {
            release(retriever);
            throw e;
        }
    }

    public static void release(MediaMetadataRetriever retriever) {
        if (retriever == null) return;
        try {
            retriever.release();
        } catch (IOException | RuntimeException ignored) {
            // Nothing to recover: the retriever is being dropped.
        }
    }
}
