// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Token for the one photo that waits for autofocus: it can be claimed only once, and not after drop(). */
public final class LumiaFocusShot {
    private int last;
    private int waiting; // 0: no shot is waiting

    public synchronized int begin() {
        waiting = ++last;
        return waiting;
    }

    public synchronized boolean isWaiting(int shot) {
        return shot != 0 && shot == waiting;
    }

    /** True only for the first call for the shot that is still waiting. */
    public synchronized boolean claim(int shot) {
        if( !isWaiting(shot) )
            return false;
        waiting = 0;
        return true;
    }

    /** The preview was paused or closed: the waiting shot must not be taken any more.
     *  True if a shot was waiting. */
    public synchronized boolean drop() {
        boolean dropped = waiting != 0;
        waiting = 0;
        return dropped;
    }
}
