// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Test-only, non-actuating observation of app request-builder state. */
final class LumiaTapObservation {
    enum State { WAIT_TAP, WAIT_AF, WAIT_RESET, WAIT_STABLE, PASS, INCONCLUSIVE }
    static final long TAP_WAIT_MS = 30000;
    static final long AF_WAIT_MS = 8000;
    static final long RESET_WAIT_MS = 7000;
    static final long STABLE_MS = 250;

    static final class Sample {
        final Object activity, controller;
        final boolean scope, waiting, success, failure, uiArea, afArea, aeArea, auto, caf;
        final int afCount, photoCount;
        final long focusComplete, observed;
        Sample(Object activity, Object controller, boolean scope, int afCount, int photoCount,
               long focusComplete, long observed, boolean waiting, boolean success, boolean failure,
               boolean uiArea, boolean afArea, boolean aeArea, boolean auto, boolean caf) {
            this.activity=activity; this.controller=controller; this.scope=scope;
            this.afCount=afCount; this.photoCount=photoCount; this.focusComplete=focusComplete;
            this.observed=observed; this.waiting=waiting; this.success=success; this.failure=failure;
            this.uiArea=uiArea; this.afArea=afArea; this.aeArea=aeArea; this.auto=auto; this.caf=caf;
        }
        boolean allAreas() { return uiArea && afArea && aeArea; }
        boolean noAreas() { return !uiArea && !afArea && !aeArea; }
        boolean baselineReady() {
            return scope && activity != null && controller != null && caf && !waiting && noAreas();
        }
        boolean sameOwner(Sample s) {
            return s != null && activity == s.activity && controller == s.controller;
        }
        boolean stableBaseline(Sample s) {
            return baselineReady() && s != null && s.baselineReady() && sameOwner(s) &&
                    afCount==s.afCount && photoCount==s.photoCount && focusComplete==s.focusComplete;
        }
    }

    private final Sample baseline;
    private final boolean releaseExpected;
    private State state = State.WAIT_TAP;
    private long stageStart, lastObserved, afComplete;
    private String reason = "waiting for owner's single tap";

    LumiaTapObservation(Sample baseline, boolean releaseExpected) {
        if (baseline == null || !baseline.baselineReady())
            throw new IllegalArgumentException("baseline not eligible");
        this.baseline=baseline; this.releaseExpected=releaseExpected;
        stageStart=lastObserved=baseline.observed;
    }
    State state() { return state; }
    String reason() { return reason; }
    boolean terminal() { return state==State.PASS || state==State.INCONCLUSIVE; }

    private State fail(String why) {
        reason=why; state=State.INCONCLUSIVE; return state;
    }
    private void enter(State next, Sample s, String why) {
        state=next; stageStart=s.observed; reason=why;
    }
    private boolean freshSuccess(Sample s) {
        return s.success && !s.waiting && !s.failure &&
                s.focusComplete>0 && s.focusComplete!=baseline.focusComplete;
    }
    private boolean expectedAreas(Sample s) {
        return releaseExpected ? s.noAreas() : s.allAreas();
    }

    State observe(Sample s) {
        if (terminal()) return state;
        if (s==null || !s.scope || !baseline.sameOwner(s))
            return fail("foreground, controller or ordinary scope changed");
        if (s.observed < lastObserved)
            return fail("invalid observation clock");
        lastObserved=s.observed;
        if (s.photoCount!=baseline.photoCount)
            return fail("capture activity observed; not an isolated tap");
        long countDelta=(long)s.afCount-baseline.afCount;
        long elapsed=s.observed-stageStart;
        switch (state) {
            case WAIT_TAP:
                if (elapsed>TAP_WAIT_MS) return fail("no isolated tap observed before deadline");
                if (countDelta==0) {
                    if (!s.stableBaseline(baseline))
                        return fail("baseline changed before an explicit AF count");
                    return state;
                }
                if (countDelta!=1 || !s.auto || !s.allAreas())
                    return fail("one temporary AUTO tap with both request areas was not observed");
                enter(State.WAIT_AF,s,"waiting for fresh successful AF completion");
                // Completion can already be visible in the first sample after the tap.
                if (freshSuccess(s)) {
                    afComplete=s.focusComplete;
                    enter(State.WAIT_RESET,s,"fresh successful AF observed; waiting for CAF reset");
                } else if (s.failure || !s.waiting) return fail("fresh successful AF not observed");
                return state;
            case WAIT_AF:
                if (elapsed>AF_WAIT_MS) return fail("fresh AF completion deadline");
                if (countDelta!=1 || !s.auto || !s.allAreas() || s.failure)
                    return fail("temporary AUTO/ROI or one AF count changed before completion");
                if (freshSuccess(s)) {
                    afComplete=s.focusComplete;
                    enter(State.WAIT_RESET,s,"fresh successful AF observed; waiting for CAF reset");
                } else if (!s.waiting) return fail("no distinct successful completion");
                return state;
            case WAIT_RESET:
                if (elapsed>RESET_WAIT_MS) return fail("CAF reset deadline");
                if (countDelta!=1 || s.waiting || s.focusComplete!=afComplete)
                    return fail("another AF activity or completion before CAF reset");
                if (s.auto && s.allAreas()) return state;
                if (!s.caf || !expectedAreas(s))
                    return fail("CAF reset and expected AF/AE request-builder state differ");
                enter(State.WAIT_STABLE,s,"expected CAF/ROI state observed; checking stability");
                return state;
            case WAIT_STABLE:
                if (elapsed>RESET_WAIT_MS) return fail("stable request state deadline");
                if (countDelta!=1 || s.waiting || s.focusComplete!=afComplete ||
                        !s.caf || !expectedAreas(s))
                    return fail("expected CAF/ROI request-builder state did not remain stable");
                if (elapsed>=STABLE_MS)
                    enter(State.PASS,s,"one fresh successful AF and stable expected CAF/ROI builder state");
                return state;
            default:
                return fail("unknown observation state");
        }
    }
}
