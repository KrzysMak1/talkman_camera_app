// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.graphics.Bitmap;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Neutral render fixtures; no Android Bitmap or user media. */
public final class MedianProbe {
    private static float[] values(int w,int h,int pattern) {
        float[] p=new float[3*w*h];
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
            int i=3*(y*w+x);
            if(pattern==0) {
                p[i]=p[i+1]=p[i+2]=128f; // flat ties
            }
            else if(pattern==1) {
                // Equal max channel, different colour: tie order affects selected RGB.
                int channel=(x+y)%3;
                for(int c=0;c<3;c++)
                    p[i+c]=c==channel?180f:12.25f+((x*7+y*11+c*19)%120);
            }
            else if(pattern==2) {
                // Alternating neutral/darker and brighter regions and exact ties.
                p[i]=p[i+1]=p[i+2]=((x/2+y/2)%2==0?40f:200f);
            }
            else {
                p[i]=(x*13+y*7+(x*y)%19)%255+0.25f;
                p[i+1]=(x*3+y*17+(x*y)%23)%255+0.5f;
                p[i+2]=(x*11+y*5+(x*y)%29)%255+0.75f;
            }
        }
        return p;
    }

    private static String hash(float[] input,int[] output) throws Exception {
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        ByteBuffer b=ByteBuffer.allocate(4);
        for(float f:input){b.clear(); b.putInt(Float.floatToRawIntBits(f)); d.update(b.array());}
        for(int i:output){b.clear(); b.putInt(i); d.update(b.array());}
        return HexFormat.of().formatHex(d.digest());
    }

    private static void run(int w,int h,int pattern,float median,boolean extra,boolean partial) throws Exception {
        float[] input=values(w,h,pattern);
        Bitmap output=new Bitmap(w,h,new int[w*h]);
        int sx=partial?2:0, sy=partial?1:0, ex=partial?w-1:w, ey=partial?h-1:h;
        JavaImageFunctionsHDR.AvgBrightenApplyFunction brighten=new JavaImageFunctionsHDR.AvgBrightenApplyFunction(
                input,w,h,1.3f,0.8f,16f,128f,255f,median,4f,extra,extra);
        JavaImageProcessing.applyFunction(brighten,null,output,sx,sy,ex,ey);
        long calls=JavaImageFunctionsHDR.medianSampleLoads.getAndSet(0L);
        long columns=Math.max(0,Math.min(ex,w-1)-Math.max(sx,1));
        long rows=Math.max(0,Math.min(ey,h-1)-Math.max(sy,1));
        long old=5*columns*rows;
        long rolled=columns>0?rows*(5+3*(columns-1)):0;
        System.out.println(w+","+h+","+pattern+","+median+","+extra+","+partial+";"+
                hash(input,output.copyPixels())+";"+calls+";"+old+";"+rolled);
    }

    public static void main(String[] args) throws Exception {
        for(int w:new int[]{1,2,3,7,31,64}) for(int h:new int[]{1,2,3,15,16,63,64,65,257})
            for(int pattern=0;pattern<4;pattern++) {
                run(w,h,pattern,0.5f,false,false);
                run(w,h,pattern,1f,true,false);
                if(w>=7 && h>=15) run(w,h,pattern,1f,false,true);
            }
        run(403,33,1,1f,false,false);
    }
}
