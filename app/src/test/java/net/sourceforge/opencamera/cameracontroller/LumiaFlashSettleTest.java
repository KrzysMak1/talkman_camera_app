// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class LumiaFlashSettleTest {
    private static final int ON = 1, ALWAYS_FLASH = 3;

    /** The lost photo of 2026-12-25: the focus light goes out and AE searches in the flash mode. */
    @Test
    public void focusLightSequenceWaitsForAe() {
        LumiaFlashSettle s = new LumiaFlashSettle();
        s.add(246, ON, 1, 3);
        s.add(250, ON, 1, 4);
        s.add(251, ON, 1, 2);
        s.add(252, ALWAYS_FLASH, 1, 2);
        assertFalse(s.isSettled(ALWAYS_FLASH));
        s.add(253, ALWAYS_FLASH, 4, 2);
        s.add(254, ALWAYS_FLASH, 4, 2);
        assertFalse(s.isSettled(ALWAYS_FLASH));
        s.add(255, ALWAYS_FLASH, 4, 2);
        assertTrue(s.isSettled(ALWAYS_FLASH));
    }

    /** The good photos: AE has long been settled in the flash mode, so there is nothing to wait for. */
    @Test
    public void settledPreviewIsReadyAtOnce() {
        LumiaFlashSettle s = new LumiaFlashSettle();
        for (int i = 180; i < 184; i++) s.add(i, ALWAYS_FLASH, 4, 2);
        assertTrue(s.isSettled(ALWAYS_FLASH));
        assertFalse(s.isSettled(ON));
    }

    @Test
    public void settledInTheOldModeDoesNotCount() {
        LumiaFlashSettle s = new LumiaFlashSettle();
        for (int i = 1; i < 9; i++) s.add(i, ON, 2, 2);
        s.add(9, ALWAYS_FLASH, 2, 2);
        assertFalse(s.isSettled(ALWAYS_FLASH));
    }

    @Test
    public void searchingLitOrRepeatedFramesDoNotCount() {
        LumiaFlashSettle s = new LumiaFlashSettle();
        s.add(1, ALWAYS_FLASH, 4, 2);
        s.add(1, ALWAYS_FLASH, 4, 2);
        s.add(1, ALWAYS_FLASH, 4, 2);
        assertFalse(s.isSettled(ALWAYS_FLASH));
        s.add(2, ALWAYS_FLASH, 4, 2);
        s.add(3, ALWAYS_FLASH, 4, 4);
        assertFalse(s.isSettled(ALWAYS_FLASH));
        s.add(4, ALWAYS_FLASH, 4, 2);
        s.add(5, ALWAYS_FLASH, 4, 2);
        s.add(6, ALWAYS_FLASH, null, null);
        assertFalse(s.isSettled(ALWAYS_FLASH));
    }

    @Test
    public void newSessionStartsFrameNumbersAgain() {
        LumiaFlashSettle s = new LumiaFlashSettle();
        for (int i = 500; i < 504; i++) s.add(i, ALWAYS_FLASH, 4, 2);
        s.reset();
        assertFalse(s.isSettled(ALWAYS_FLASH));
        for (int i = 0; i < 3; i++) s.add(i, ALWAYS_FLASH, 4, 2);
        assertTrue(s.isSettled(ALWAYS_FLASH));
    }
}
