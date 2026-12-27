// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Read only a complete full-width vertical NV12 crop; no resampling. */
final class LumiaArcVerticalCrop {
    private LumiaArcVerticalCrop() {}

    interface ReadAt {
        int read(byte[] dst, int at, int count, long position) throws Exception;
    }

    static boolean eligible(int width,int height,int left,int top,int cropWidth,int rows,long offset) {
        if (width <= 0 || height <= 0 || width > 8192 || height > 8192 ||
                left != 0 || cropWidth != width || rows <= 0 || rows >= height ||
                top < 0 || top > height-rows || offset < 0 ||
                ((width | height | top | rows) & 15) != 0) return false;
        long pixels=(long)width*height;
        return pixels<=24L*1024*1024 && offset<=Long.MAX_VALUE-(pixels+pixels/2);
    }

    /** The source rows are contiguous per plane; output is tightly packed NV12. */
    static byte[] read(ReadAt input,int width,int height,int left,int top,int cropWidth,int rows,long offset) throws Exception {
        if (!eligible(width,height,left,top,cropWidth,rows,offset))
            throw new IllegalArgumentException("vertical crop geometry");
        int yBytes=width*rows;
        byte[] packed=new byte[yBytes+yBytes/2];
        readFull(input,packed,0,yBytes,offset+(long)top*width);
        readFull(input,packed,yBytes,yBytes/2,offset+(long)width*height+(long)(top/2)*width);
        return packed;
    }

    private static void readFull(ReadAt input,byte[] dst,int at,int count,long position) throws Exception {
        int done=0;
        while(done<count) {
            int n=input.read(dst,at+done,count-done,position+done);
            if(n<=0 || n>count-done) throw new IllegalStateException("short NV12 crop");
            done+=n;
        }
    }
}
