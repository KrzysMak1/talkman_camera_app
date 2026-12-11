// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class LumiaCameraKeyTest {
    static class Fake implements LumiaCameraKey.Actions {
        final StringBuilder log = new StringBuilder();
        Runnable pending;
        long delay;
        public void photo() { log.append("photo;"); }
        public void startVideo() { log.append("startVideo;"); }
        public void stopVideo() { log.append("stopVideo;"); }
        public void startBurst() { log.append("startBurst;"); }
        public void stopBurst() { log.append("stopBurst;"); }
        public void postDelayed(Runnable r, long ms) { pending = r; delay = ms; }
        public void cancel(Runnable r) { if( pending == r ) pending = null; }
        void fire() { Runnable r = pending; pending = null; r.run(); }
    }

    @Test
    public void offKeepsOpenCameraBehaviour() {
        Fake f = new Fake();
        LumiaCameraKey k = new LumiaCameraKey(f, 500);
        assertFalse(k.down("off", false));
        assertFalse(k.down("video", true)); // already in video mode: normal start/stop
        assertEquals("", f.log.toString());
    }

    @Test
    public void shortPressIsPhotoOnRelease() {
        Fake f = new Fake();
        LumiaCameraKey k = new LumiaCameraKey(f, 500);
        assertTrue(k.down("video", false));
        assertEquals(500, f.delay);
        assertEquals("", f.log.toString());
        assertTrue(k.up());
        assertEquals("photo;", f.log.toString());
        assertEquals(null, f.pending);
        assertFalse(k.up()); // no press in progress
    }

    @Test
    public void holdRecordsWhileHeld() {
        Fake f = new Fake();
        LumiaCameraKey k = new LumiaCameraKey(f, 500);
        assertTrue(k.down("video", false));
        f.fire();
        assertTrue(k.up());
        assertEquals("startVideo;stopVideo;", f.log.toString());
    }

    @Test
    public void holdBurstsWhileHeld() {
        Fake f = new Fake();
        LumiaCameraKey k = new LumiaCameraKey(f, 500);
        assertTrue(k.down("burst", false));
        assertTrue(k.down("burst", false)); // key repeat while held is swallowed
        f.fire();
        assertTrue(k.up());
        assertEquals("startBurst;stopBurst;", f.log.toString());
    }

    @Test
    public void cancelClearsPendingPressWithoutTakingPhoto() {
        // review 23.11 #10
        Fake f = new Fake();
        LumiaCameraKey k = new LumiaCameraKey(f, 500);
        assertTrue(k.down("video", false));
        Runnable pending = f.pending;
        int press = k.getGeneration();
        k.cancel();
        assertEquals(null, f.pending);
        assertTrue(press != k.getGeneration());
        pending.run();
        assertFalse(k.up());
        assertEquals("", f.log.toString());
    }

    @Test
    public void cancelHeldKeySkipsReleaseActionAndAllowsAnotherPress() {
        Fake f = new Fake();
        LumiaCameraKey k = new LumiaCameraKey(f, 500);
        assertTrue(k.down("video", false));
        f.fire();
        k.cancel();
        assertFalse(k.up());
        assertEquals("startVideo;", f.log.toString());
        assertTrue(k.down("burst", false));
        assertTrue(k.up());
        assertEquals("startVideo;photo;", f.log.toString());
    }
}
