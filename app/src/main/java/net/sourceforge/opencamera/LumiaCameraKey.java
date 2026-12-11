// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** R20 Windows "Naciśnięcie i przytrzymanie przycisku aparatu" (Press and hold camera button: Video / Burst / Off).
 *
 * Windows: "Press and hold the camera key to record" - the hold action runs while the key is held and ends on
 * release; a short press takes a photo. With a hold option set the photo is taken on release (the press has to be
 * told apart from a hold); with "off", or already in video mode, Open Camera's key handling is unchanged.
 * Pure state machine; MainUI supplies the actions and the timer.
 */
public class LumiaCameraKey {
    public interface Actions {
        void photo();
        void startVideo();
        void stopVideo();
        void startBurst();
        void stopBurst();
        void postDelayed(Runnable r, long ms);
        void cancel(Runnable r);
    }

    private final Actions actions;
    private final long holdMs;
    private int generation;
    private boolean down;
    private boolean held;
    private String mode = "off";
    private final Runnable onHold = new Runnable() {
        @Override
        public void run() {
            if( !down )
                return;
            held = true;
            if( "video".equals(mode) )
                actions.startVideo();
            else
                actions.startBurst();
        }
    };

    public LumiaCameraKey(Actions actions, long holdMs) {
        this.actions = actions;
        this.holdMs = holdMs;
    }

    /** Key down (also repeats). Returns false when the caller should use its normal handling. */
    public boolean down(String holdMode, boolean videoMode) {
        if( down )
            return true; // repeat while held
        if( videoMode || !("video".equals(holdMode) || "burst".equals(holdMode)) )
            return false;
        generation++;
        mode = holdMode;
        down = true;
        held = false;
        actions.postDelayed(onHold, holdMs);
        return true;
    }

    /** Key up. Returns false if no press handled by this class was in progress. */
    public boolean up() {
        if( !down )
            return false;
        down = false;
        generation++;
        actions.cancel(onHold);
        if( !held )
            actions.photo();
        else if( "video".equals(mode) )
            actions.stopVideo();
        else
            actions.stopBurst();
        held = false;
        return true;
    }

    // review 23.11 #10: Invalidate pending work without turning a lost key-up into a release action.
    public void cancel() {
        generation++;
        down = false;
        held = false;
        actions.cancel(onHold);
    }

    public int getGeneration() {
        return generation;
    }
}
