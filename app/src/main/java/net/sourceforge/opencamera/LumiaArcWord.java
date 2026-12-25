// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Packet word 8 of the Windows ARC request (talkman_arc_protocol.h):
 *  bits 0..15 Android ISO; with the 0xE5 marker in bits 24..31: bits 16..23 EV in 1/6 steps (signed, R09
 *  "Settings.EvShift") and bits 12..15 Windows AwbMode + 1 (R10 "Settings.AwbMode"; 0 = not sent, ISO then < 4096).
 *  Windows AwbMode values from the makernotes (003_Run3AAndLSCA/AwbMode of the 20-21.11.2026 photos):
 *  0 auto, 1 daylight, 2 cloudy, 3 incandescent, 4 fluorescent. */
public final class LumiaArcWord {
    private LumiaArcWord() {
    }

    /** awbMode < 1 (auto or none): no AWB field. sixths 0: no EV field. */
    public static int pack(int iso, int sixths, int awbMode) {
        // With the EV marker, bits 12..15 >= 2 would be decoded as AWB, not ISO.
        if (iso >= 0x2000 && iso <= 0xffff)
            return iso;
        boolean awb = awbMode >= 1 && awbMode <= 14 && iso > 0 && iso < 0x1000;
        sixths = Math.max(-127, Math.min(127, sixths));
        if( sixths == 0 && !awb )
            return iso;
        int w = (0xE5 << 24) | ((sixths & 0xff) << 16) | (iso & 0xffff);
        if( awb )
            w |= (awbMode + 1) << 12;
        return w;
    }

    /** Camera2 CONTROL_AWB_MODE -> Windows AwbMode, -1 when Windows has no such preset. */
    public static int windowsAwbMode(int camera2Mode) {
        switch( camera2Mode ) {
            case 1: return 0; // AUTO
            case 5: return 1; // DAYLIGHT
            case 6: return 2; // CLOUDY_DAYLIGHT
            case 2: return 3; // INCANDESCENT
            case 3: return 4; // FLUORESCENT
            default: return -1;
        }
    }
}
