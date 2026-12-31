// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MediaFinishingTest {
    @Test public void matchesTheRowWhateverTheVolumeName() {
        MediaFinishing.begin("content://media/external_primary/images/media/41");
        assertTrue(MediaFinishing.isPending("content://media/external/images/media/41"));
        assertFalse(MediaFinishing.isPending("content://media/external/images/media/42"));
        MediaFinishing.end("content://media/external_primary/images/media/41");
        assertFalse(MediaFinishing.isPending("content://media/external/images/media/41"));
    }

    @Test public void countsJobsAndNotifies() {
        int[] changes = {0};
        Runnable listener = () -> changes[0]++;
        MediaFinishing.addListener(listener);
        String uri = "content://media/external/images/media/7";
        MediaFinishing.begin(uri);
        MediaFinishing.begin(uri);
        MediaFinishing.end(uri);
        assertTrue(MediaFinishing.isPending(uri));
        MediaFinishing.end(uri);
        MediaFinishing.end(uri); // unbalanced calls are ignored
        assertFalse(MediaFinishing.isPending(uri));
        MediaFinishing.removeListener(listener);
        MediaFinishing.begin(uri);
        MediaFinishing.end(uri);
        assertEquals(4, changes[0]);
    }

    @Test public void otherUrisAreNotTracked() {
        MediaFinishing.begin("content://com.android.externalstorage.documents/tree/1234/document/12");
        MediaFinishing.begin(null);
        assertFalse(MediaFinishing.isPending("content://com.android.externalstorage.documents/tree/1234/document/12"));
        assertFalse(MediaFinishing.isPending(null));
    }
}
