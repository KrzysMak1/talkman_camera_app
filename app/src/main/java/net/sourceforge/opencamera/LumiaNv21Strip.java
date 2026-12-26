// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Independent packed NV21 strip copy for a later qualified parallel JPEG
 * producer. No production call site. Source bytes remain untouched; explicit
 * frame strides and even crop/strip alignment are required. */
final class LumiaNv21Strip {
    private static final long MAX_FRAME_BYTES=64L*1024*1024;
    private static final long MAX_PIXELS=40_000_000L;
    private LumiaNv21Strip() { }

    /** Source contains Y rows followed by interleaved VU rows (NV21), with
     * exact declared strides. Returned bytes contain only the selected strip,
     * packed at cropWidth for both Y and VU. Caller owns immutable source.
     * Relative strip starts are complete MCU rows; only final height may be
     * less than a full MCU row, still even for NV21. Null means ineligible. */
    static byte[] copy(byte[] src,int frameWidth,int frameHeight,int yStride,int vuStride,
                       int cropLeft,int cropTop,int cropWidth,int cropHeight,
                       int stripTop,int stripHeight) {
        if (src==null || frameWidth<=0 || frameHeight<=0 || yStride<frameWidth || vuStride<frameWidth ||
                cropLeft<0 || cropTop<0 || cropWidth<=0 || cropHeight<=0 || stripTop<0 || stripHeight<=0 ||
                ((frameWidth|frameHeight|yStride|vuStride|cropLeft|cropTop|cropWidth|cropHeight|stripTop|stripHeight)&1)!=0 ||
                cropLeft>frameWidth-cropWidth || cropTop>frameHeight-cropHeight || stripTop>cropHeight-stripHeight ||
                (stripTop&15)!=0 || (stripTop+stripHeight<cropHeight && (stripHeight&15)!=0) ||
                (long)frameWidth*frameHeight>MAX_PIXELS) return null;
        long yBytes=(long)yStride*frameHeight;
        long inputBytes=yBytes+(long)vuStride*(frameHeight/2);
        long outputY=(long)cropWidth*stripHeight,outputBytes=outputY+outputY/2;
        if (inputBytes!=src.length || inputBytes>MAX_FRAME_BYTES || outputBytes>MAX_FRAME_BYTES) return null;
        byte[] packed=new byte[(int)outputBytes];
        int firstY=cropTop+stripTop;
        for (int row=0;row<stripHeight;row++)
            System.arraycopy(src,(firstY+row)*yStride+cropLeft,packed,row*cropWidth,cropWidth);
        int firstVu=firstY/2;
        for (int row=0;row<stripHeight/2;row++)
            System.arraycopy(src,(int)yBytes+(firstVu+row)*vuStride+cropLeft,
                    packed,(int)outputY+row*cropWidth,cropWidth);
        return packed;
    }
}
