// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import androidx.exifinterface.media.ExifInterface;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Lossless preparation of a Windows ARC render for the existing JPEG writer. */
final class LumiaArcJpeg {
    private LumiaArcJpeg() {}

    /** Only the even crop's chroma pairs reach YuvImage. Leave the luma and stride intact. */
    static void swapCrop(byte[] data, int stride, int height, int left, int top,
                         int width, int rows) {
        int begin = stride * height + top / 2 * stride + left;
        int chromaRows = rows / 2;
        if ((long) width * chromaRows < 1024 * 1024
                || Runtime.getRuntime().availableProcessors() < 2) {
            swapRows(data, stride, begin, width, chromaRows);
            return;
        }

        int halfRows = chromaRows / 2;
        int middle = begin + halfRows * stride;
        Thread worker;
        try {
            worker = new Thread(() -> swapRows(data, stride, begin, width, halfRows),
                    "LumiaArcChroma");
            worker.start();
        } catch (SecurityException | OutOfMemoryError unavailable) {
            // No thread started. Convert the complete crop on the saver thread.
            swapRows(data, stride, begin, width, chromaRows);
            return;
        }
        swapRows(data, stride, middle, width, chromaRows - halfRows);
        boolean interrupted = false;
        while (true) {
            try {
                worker.join();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    private static void swapRows(byte[] data, int stride, int start, int width, int rows) {
        for (int row = 0; row < rows; row++, start += stride) {
            for (int i = start, end = start + width; i < end; i += 2) {
                byte u = data[i];
                data[i] = data[i + 1];
                data[i + 1] = u;
            }
        }
    }

    // NOT 1:1 with Windows. Use the RAW's selected zoom, including software
    // crops, and its own AWB mode when the JPEG donor is a different frame.
    static void captureTags(ExifInterface donor, boolean enabled, float zoom, Integer wb) {
        if (!enabled) return;
        if (zoom >= 1f && zoom <= 8f) {
            int q16 = zoom <= 1.005f ? 0 : Math.round(zoom * 65536);
            // AndroidX accepts a decimal string for this rational compatibility tag.
            donor.setAttribute(ExifInterface.TAG_DIGITAL_ZOOM_RATIO, Double.toString(q16 / 65536.0));
        }
        if (wb != null) {
            int preset = LumiaArcWord.windowsAwbMode(wb);
            int source = preset == 1 ? 1 : preset == 2 ? 10 : preset == 3 ? 3 : preset == 4 ? 2 : 0;
            donor.setAttribute(ExifInterface.TAG_LIGHT_SOURCE, Integer.toString(source));
        }
    }

    static void copyTags(ExifInterface src, ExifInterface dst, int rotation, int flash,
                         long exposureNs, int sensitivity) throws IllegalAccessException {
        for (Field field : ExifInterface.class.getFields()) {
            if (!field.getName().startsWith("TAG_") || field.getType() != String.class) continue;
            String tag = (String) field.get(null);
            String v = src.getAttribute(tag);
            if (v == null) continue;
            switch (tag) {
                case ExifInterface.TAG_IMAGE_WIDTH: case ExifInterface.TAG_IMAGE_LENGTH:
                case ExifInterface.TAG_PIXEL_X_DIMENSION: case ExifInterface.TAG_PIXEL_Y_DIMENSION:
                case ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT:
                case ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH:
                case ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH:
                case ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH:
                case ExifInterface.TAG_ORIENTATION:
                    continue;
            }
            try { dst.setAttribute(tag, v); } catch (Exception ignored) {}
        }
        int o = rotation == 90 ? ExifInterface.ORIENTATION_ROTATE_90
                : rotation == 180 ? ExifInterface.ORIENTATION_ROTATE_180
                : rotation == 270 ? ExifInterface.ORIENTATION_ROTATE_270
                : ExifInterface.ORIENTATION_NORMAL;
        String srcOrientation = src.getAttribute(ExifInterface.TAG_ORIENTATION);
        dst.setAttribute(ExifInterface.TAG_ORIENTATION,
                rotation != 0 || srcOrientation == null ? String.valueOf(o) : srcOrientation);
        if (flash >= 0)
            dst.setAttribute(ExifInterface.TAG_FLASH, Integer.toString(flash));
        if (exposureNs > 0 && sensitivity > 0) {
            // The donor JPEG can report different AEC values from the RAW we rendered.
            double seconds = exposureNs / 1e9;
            dst.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, Double.toString(seconds));
            long apex = Math.round(-Math.log(seconds) / Math.log(2.0) * 1000000);
            dst.setAttribute(ExifInterface.TAG_SHUTTER_SPEED_VALUE, apex + "/1000000");
            // The donor's ISO 12232 fields describe its own sensitivity, not this RAW.
            // A value of 65535 may represent a larger value, so do not infer an exact mismatch.
            int donorSensitivity = src.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0);
            if (donorSensitivity > 0 && donorSensitivity < 65535 && sensitivity < 65535
                    && donorSensitivity != sensitivity) {
                dst.setAttribute(ExifInterface.TAG_SENSITIVITY_TYPE, null);
                dst.setAttribute(ExifInterface.TAG_STANDARD_OUTPUT_SENSITIVITY, null);
                dst.setAttribute(ExifInterface.TAG_RECOMMENDED_EXPOSURE_INDEX, null);
                dst.setAttribute(ExifInterface.TAG_ISO_SPEED, null);
                dst.setAttribute(ExifInterface.TAG_ISO_SPEED_LATITUDE_YYY, null);
                dst.setAttribute(ExifInterface.TAG_ISO_SPEED_LATITUDE_ZZZ, null);
            }
            dst.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, Integer.toString(sensitivity));
        }
        dst.setAttribute(ExifInterface.TAG_SOFTWARE, "Aparat Lumia / Windows ARC");
    }

    /** The pinned ExifInterface 1.4.2 (unminified) uses this serializer in
     * saveAttributes(). Fresh YuvImage/Bitmap JPEGs have no EXIF thumbnail
     * to cache before serialization. The caller uses saveAttributes() if
     * the dependency's private method is missing or fails. */
    static byte[] writeExif(ExifInterface src, byte[] encoded, int rotation, int flash,
                            long exposureNs, int sensitivity) throws Exception {
        ByteArrayInputStream pixels = new ByteArrayInputStream(encoded);
        ExifInterface dst = new ExifInterface(pixels);
        if (dst.hasThumbnail()) throw new IOException("unexpected ARC JPEG thumbnail");
        copyTags(src, dst, rotation, flash, exposureNs, sensitivity);
        pixels.reset();
        ByteArrayOutputStream out = new ByteArrayOutputStream(encoded.length + 4096);
        Method writer = ExifInterface.class.getDeclaredMethod(
                "saveJpegAttributes", InputStream.class, OutputStream.class);
        writer.setAccessible(true);
        writer.invoke(dst, pixels, out);
        return out.toByteArray();
    }
}
