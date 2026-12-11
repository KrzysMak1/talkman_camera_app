// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** R07: main face for 3A as chosen by Windows LumiaDeviceMFT CProcessor_FaceTracker::CalculateFaceWeights
 *  (0x1002ac90, RE 22.11.2026):
 *  - weight[i] = face width * height (up to 10 faces, u32);
 *  - if a main face was chosen before: the face whose centre is nearest (squared distance, first wins on ties)
 *    to that face's centre gets weight * 1.5;
 *  - the face whose centre is nearest to the frame centre gets weight * 2.5 (both can apply: * 3.75);
 *  - main face = first maximum weight (index 0 if all weights are 0); its centre is kept for the next frame.
 *  CProcessor_FaceTracker::SaveFaceRoi then hands only that face to 3A ("FaceRoi": IsSet, RoiRectangle
 *  normalised x/y/w/h to the frame, IsAppliedTo3A). Integer details follow the ARM code (C division, u32 truncation).
 *  Not thread-safe; one instance per camera. */
public class LumiaFaceWeights {
    static final int MAX_FACES = 10;
    private boolean has_previous;
    private int prev_x, prev_y;
    private final long[] weights = new long[MAX_FACES];
    private int count;

    /** faces: {left, top, right, bottom} in frame pixels; returns the main face index or -1 without faces. */
    public int mainFace(int[][] faces, int frameWidth, int frameHeight) {
        count = Math.min(faces.length, MAX_FACES);
        java.util.Arrays.fill(weights, 0);
        if( count == 0 )
            return -1;
        int fx = frameWidth / 2, fy = frameHeight / 2;
        long best_prev = Integer.MAX_VALUE, best_centre = Integer.MAX_VALUE;
        int prev_idx = 0, centre_idx = 0;
        for(int i = 0; i < count; i++) {
            int[] r = faces[i];
            int cx = r[0] + (r[2] - r[0]) / 2, cy = r[1] + (r[3] - r[1]) / 2;
            weights[i] = ((long)(r[2] - r[0]) * (r[3] - r[1])) & 0xffffffffL;
            if( has_previous ) {
                long d = (long)(prev_x - cx) * (prev_x - cx) + (long)(prev_y - cy) * (prev_y - cy);
                if( d < best_prev ) {
                    best_prev = d;
                    prev_idx = i;
                }
            }
            long d = (long)(fx - cx) * (fx - cx) + (long)(fy - cy) * (fy - cy);
            if( d < best_centre ) {
                best_centre = d;
                centre_idx = i;
            }
        }
        if( has_previous )
            weights[prev_idx] = (long)(weights[prev_idx] * 1.5);
        weights[centre_idx] = (long)(weights[centre_idx] * 2.5);
        int main = 0;
        long max = 0;
        for(int i = 0; i < count; i++) {
            if( weights[i] > max ) {
                max = weights[i];
                main = i;
            }
        }
        int[] r = faces[main];
        prev_x = r[0] + (r[2] - r[0]) / 2;
        prev_y = r[1] + (r[3] - r[1]) / 2;
        has_previous = true;
        return main;
    }

    /** Weights of the last call (for tests / logging). */
    public long[] weights() {
        return java.util.Arrays.copyOf(weights, count);
    }

    public void reset() {
        has_previous = false;
    }
}
