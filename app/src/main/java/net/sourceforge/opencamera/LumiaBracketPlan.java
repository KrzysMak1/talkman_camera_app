// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.nio.ByteBuffer;

/** Readiness checks for the Windows Nips3A bracketing plan in the talkman_arc v3 snapshot
 *  (r14-auto-hdr-re-20261123/README.md, "Jak podłączyć to w Androidzie" point 2).
 *
 *  Legacy rule (port up to 9642): frame count read from procedure+8. That word is the procedure mode
 *  (qccamcore 0x4bf440, Icaros 0x1007a998); it equals the count only for HDR (3/3), not for LLF (9/2).
 *  v2 rule (persist.debug.lumia.autohdr_v2=1): effective mode = scene for requested Auto(0)/On(10), else the
 *  requested mode; count from CBracketing+0x2c, table present at CBracketing+0x30, series ready when
 *  CBracketing+0x10 == 1 and CBracketing+0x28 == 2 (0x4be8c6, 0x4bea88-0x4bea8c, MFT 0x10021a38). */
public final class LumiaBracketPlan {
    public static final int MAGIC = 0x4b524254;
    static final int SNAPSHOT_VERSION = 2;
    static final int TIME_US = 32;
    static final int HEADER = 40;
    static final int CBRACKETING = HEADER;           // CBracketing block, 0xf8 bytes
    static final int PROCEDURE = HEADER + 0xf8;      // bracketing procedure block
    static final int HDR = 3;

    private LumiaBracketPlan() {}

    /** TMultiframeMode actually used: the selector's scene for Auto(0) and On(10), otherwise the request. */
    public static int effectiveMode(int requested, int scene) {
        return requested == 0 || requested == 10 ? scene : requested;
    }

    /** Mode the app asks for with Rich Capture: On(10) only for the "on" choice and a service that
     *  takes it (re16.richon), else Auto(0). Windows: LumiaDeviceMFT 0x100262f8. */
    public static int richMode(String preference, boolean serviceRichOn) {
        return serviceRichOn && "on".equals(preference) ? 10 : 0;
    }

    /** True if a Rich Capture still (requested 0 or 10) stays a single picture: only HDR (3) has a
     *  series here. With On the decision can be LowLight (7). Windows fuses nothing there: Icaros
     *  MultiFrame_LowLight runs the single-still RAW chain on both frames and CameraApp.Native
     *  0x1007fe10 writes the reference frame as the photo and keeps the gain x0.33 frame as
     *  "LongExposure". The port takes only the single picture; the extra frame is not saved
     *  (NOT 1:1 with Windows). */
    public static boolean richSingle(int requested, int mode, int scene) {
        return (requested == 0 || requested == 10) && mode == requested && scene != 3;
    }

    /** Null when the snapshot holds a ready three-frame HDR plan for {@code wantMode}; otherwise the reason. */
    public static String hdrReject(ByteBuffer b, int wantMode, boolean v2, int camera, long nowUs,
                                   long modeRequestedUs) {
        if (b.getInt(0) != MAGIC) return "magic";
        int mode = b.getInt(16);
        if (mode != wantMode) return "mode=" + mode;
        int procMode = b.getInt(PROCEDURE + 8);
        if (!v2) {
            return procMode == HDR ? null : "frames=" + procMode;
        }
        // original_aec_engine.h writes snapshot version 2 inside the ARC v3 protocol.
        // The header has a frame and publication sequence, but no session/mode generation.
        int version = b.getInt(4);
        if (version != SNAPSHOT_VERSION) return "version=" + version;
        int profile = b.getInt(8);
        if (profile != camera) return "profile=" + profile;
        long publishedUs = b.getLong(TIME_US);
        long ageUs = nowUs - publishedUs;
        if (ageUs < 0 || ageUs > 2000000 || publishedUs < modeRequestedUs) return "stale";
        int effective = effectiveMode(mode, b.getInt(20));
        if (effective != HDR) return "effective=" + effective;
        int count = b.getInt(CBRACKETING + 0x2c);
        if (count != 3) return "count=" + count;
        if (b.getInt(CBRACKETING + 0x30) == 0) return "table=0";
        int ready10 = b.getInt(CBRACKETING + 0x10), ready28 = b.getInt(CBRACKETING + 0x28);
        if (ready10 != 1 || ready28 != 2) return "ready=" + ready10 + "/" + ready28;
        if (procMode != HDR) return "procedure=" + procMode;
        return null;
    }
}
