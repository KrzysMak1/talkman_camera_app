// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.preview;
public class TapReleasePositive {
    static int checks;
    static void check(boolean b) { checks++; if (!b) throw new AssertionError(); }
    public static void main(String[] args) {
        for (int i=0;i<200;i++) {
            Object a=new Object(), b=new Object();
            LumiaTapRelease gate=new LumiaTapRelease();
            LumiaTapRelease.Token first=gate.arm(a);
            check(gate.consume(first,a));
            check(!gate.consume(first,a));
            LumiaTapRelease.Token old=gate.arm(a);
            LumiaTapRelease.Token current=gate.arm(a);
            check(!gate.consume(old,a));
            check(gate.consume(current,a));
            LumiaTapRelease.Token closed=gate.arm(a);
            gate.invalidate();
            check(!gate.consume(closed,a));
            LumiaTapRelease.Token switched=gate.arm(a);
            check(!gate.consume(switched,b));
            gate.invalidate();
            LumiaTapRelease.Token next=gate.arm(b);
            check(gate.consume(next,b));
            LumiaTapRelease.Token pending=gate.arm(a);
            gate.observeKey(1,true);
            check(!gate.consume(pending,a));
            check(gate.arm(a)==null);
            gate.observeKey(1,true);
            gate.observeKey(2,true);
            gate.observeKey(1,false);
            check(gate.arm(a)==null);
            gate.invalidate(); // e.g. pause, no invented key-up
            check(gate.arm(a)==null);
            gate.observeKey(2,false);
            check(gate.consume(gate.arm(a),a));

        }
        System.out.println("PASS "+checks+" tap token lifecycle checks");
    }
}
