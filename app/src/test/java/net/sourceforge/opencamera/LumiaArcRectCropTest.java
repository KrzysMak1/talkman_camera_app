// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class LumiaArcRectCropTest {
    private static byte sample(long pos) {
        return (byte) (pos * 29 ^ (pos >>> 4) ^ (pos >>> 11));
    }

    private static final class Span {
        final long start;
        final int length;
        Span(long start, int length) {
            this.start = start;
            this.length = length;
        }
    }

    private static void plane(List<Span> spans, long offset, int width, int left,
                              int top, int cropWidth, int rows) {
        for (int first = 0; first < rows; first += 16) {
            int last = Math.min(first + 16, rows) - 1;
            long start = offset + (long) (top + first) * width + left;
            long end = offset + (long) (top + last) * width + left + cropWidth;
            spans.add(new Span(start, (int) (end - start)));
        }
    }

    private static void check(int width, int height, int left, int top,
                              int cropWidth, int rows, long offset, int chunk) throws Exception {
        assertTrue(LumiaArcRectCrop.eligible(width,height,left,top,cropWidth,rows,offset));
        List<Span> spans = new ArrayList<>();
        long ySize = (long) width * height;
        long sourceEnd = offset + ySize + ySize / 2;
        plane(spans, offset, width, left, top, cropWidth, rows);
        plane(spans, offset + ySize, width, left, top / 2, cropWidth, rows / 2);
        int[] state = {0, 0};
        byte[] packed = LumiaArcRectCrop.read((dst, at, count, pos) -> {
            assertTrue(state[0] < spans.size());
            Span expected = spans.get(state[0]);
            assertEquals(state[1], at);
            assertEquals(expected.start + state[1], pos);
            assertEquals(expected.length - state[1], count);
            assertTrue(pos >= offset && pos + count <= sourceEnd);
            assertTrue(dst.length <= 16 * width);
            int n = Math.min(chunk, count);
            for (int i = 0; i < n; i++) dst[at + i] = sample(pos + i);
            state[1] += n;
            if (state[1] == expected.length) {
                state[0]++;
                state[1] = 0;
            }
            return n;
        },width,height,left,top,cropWidth,rows,offset);
        assertEquals(spans.size(), state[0]);
        assertEquals(0, state[1]);
        int packedY = cropWidth * rows;
        assertEquals(packedY + packedY / 2, packed.length);
        for (int y = 0; y < rows; y++) {
            for (int x = 0; x < cropWidth; x++)
                assertEquals(sample(offset + (long) (top + y) * width + left + x),
                        packed[y * cropWidth + x]);
        }
        for (int y = 0; y < rows / 2; y++) {
            for (int x = 0; x < cropWidth; x++)
                assertEquals(sample(offset + ySize + (long) (top / 2 + y) * width + left + x),
                        packed[packedY + y * cropWidth + x]);
        }
    }

    @Test
    public void ordinaryHorizontalAndRectangularCropsReadExactBandsAndBytes() throws Exception {
        check(64, 64, 16, 0, 32, 64, 0, 17);
        check(128, 96, 32, 18, 64, 48, 37, 89);
        check(128, 64, 2, 2, 112, 16, 56, 4096);
    }

    @Test
    public void realRearStillAndTwoTimesCropReadExactSelectedBytes() throws Exception {
        check(5344, 3744, 176, 0, 4992, 3744, 56, 1 << 20);
        check(5344, 3744, 1424, 936, 2496, 1872, 0, 4093);
        assertEquals(28035072L, 4992L * 3744 * 3 / 2);
        assertEquals(7008768L, 2496L * 1872 * 3 / 2);
    }
}
