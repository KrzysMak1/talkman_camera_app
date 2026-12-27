#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Neutral positive cubic image tests; no Android runtime or camera samples."""
from pathlib import Path
import subprocess
import tempfile

root=Path(__file__).resolve().parents[2]/'app/src/main/java/net/sourceforge/opencamera'
arc=(root/'LumiaWindowsArc.java').read_text()
assert 'persist.debug.lumia.arc_zoom_bicubic' in arc
assert 'p.camera == 0 && p.zslFrame == 0 && p.cubicFlashOff && !p.flashFired' in arc
assert 'camera == 0 && ts > 0 && ts == image.getTimestamp() && flash != null' in arc
assert 'flash == CaptureResult.FLASH_STATE_READY || flash == CaptureResult.FLASH_STATE_UNAVAILABLE' in arc
assert 'p.cubicFlashOff = ae != null && ae == CaptureRequest.CONTROL_AE_MODE_ON' in arc
assert 'mode != null && mode == CaptureRequest.FLASH_MODE_OFF' in arc
assert '!arcZoom && p.zoom >= 1.5f && !"verify2".equals(fast)' in arc
assert 'LumiaArcCubicScale.eligible' in arc
assert 'LumiaArcCubicScale.scale' in arc
assert 'Bitmap.createScaledBitmap(b, tw, th, true)' in arc
assert 'return same ? candidate : baseline;' in arc
assert 'render, singleRaw, false);' in arc
assert 'render, singleRaw);' in arc
assert 'if (cubicZoom) return jpegFor(yuv, win, tw, th, fast, capture, render, true);' in arc
assert 'return jpegFor(yuv, win, tw, th, fast, capture, render, false);' in arc
assert 'if (scaled == null) scaled = android.graphics.Bitmap.createScaledBitmap(b, tw, th, true);' in arc
harness=r'''
package net.sourceforge.opencamera;
class ArcCubicPositive {
    static void check(boolean ok) { if (!ok) throw new AssertionError("ordinary cubic sample"); }
    static int pixel(int r,int g,int b) { return 0xff000000|(r<<16)|(g<<8)|b; }
    static int ch(int pixel,int shift) { return (pixel>>>shift)&255; }
    static int[] run(int[] src,int sw,int sh,int dw,int dh) {
        int[] dst=new int[dw*dh];
        LumiaArcCubicScale.scale(sw,sh,dw,dh,
                (row,buf)->System.arraycopy(src,row*sw,buf,0,sw),
                (row,buf)->System.arraycopy(buf,0,dst,row*dw,dw));
        return dst;
    }
    static double signal(double x,double y,double fx,double fy) {
        return 128+44*Math.sin(x*fx)+32*Math.cos(y*fy);
    }
    static double bilinear(int[] s,int w,int h,double x,double y) {
        int ix=(int)Math.floor(x),iy=(int)Math.floor(y);
        double fx=x-ix,fy=y-iy;
        int x0=Math.max(0,Math.min(w-1,ix)),x1=Math.max(0,Math.min(w-1,ix+1));
        int y0=Math.max(0,Math.min(h-1,iy)),y1=Math.max(0,Math.min(h-1,iy+1));
        return (1-fy)*((1-fx)*ch(s[y0*w+x0],16)+fx*ch(s[y0*w+x1],16))
                + fy*((1-fx)*ch(s[y1*w+x0],16)+fx*ch(s[y1*w+x1],16));
    }
    public static void main(String[] args) {
        int sw=64,sh=64,dw=96,dh=96;
        check(LumiaArcCubicScale.eligible(sw,sh,dw,dh));
        check(LumiaArcCubicScale.eligible(2672,1504,3840,2160));
        check(LumiaArcCubicScale.eligible(1632,1224,3264,2448));
        int[] src=new int[sw*sh];
        java.util.Arrays.fill(src,pixel(17,89,231));
        for (int p:run(src,sw,sh,dw,dh)) check(p==pixel(17,89,231));
        for(int y=0;y<sh;y++)for(int x=0;x<sw;x++)src[y*sw+x]=pixel(x*3,40,y*3);
        int[] ramp=run(src,sw,sh,dw,dh);
        for(int y=0;y<dh;y++)for(int x=0;x<dw;x++) {
            int p=ramp[y*dw+x];
            check(ch(p,8)==40 && (p>>>24)==255);
            if(x>0)check(ch(p,16)>=ch(ramp[y*dw+x-1],16));
            if(y>0)check(ch(p,0)>=ch(ramp[(y-1)*dw+x],0));
            if(x>=3&&x<dw-3&&y>=3&&y<dh-3) {
                check(Math.abs(ch(p,16)-3*((x+0.5)*sw/dw-0.5))<=1);
                check(Math.abs(ch(p,0)-3*((y+0.5)*sh/dh-0.5))<=1);
            }
        }
        for(int y=0;y<sh;y++)for(int x=0;x<sw;x++)src[y*sw+x]=pixel(x<sw/2?48:208,90,120);
        int[] step=run(src,sw,sh,dw,dh);
        for(int y=0;y<dh;y++)for(int x=0;x<dw;x++) {
            int p=step[y*dw+x];
            check(ch(p,16)>=48&&ch(p,16)<=208&&ch(p,8)==90&&ch(p,0)==120);
            if(x>0)check(ch(p,16)>=ch(step[y*dw+x-1],16));
        }
        double[][] frequencies={{0.05,0.07},{0.19,0.21},{0.4,0.45},{0.8,0.65}};
        for(int i=0;i<frequencies.length;i++) {
            double fx=frequencies[i][0],fy=frequencies[i][1];
            for(int y=0;y<sh;y++)for(int x=0;x<sw;x++) {
                int v=(int)Math.round(signal(x,y,fx,fy));
                src[y*sw+x]=pixel(v,v,v);
            }
            int[] smooth=run(src,sw,sh,dw,dh);
            double cubic=0,linear=0;
            for(int y=3;y<dh-3;y++)for(int x=3;x<dw-3;x++) {
                double xx=(x+0.5)*sw/dw-0.5,yy=(y+0.5)*sh/dh-0.5;
                double want=signal(xx,yy,fx,fy),c=ch(smooth[y*dw+x],16)-want,
                        l=Math.round(bilinear(src,sw,sh,xx,yy))-want;
                cubic+=c*c;linear+=l*l;
            }
            if(i==2)check(cubic<linear);
            System.out.println("neutral signal "+fx+","+fy+" squared error "+cubic+" vs rounded bilinear "+linear);
        }
        System.out.println("ordinary neutral cubic flat/ramp/edge and specified textured sample PASS");
    }
}
'''
with tempfile.TemporaryDirectory() as td:
    path=Path(td)/'ArcCubicPositive.java';path.write_text(harness)
    subprocess.run(['javac','-d',td,str(root/'LumiaArcCubicScale.java'),str(path)],check=True)
    subprocess.run(['java','-cp',td,'net.sourceforge.opencamera.ArcCubicPositive'],check=True)
