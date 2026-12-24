// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** B01: the main face of a still for the Windows ARC (talkman-icarosd protocol v11, sent just
 *  before the render request). Geometry, choice and encoding only, no Android types.
 *
 *  The main face is chosen as in Windows (LumiaFaceWeights, CalculateFaceWeights). The box sent is
 *  {left, top, width, height} as fractions of the full RAW frame of the packet header, before
 *  rotation and mirroring. */
public final class LumiaFaceHint {
    /** Faces of a preview frame are used for a RAW without its own faces up to this distance in
     *  sensor time, the face age limit of the AEC service. NOT 1:1 with Windows. */
    static final long MAX_AGE_NS = 250_000_000L;
    static final int REQUEST_VERSION = 11, BYTES = 40;
    private static final int MAGIC = 0x494f5246; // "FROI"
    private static final int REQUEST_MAGIC = 0x43524154;
    private static final int HISTORY = 64; // about 2 s at 30 fps

    private final LumiaFaceWeights weights = new LumiaFaceWeights();
    private final long[] times = new long[HISTORY];
    private final float[][] boxes = new float[HISTORY][];
    private int next;

    /** Faces as Camera2 reports them: {left, top, right, bottom} in active array coordinates, which
     *  with CONTROL_ZOOM_RATIO are those of the zoomed field of view. Returns them in the unzoomed
     *  active array, clipped to it. A crop region alone does not move face coordinates. */
    static int[][] unzoom(int[][] faces, int width, int height, float zoomRatio) {
        int[][] out = new int[faces.length][];
        float zoom = zoomRatio > 0f && Float.isFinite(zoomRatio) ? zoomRatio : 1f;
        for (int i = 0; i < faces.length; i++) {
            int[] r = new int[4];
            for (int k = 0; k < 4; k++) {
                int size = (k & 1) == 0 ? width : height;
                float centre = size / 2f;
                r[k] = Math.max(0, Math.min(size, Math.round(centre + (faces[i][k] - centre) / zoom)));
            }
            out[i] = r;
        }
        return out;
    }

    /** The main face among faces (unzoomed active array) as fractions of the frame, or null. Call
     *  in frame order: the Windows choice favours the previous main face. */
    synchronized float[] mainFace(int[][] faces, int width, int height) {
        java.util.List<int[]> valid = new java.util.ArrayList<>();
        for (int[] r : faces) if (r[2] > r[0] && r[3] > r[1]) valid.add(r);
        int main = weights.mainFace(valid.toArray(new int[0][]), width, height);
        if (main < 0) return null; // the previous main face stays, as in the tracker (+0x11c)
        int[] r = valid.get(main);
        return new float[]{(float) r[0] / width, (float) r[1] / height,
                (float) (r[2] - r[0]) / width, (float) (r[3] - r[1]) / height};
    }

    /** Remembers the main face (or that there was none) of the frame at sensorNs. */
    synchronized void record(long sensorNs, int[][] faces, int width, int height) {
        times[next] = sensorNs;
        boxes[next] = mainFace(faces, width, height);
        next = (next + 1) % HISTORY;
    }

    /** The main face of the remembered frame nearest to rawNs, or null if that frame had none or
     *  no frame is near enough. */
    synchronized float[] near(long rawNs) {
        int best = -1;
        long distance = MAX_AGE_NS + 1;
        for (int i = 0; i < HISTORY; i++) {
            long d = Math.abs(times[i] - rawNs);
            if (times[i] != 0 && d < distance) {
                best = i;
                distance = d;
            }
        }
        return best < 0 ? null : boxes[best];
    }

    /** The box in a packet that holds only rows [top, top+rows) of a frame fullRows high, or null
     *  if the face is outside those rows. */
    static float[] crop(float[] box, int fullRows, int top, int rows) {
        if (box == null) return null;
        if (top == 0 && rows == fullRows) return box;
        float t = (box[1] * fullRows - top) / rows, b = ((box[1] + box[3]) * fullRows - top) / rows;
        t = Math.max(0f, t);
        b = Math.min(1f, b);
        return b > t ? new float[]{box[0], t, box[2], b - t} : null;
    }

    /** struct talkman_arc_face_hint: 40 bytes, little endian. */
    static byte[] payload(int camera, long rawNs, float[] box) {
        ByteBuffer b = ByteBuffer.allocate(BYTES).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(MAGIC).putInt(1).putInt(camera).putInt(1).putLong(rawNs);
        for (int i = 0; i < 4; i++) b.putFloat(box[i]);
        return b.array();
    }

    /** talkman_arc_request: magic, version 11, camera, packet_bytes 0, sequence. */
    static byte[] request(int camera, int sequence) {
        return ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(REQUEST_MAGIC).putInt(REQUEST_VERSION).putInt(camera).putInt(0).putInt(sequence).array();
    }

    /** True if the 32-byte talkman_arc_reply accepted the hint. */
    static boolean accepted(byte[] reply, int length, int sequence) {
        if (length != 32) return false;
        ByteBuffer r = ByteBuffer.wrap(reply).order(ByteOrder.LITTLE_ENDIAN);
        return r.getInt(0) == REQUEST_MAGIC && r.getInt(4) == REQUEST_VERSION
                && r.getInt(8) == sequence && r.getInt(12) == 0;
    }
}
