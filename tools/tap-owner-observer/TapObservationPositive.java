// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

public final class TapObservationPositive {
    private static int checks;
    private static void check(boolean yes) {
        checks++;
        if (!yes) throw new AssertionError("ordinary observation decision");
    }

    private static final Object ACTIVITY=new Object(), CAMERA=new Object();
    private static LumiaTapObservation.Sample s(long ms,int count,long completed,
           boolean waiting,boolean success,boolean fail,boolean areas,boolean auto,boolean caf) {
        return new LumiaTapObservation.Sample(ACTIVITY,CAMERA,true,count,0,completed,ms,
                waiting,success,fail,areas,areas,areas,auto,caf);
    }
    private static LumiaTapObservation newSession(boolean release) {
        return new LumiaTapObservation(s(1000,7,500,false,true,false,false,false,true),release);
    }
    private static void finishOrdinary(boolean release,boolean fast) {
        LumiaTapObservation o=newSession(release);
        check(o.observe(s(1100,7,500,false,true,false,false,false,true))==LumiaTapObservation.State.WAIT_TAP);
        if (!fast)
            check(o.observe(s(1200,8,-1,true,false,false,true,true,false))==LumiaTapObservation.State.WAIT_AF);
        check(o.observe(s(1400,8,700,false,true,false,true,true,false))==LumiaTapObservation.State.WAIT_RESET);
        check(o.observe(s(2200,8,700,false,true,false,true,true,false))==LumiaTapObservation.State.WAIT_RESET);
        check(o.observe(s(4500,8,700,false,true,false,!release,false,true))==LumiaTapObservation.State.WAIT_STABLE);
        check(o.observe(s(4600,8,700,false,true,false,!release,false,true))==LumiaTapObservation.State.WAIT_STABLE);
        check(o.observe(s(4800,8,700,false,true,false,!release,false,true))==LumiaTapObservation.State.PASS);
        check(o.terminal());
    }
    public static void main(String[] args) {
        for(int i=0;i<200;i++){
            finishOrdinary(true,false);finishOrdinary(false,false);finishOrdinary(true,true);finishOrdinary(false,true);

            // Ordinary owner sessions can be inconclusive without a qualifying tap.
            LumiaTapObservation none=newSession(true);
            check(none.observe(s(32000,7,500,false,true,false,false,false,true))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation focusOnly=newSession(true);
            check(focusOnly.observe(s(1200,8,-1,true,false,false,false,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation repeat=newSession(false);
            check(repeat.observe(s(1200,9,-1,true,false,false,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation unchanged=newSession(true);
            check(unchanged.observe(s(1200,8,500,false,true,false,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation idle=newSession(true);
            check(idle.observe(s(1200,8,-1,true,false,false,true,true,false))==LumiaTapObservation.State.WAIT_AF);
            check(idle.observe(s(9500,8,-1,true,false,false,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation wrong=newSession(true);
            check(wrong.observe(s(1400,8,700,false,true,false,true,true,false))==LumiaTapObservation.State.WAIT_RESET);
            check(wrong.observe(s(4500,8,700,false,true,false,true,false,true))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation lost=newSession(true);
            check(lost.observe(null)==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation failed=newSession(true);
            check(failed.observe(s(1200,8,701,false,false,true,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation capture=newSession(true);
            check(capture.observe(new LumiaTapObservation.Sample(ACTIVITY,CAMERA,true,8,1,700,1400,
                    false,true,false,true,true,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation switched=newSession(true);
            check(switched.observe(new LumiaTapObservation.Sample(ACTIVITY,new Object(),true,8,0,700,1400,
                    false,true,false,true,true,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation scopeLost=newSession(false);
            check(scopeLost.observe(new LumiaTapObservation.Sample(ACTIVITY,CAMERA,false,8,0,700,1400,
                    false,true,false,true,true,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation noReset=newSession(true);
            check(noReset.observe(s(1400,8,700,false,true,false,true,true,false))==LumiaTapObservation.State.WAIT_RESET);
            check(noReset.observe(s(8500,8,700,false,true,false,true,true,false))==LumiaTapObservation.State.INCONCLUSIVE);
            LumiaTapObservation transientState=newSession(false);
            check(transientState.observe(s(1400,8,700,false,true,false,true,true,false))==LumiaTapObservation.State.WAIT_RESET);
            check(transientState.observe(s(4500,8,700,false,true,false,true,false,true))==LumiaTapObservation.State.WAIT_STABLE);
            check(transientState.observe(s(4800,8,700,false,true,false,false,false,true))==LumiaTapObservation.State.INCONCLUSIVE);
        }
        System.out.println("PASS "+checks+" read-only tap observation decisions");
    }
}
