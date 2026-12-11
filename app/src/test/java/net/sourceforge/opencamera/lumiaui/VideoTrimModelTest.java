// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class VideoTrimModelTest {
    @Test
    public void mapsPositionsAndTimesAcrossTrack() {
        VideoTrimModel model = new VideoTrimModel(8_000_000, 1_000_000);

        assertEquals(0, model.timeAt(0, 200));
        assertEquals(2_000_000, model.timeAt(50, 200));
        assertEquals(8_000_000, model.timeAt(200, 200));
        assertEquals(50, model.positionAt(2_000_000, 200), 0.001);
        assertEquals(200, model.positionAt(8_000_000, 200), 0.001);
    }

    @Test
    public void clampsAtBothEndsAndHandlesUnlaidTrack() {
        VideoTrimModel model = new VideoTrimModel(8_000_000, 1_000_000);

        assertEquals(0, model.timeAt(-10, 200));
        assertEquals(8_000_000, model.timeAt(210, 200));
        assertEquals(0, model.timeAt(10, 0));
        assertEquals(0, model.positionAt(-50, 200), 0.001);
        assertEquals(200, model.positionAt(9_000_000, 200), 0.001);
    }

    @Test
    public void handlesCannotCrossOrShrinkSelectionBelowMinimum() {
        VideoTrimModel model = new VideoTrimModel(8_000_000, 1_000_000);
        model.setStartUs(-200);
        model.setEndUs(9_000_000);
        assertEquals(0, model.startUs());
        assertEquals(8_000_000, model.endUs());

        model.setStartUs(10_000_000);
        assertEquals(7_000_000, model.startUs());
        model.setEndUs(0);
        assertEquals(8_000_000, model.endUs());

        model.setStartUs(3_000_000);
        model.setEndUs(1_000_000);
        assertEquals(4_000_000, model.endUs());
        assertEquals(1_000_000, model.selectedDurationUs());
    }

    @Test
    public void clampsSeekToSelectionAndMovesItWithHandles() {
        VideoTrimModel model = new VideoTrimModel(8_000_000, 1_000_000);
        model.setStartUs(2_000_000);
        assertEquals(2_000_000, model.seekUs());
        model.setSeekUs(9_000_000);
        assertEquals(8_000_000, model.seekUs());
        model.setEndUs(6_000_000);
        assertEquals(6_000_000, model.seekUs());
        model.setSeekUs(-100);
        assertEquals(2_000_000, model.seekUs());
    }

    @Test
    public void shortClipKeepsItsEntireDuration() {
        VideoTrimModel model = new VideoTrimModel(400_000, 1_000_000);
        model.setStartUs(300_000);
        model.setEndUs(200_000);

        assertEquals(0, model.startUs());
        assertEquals(400_000, model.endUs());
    }

    @Test
    public void snapsToGreatestSyncTimeAtOrBeforeRequestedStart() {
        long[] syncFrames = {200_000, 2_000_000, 4_000_000, 6_000_000};

        assertEquals(2_000_000, VideoTrimModel.snapStartUs(3_500_000, syncFrames));
        assertEquals(4_000_000, VideoTrimModel.snapStartUs(4_000_000, syncFrames));
        assertEquals(6_000_000, VideoTrimModel.snapStartUs(9_000_000, syncFrames));
        assertEquals(-1, VideoTrimModel.snapStartUs(100_000, syncFrames));
        assertEquals(-1, VideoTrimModel.snapStartUs(0, new long[0]));
    }

    @Test
    public void outputDurationIncludesPrerollFromPreviousSyncFrame() {
        VideoTrimModel model = new VideoTrimModel(8_000_000, 1_000_000);
        model.setStartUs(3_500_000);
        model.setEndUs(5_000_000);

        assertEquals(1_500_000, model.selectedDurationUs());
        assertEquals(3_000_000, model.outputDurationUs(new long[] {0, 2_000_000, 4_000_000}));
        assertEquals(0, model.outputDurationUs(new long[0]));
    }
}
