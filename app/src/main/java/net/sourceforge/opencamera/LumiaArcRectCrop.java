// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Pack an MCU-aligned horizontal NV12 crop directly from a complete render. */
final class LumiaArcRectCrop {
    private static final int BAND_ROWS = 16;
    private LumiaArcRectCrop() {}

    interface ReadAt {
        int read(byte[] dst, int at, int count, long position) throws Exception;
    }

    static boolean eligible(int width, int height, int left, int top,
                            int cropWidth, int rows, long offset) {
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192
                || cropWidth <= 0 || cropWidth >= width || rows <= 0 || rows > height
                || left < 0 || left > width - cropWidth || top < 0 || top > height - rows
                || offset < 0 || ((width | height | cropWidth | rows) & 15) != 0
                || ((left | top) & 1) != 0)
            return false;
        long pixels = (long) width * height;
        return pixels <= 24L * 1024 * 1024 && offset <= Long.MAX_VALUE - (pixels + pixels / 2);
    }

    /** Source NV12, destination tightly packed NV12. One bounded read band
     * per plane at a time; no bytes outside the selected rows reach the output. */
    static byte[] read(ReadAt input, int width, int height, int left, int top,
                       int cropWidth, int rows, long offset) throws Exception {
        if (!eligible(width, height, left, top, cropWidth, rows, offset))
            throw new IllegalArgumentException("rect crop geometry");
        int yBytes = cropWidth * rows;
        byte[] packed = new byte[yBytes + yBytes / 2];
        byte[] band = new byte[(BAND_ROWS - 1) * width + cropWidth];
        readPlane(input, band, packed, 0, width, left, top, cropWidth, rows, offset);
        readPlane(input, band, packed, yBytes, width, left, top / 2, cropWidth, rows / 2,
                offset + (long) width * height);
        return packed;
    }

    private static void readPlane(ReadAt input, byte[] band, byte[] packed, int dest,
                                  int width, int left, int top, int cropWidth, int rows,
                                  long planeOffset) throws Exception {
        for (int first = 0; first < rows; first += BAND_ROWS) {
            int count = Math.min(BAND_ROWS, rows - first);
            // Span from the first selected pixel to the end of the last selected
            // row. Intermediate column gaps are read but never copied to output.
            int span = (count - 1) * width + cropWidth;
            long position = planeOffset + (long) (top + first) * width + left;
            readFull(input, band, span, position);
            for (int i = 0; i < count; i++)
                System.arraycopy(band, i * width, packed, dest + (first + i) * cropWidth, cropWidth);
        }
    }

    private static void readFull(ReadAt input, byte[] dst, int count, long position) throws Exception {
        int done = 0;
        while (done < count) {
            int n = input.read(dst, done, count - done, position + done);
            if (n <= 0 || n > count - done) throw new IllegalStateException("short NV12 crop");
            done += n;
        }
    }
}
