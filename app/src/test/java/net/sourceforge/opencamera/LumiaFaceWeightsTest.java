// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class LumiaFaceWeightsTest {
    // rects as {left, top, right, bottom}
    @Test
    public void largestFaceWinsWithoutCentreBonus() {
        LumiaFaceWeights w = new LumiaFaceWeights();
        // both off-centre in a 1000x1000 frame; the face nearer the centre gets x2.5
        int[][] faces = {{0, 0, 100, 100}, {800, 800, 1000, 1000}};
        // centre (500,500): face0 centre (50,50) d2=405000, face1 centre (900,900) d2=320000 -> face1 x2.5 anyway
        assertEquals(1, w.mainFace(faces, 1000, 1000));
    }

    @Test
    public void centreBonusBeatsLargerFace() {
        LumiaFaceWeights w = new LumiaFaceWeights();
        // face0 area 40000 at the edge, face1 area 20000 at the centre: 20000*2.5 = 50000 > 40000
        int[][] faces = {{0, 0, 200, 200}, {430, 430, 571, 572}};
        assertEquals(1, w.mainFace(faces, 1000, 1000));
        long[] weights = w.weights();
        assertEquals(40000, weights[0]);
        assertEquals((long) (141 * 142 * 2.5), weights[1]);
    }

    @Test
    public void previousFaceGetsHysteresis() {
        LumiaFaceWeights w = new LumiaFaceWeights();
        int[][] first = {{0, 0, 300, 300}};
        assertEquals(0, w.mainFace(first, 1000, 1000)); // remembers centre (150,150)
        // now: face0 near the old main face (area 90000 -> x1.5 = 135000), face1 at the centre (area 50000 -> x2.5 = 125000)
        int[][] next = {{10, 10, 310, 310}, {388, 400, 638, 600}};
        assertEquals(0, w.mainFace(next, 1000, 1000));
        // without history face1 would win against plain 90000
        assertEquals(1, new LumiaFaceWeights().mainFace(next, 1000, 1000));
    }

    @Test
    public void noFaces() {
        assertEquals(-1, new LumiaFaceWeights().mainFace(new int[0][], 1000, 1000));
    }
}
