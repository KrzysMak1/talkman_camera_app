// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LumiaLockedSessionTest {
    private static final String FIRST = "content://media/external_primary/images/media/10";
    private static final String SECOND = "content://media/external_primary/video/media/11";

    @Before public void unlocked() {
        LumiaLockedSession.end();
    }

    @Test public void holdsOnlyWhatWasSavedWhileLocked() {
        LumiaLockedSession.saved(FIRST, 500, false); // taken and saved unlocked
        LumiaLockedSession.begin(1000);
        assertTrue(LumiaLockedSession.newestFirst().isEmpty());
        LumiaLockedSession.saved(FIRST, 1100, true);
        LumiaLockedSession.saved(SECOND, 1200, true);
        assertEquals(Arrays.asList(SECOND, FIRST), LumiaLockedSession.newestFirst());
        // the same row under another volume name, as the viewer lists it
        assertTrue(LumiaLockedSession.contains("content://media/external/images/media/10"));
        assertFalse(LumiaLockedSession.contains("content://media/external/images/media/9"));
        assertFalse(LumiaLockedSession.contains(null));
    }

    @Test public void unlockAndNewSessionForgetEverything() {
        LumiaLockedSession.begin(1000);
        LumiaLockedSession.saved(FIRST, 1100, true);
        LumiaLockedSession.end(); // unlocked
        assertFalse(LumiaLockedSession.contains(FIRST));
        LumiaLockedSession.begin(5000);
        assertEquals(Collections.emptyList(), LumiaLockedSession.newestFirst());
    }

    @Test public void capturesOfAnEarlierSessionOrBeforeTheLockStayOut() {
        LumiaLockedSession.begin(1000);
        LumiaLockedSession.saved(FIRST, 999, true); // taken before this session, saved during it
        assertFalse(LumiaLockedSession.contains(FIRST));
        LumiaLockedSession.begin(3000); // still the same session
        LumiaLockedSession.saved(SECOND, 2000, true);
        assertTrue(LumiaLockedSession.contains(SECOND));
        LumiaLockedSession.saved(FIRST, 4000, false); // the keyguard is gone: ends the session
        assertFalse(LumiaLockedSession.contains(SECOND));
        LumiaLockedSession.saved(FIRST, 4100, true); // no session: not listed
        assertFalse(LumiaLockedSession.contains(FIRST));
    }

    @Test public void scannerUriIsAcceptedOnlyForAListedFile() {
        LumiaLockedSession.begin(1000);
        LumiaLockedSession.saved("/sdcard/DCIM/a.mp4", 1100, true);
        LumiaLockedSession.alias("/sdcard/DCIM/a.mp4", FIRST);
        LumiaLockedSession.alias("/sdcard/DCIM/older.jpg", SECOND);
        assertTrue(LumiaLockedSession.contains(FIRST));
        assertFalse(LumiaLockedSession.contains(SECOND));
    }
}
