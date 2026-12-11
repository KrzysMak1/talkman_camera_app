// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

/** Copies encoded video and audio to a fresh MP4 alongside the source media item. */
public final class VideoTrimmer {
    private static final String TAG = "LumiaVideoTrimmer"; // Logcat tag for export failures.
    private static final String MP4 = "video/mp4"; // MIME type for MediaMuxer MPEG-4 output.
    private static final int LEGACY_BUFFER_BYTES = 16 * 1024 * 1024; // Before API 28 sample sizes are unavailable.
    private static final int INITIAL_BUFFER_BYTES = 256 * 1024; // Initial sample buffer for size-aware extractors.

    private VideoTrimmer() {}

    /**
     * Blocking; call on a worker thread. The start snaps to the preceding video sync frame
     * (or the requested timestamp when it is a sync frame). Timestamps in the new file are
     * offset by that sync frame's presentation time. The requested end is exclusive.
     */
    public static Uri trim(Context context, Uri source, long startUs, long endUs) throws IOException {
        if (startUs < 0 || endUs <= startUs) {
            throw new IllegalArgumentException("Invalid trim interval");
        }

        ContentResolver resolver = context.getContentResolver();
        Uri mediaItem = findMediaItem(context, source);
        List<String> segments = mediaItem.getPathSegments();
        if (segments.size() < 3 || !"media".equals(mediaItem.getAuthority())) {
            throw new IOException("Source has no MediaStore collection");
        }

        Uri.Builder collection = mediaItem.buildUpon().path(null).clearQuery().fragment(null);
        boolean scoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        String pathColumn = scoped ? MediaStore.MediaColumns.RELATIVE_PATH : MediaStore.MediaColumns.DATA;
        String[] columns = scoped
                ? new String[] {MediaStore.MediaColumns.DISPLAY_NAME, pathColumn, MediaStore.MediaColumns.VOLUME_NAME}
                : new String[] {MediaStore.MediaColumns.DISPLAY_NAME, pathColumn};
        String filename;
        String path;
        try (Cursor row = resolver.query(mediaItem, columns, null, null, null)) {
            if (row == null || !row.moveToFirst()) {
                throw new IOException("Source is missing from MediaStore");
            }
            filename = row.getString(0);
            path = row.getString(1);
            String volume = scoped ? row.getString(2) : segments.get(0);
            if (volume == null || path == null) {
                throw new IOException("Source volume or folder is unavailable");
            }
            collection.appendPath(volume);
        }
        for (String segment : segments.subList(1, segments.size() - 1)) {
            collection.appendPath(segment);
        }

        if (filename == null || filename.isEmpty()) {
            throw new IOException("Source display name is unavailable");
        }
        int extension = filename.lastIndexOf('.');
        String stem = extension > 0 ? filename.substring(0, extension) : filename;
        // Keep a long source name within the filesystem component limit after adding the suffix.
        stem = stem.substring(0, stem.offsetByCodePoints(0, Math.min(48, stem.codePointCount(0, stem.length()))));
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.MIME_TYPE, MP4);

        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(context, source, null);
            int video = firstVideoTrack(extractor);
            extractor.selectTrack(video);
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            long anchorUs = extractor.getSampleTime();
            if (anchorUs < 0 || anchorUs > startUs
                    || (extractor.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) == 0) {
                throw new IOException("No preceding video sync frame");
            }

            if (scoped) {
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, stem + "_trim.mp4");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH, path);
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);
                return writePending(resolver, collection.build(), mediaItem, values,
                        extractor, video, anchorUs, endUs);
            }
            return writeLegacy(resolver, collection.build(), values, new File(path).getParentFile(),
                    stem, extractor, video, anchorUs, endUs);
        } finally {
            extractor.release();
        }
    }

    private static Uri findMediaItem(Context context, Uri source) throws IOException {
        if ("media".equals(source.getAuthority())) {
            return source;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && DocumentsContract.isDocumentUri(context, source)) {
            Uri item = MediaStore.getMediaUri(context, source);
            if (item != null) {
                return item;
            }
        }
        if (ContentResolver.SCHEME_FILE.equals(source.getScheme())) {
            try (Cursor row = context.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    new String[] {MediaStore.Video.Media._ID}, MediaStore.MediaColumns.DATA + "=?",
                    new String[] {source.getPath()}, null)) {
                if (row != null && row.moveToFirst()) {
                    return ContentUris.withAppendedId(
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, row.getLong(0));
                }
            }
        }
        throw new IOException("Source has no resolvable MediaStore item");
    }

    private static Uri writePending(ContentResolver resolver, Uri collection, Uri original,
            ContentValues values, MediaExtractor extractor, int video, long startUs, long endUs)
            throws IOException {
        Uri output;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bundle placement = new Bundle();
            placement.putParcelable(MediaStore.QUERY_ARG_RELATED_URI, original);
            output = resolver.insert(collection, values, placement);
        } else {
            output = resolver.insert(collection, values);
        }
        // The aggregate and volume-specific item URIs can name the same row.
        if (output == null || ContentUris.parseId(original) == ContentUris.parseId(output)) {
            throw new IOException("Could not allocate a separate MediaStore item");
        }
        boolean published = false;
        try {
            try (ParcelFileDescriptor descriptor = resolver.openFileDescriptor(output, "rw")) {
                if (descriptor == null) {
                    throw new IOException("Could not open the new media item");
                }
                mux(new MediaMuxer(descriptor.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
                        extractor, video, startUs, endUs);
            }
            ContentValues ready = new ContentValues();
            ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
            if (resolver.update(output, ready, null, null) != 1) {
                throw new IOException("Could not publish the trimmed video");
            }
            published = true;
            return output;
        } finally {
            if (!published) {
                // Roll back only this call's newly inserted pending item.
                try {
                    resolver.delete(output, null, null);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Could not discard failed pending export", e);
                }
            }
        }
    }

    private static Uri writeLegacy(ContentResolver resolver, Uri collection, ContentValues values, File folder,
            String stem, MediaExtractor extractor, int video, long startUs, long endUs) throws IOException {
        if (folder == null) {
            throw new IOException("Could not locate the source folder");
        }
        // Atomically reserve an unused sibling path before MediaMuxer opens it.
        File output = File.createTempFile(stem + "_trim_", ".mp4", folder);
        boolean published = false;
        try {
            mux(new MediaMuxer(output.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4),
                    extractor, video, startUs, endUs);
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, output.getName());
            values.put(MediaStore.MediaColumns.DATA, output.getAbsolutePath());
            Uri item = resolver.insert(collection, values);
            if (item == null) {
                throw new IOException("Could not publish the trimmed video");
            }
            published = true;
            return item;
        } finally {
            if (!published && !output.delete()) {
                Log.w(TAG, "Could not discard failed legacy export");
            }
        }
    }

    private static int firstVideoTrack(MediaExtractor extractor) throws IOException {
        for (int track = 0; track < extractor.getTrackCount(); track++) {
            String mime = extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith("video/")) {
                return track;
            }
        }
        throw new IOException("Source has no video track");
    }

    private static void mux(MediaMuxer muxer, MediaExtractor extractor, int video, long startUs, long endUs)
            throws IOException {
        try {
            int[] trackMap = new int[extractor.getTrackCount()];
            Arrays.fill(trackMap, -1);
            int trackCount = 0;
            MediaFormat picture = extractor.getTrackFormat(video);
            if (picture.containsKey(MediaFormat.KEY_ROTATION)) {
                muxer.setOrientationHint(picture.getInteger(MediaFormat.KEY_ROTATION));
            }
            for (int track = 0; track < trackMap.length; track++) {
                MediaFormat format = extractor.getTrackFormat(track);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if (track == video || (mime != null && mime.startsWith("audio/"))) {
                    trackMap[track] = muxer.addTrack(format);
                    if (track != video) {
                        extractor.selectTrack(track);
                    }
                    trackCount++;
                }
            }
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
            muxer.start();
            copySamples(extractor, muxer, trackMap, trackCount, video, startUs, endUs);
            muxer.stop();
        } finally {
            muxer.release();
        }
    }

    private static void copySamples(MediaExtractor extractor, MediaMuxer muxer, int[] trackMap, int tracksLeft,
            int video, long startUs, long endUs) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocateDirect(
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P ? INITIAL_BUFFER_BYTES : LEGACY_BUFFER_BYTES);
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        boolean[] ended = new boolean[trackMap.length];
        boolean wroteVideo = false;
        int track;
        while (tracksLeft > 0 && (track = extractor.getSampleTrackIndex()) >= 0) {
            long timeUs = extractor.getSampleTime();
            if (!ended[track] && timeUs >= endUs) {
                // Retain a decode-order prefix per track, including for reordered video.
                ended[track] = true;
                tracksLeft--;
            }
            if (!ended[track] && timeUs >= startUs) {
                int flags = extractor.getSampleFlags();
                if ((flags & (MediaExtractor.SAMPLE_FLAG_ENCRYPTED | MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME)) != 0) {
                    throw new IOException("Source has an unsupported encoded sample");
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    long sampleSize = extractor.getSampleSize();
                    if (sampleSize < 0 || sampleSize > Integer.MAX_VALUE) {
                        throw new IOException("Invalid encoded sample size");
                    }
                    if (sampleSize > buffer.capacity()) {
                        long growth = Math.min(Integer.MAX_VALUE, 2L * buffer.capacity());
                        buffer = ByteBuffer.allocateDirect((int) Math.max(sampleSize, growth));
                    }
                }
                buffer.clear();
                int size = extractor.readSampleData(buffer, 0);
                if (size <= 0 || size > buffer.capacity()) {
                    throw new IOException("Could not read a complete encoded sample");
                }
                boolean sync = (flags & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                if (track == video && !wroteVideo && (!sync || timeUs != startUs)) {
                    throw new IOException("Video did not start at the selected sync frame");
                }
                info.set(0, size, timeUs - startUs, sync ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                muxer.writeSampleData(trackMap[track], buffer, info);
                wroteVideo |= track == video;
            }
            if (!extractor.advance()) {
                break;
            }
        }
        if (!wroteVideo) {
            throw new IOException("Selected interval contains no video");
        }
    }
}
