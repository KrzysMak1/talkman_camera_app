// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class RowCacheProbe {
    private static Bitmap bitmap(int width,int height,int seed) {
        int[] pixels=new int[width*height];
        for(int y=0;y<height;y++) for(int x=0;x<width;x++) {
            int r=(x*13+y*7+(x*y)%19+seed*3)&255;
            int g=(x*3+y*17+(x*y)%23+seed*2)&255;
            int b=(x*11+y*5+(x*y)%29+seed)&255;
            pixels[y*width+x]=0xff000000|(r<<16)|(g<<8)|b;
        }
        return new Bitmap(width,height,pixels);
    }

    private static String hash(float[] merged,int[] rendered) throws Exception {
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        ByteBuffer b=ByteBuffer.allocate(4);
        for(float f:merged) {
            b.clear(); b.putInt(Float.floatToRawIntBits(f)); d.update(b.array());
        }
        for(int p:rendered) {
            b.clear(); b.putInt(p); d.update(b.array());
        }
        return HexFormat.of().formatHex(d.digest());
    }

    private static void run(int w,int h,int dx,int dy,boolean taper,boolean extra) throws Exception {
        Bitmap orig=bitmap(w,h,1), next=bitmap(w,h,2), later=bitmap(w,h,3);
        float[] merged=new float[3*w*h];
        JavaImageFunctionsHDR.AvgApplyFunction first=new JavaImageFunctionsHDR.AvgApplyFunction(
                merged,next,orig,w,h,dx,dy,1f,2000f,8000f,taper);
        JavaImageProcessing.applyFunction(first,orig,null,0,0,w,h);
        String initial=hash(merged,new int[0]);
        JavaImageFunctionsHDR.AvgApplyFunction second=new JavaImageFunctionsHDR.AvgApplyFunction(
                merged,later,orig,w,h,-dx,-dy,2f,1500f,6000f,taper);
        JavaImageProcessing.applyFunction(second,null,null,0,0,w,h);
        long calls=orig.readCalls()+next.readCalls()+later.readCalls();
        long elements=orig.readElements()+next.readElements()+later.readElements();

        Bitmap output=new Bitmap(w,h,new int[w*h]);
        JavaImageFunctionsHDR.AvgBrightenApplyFunction brighten=new JavaImageFunctionsHDR.AvgBrightenApplyFunction(
                merged,w,h,1.3f,0.8f,16f,128f,255f,0.5f,4f,extra,extra);
        JavaImageProcessing.applyFunction(brighten,null,output,0,0,w,h);
        System.out.println(w+","+h+","+dx+","+dy+","+taper+","+extra+";"+initial+";"+
                hash(merged,output.copyPixels())+";"+calls+";"+elements);
    }

    public static void main(String[] args) throws Exception {
        Bitmap legacy=bitmap(7,512,1);
        JavaImageProcessing.FastAccessBitmap cache=new JavaImageProcessing.FastAccessBitmap(legacy);
        if(legacy.readCalls()!=1 || legacy.readElements()!=7*128 || cache.getCacheY()!=0
                || cache.getPixel(3,10)!=legacy.copyPixels()[10*7+3] || legacy.readCalls()!=1)
            throw new AssertionError("legacy row-zero preload changed");
        for(int h:new int[]{1,4,15,16,63,64,127,128,129,255,256,257,511,512,513,1024}) {
            for(int w:new int[]{7,31}) {
                int limit=Math.min(3,h-1);
                for(int dy:new int[]{-limit,0,limit}) {
                    for(boolean mode:new boolean[]{false,true}) run(w,h,2,dy,mode,mode);
                }
                run(w,h,-2,-limit,false,false);
                if(h>=16) run(w,h,1,h/4,false,false);
            }
        }
        // Ordinary four-worker, 128-row copy accounting case.
        run(31,1024,0,0,false,false);
    }
}
