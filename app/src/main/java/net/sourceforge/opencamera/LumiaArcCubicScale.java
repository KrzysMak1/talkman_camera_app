// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

/** Independent separable Catmull-Rom interpolation; inspired by the public Arco
 *  UPSCALE shader (giannoccarol/cityman-camera, 637ad02d). The per-pass local
 *  envelope clamp is an independent choice to constrain ringing. */
final class LumiaArcCubicScale {
    interface Rows { void read(int row, int[] pixels); }
    interface Output { void write(int row, int[] pixels); }
    private LumiaArcCubicScale() {}

    static boolean eligible(int sw,int sh,int dw,int dh) {
        if (sw<64 || sh<64 || dw<=sw || dh<=sh || dw>8192 || dh>8192 ||
                ((sw|sh|dw|dh)&1)!=0 || (long)dw*dh>8L*1024*1024 ||
                4L*dw<5L*sw || 4L*dh<5L*sh || 2L*dw>5L*sw || 2L*dh>5L*sh)
            return false;
        long a=(long)dw*sh,b=(long)dh*sw;
        return Math.abs(a-b)*200<=Math.max(a,b);
    }

    private static int clamp(int x,int n) { return Math.max(0,Math.min(n-1,x)); }
    private static float cubic(float a,float b,float c,float d,float t) {
        float v=b+0.5f*t*(c-a+t*(2*a-5*b+4*c-d+t*(3*(b-c)+d-a)));
        return Math.max(Math.min(b,c),Math.min(Math.max(b,c),v));
    }
    private static int channel(int x,int shift) { return (x>>>shift)&255; }
    private static int round(float v) { return Math.max(0,Math.min(255,Math.round(v))); }

    static void scale(int sw,int sh,int dw,int dh,Rows source,Output target) {
        if (!eligible(sw,sh,dw,dh)) throw new IllegalArgumentException("cubic geometry");
        int[] xi=new int[dw],src=new int[sw],dst=new int[dw];
        float[] xf=new float[dw];
        for (int x=0;x<dw;x++) {
            double at=(x+0.5)*sw/dw-0.5;
            xi[x]=(int)Math.floor(at); xf[x]=(float)(at-xi[x]);
        }
        // Four consecutive source rows have distinct slots modulo four.
        // Clamped edge rows can repeat, sharing their slot harmlessly.
        int[] tags={-1,-1,-1,-1};
        float[][] cache=new float[4][3*dw];
        for (int y=0;y<dh;y++) {
            double at=(y+0.5)*sh/dh-0.5;
            int base=(int)Math.floor(at);
            float f=(float)(at-base);
            for (int j=-1;j<=2;j++) {
                int sy=clamp(base+j,sh),slot=sy&3;
                if (tags[slot]==sy) continue;
                source.read(sy,src);
                float[] row=cache[slot];
                for(int x=0;x<dw;x++) {
                    int i=xi[x],a=src[clamp(i-1,sw)],b=src[clamp(i,sw)],
                            c=src[clamp(i+1,sw)],d=src[clamp(i+2,sw)];
                    for (int ch=0;ch<3;ch++) {
                        int shift=16-8*ch;
                        row[3*x+ch]=cubic(channel(a,shift),channel(b,shift),
                                channel(c,shift),channel(d,shift),xf[x]);
                    }
                }
                tags[slot]=sy;
            }
            float[] a=cache[clamp(base-1,sh)&3],b=cache[clamp(base,sh)&3],
                    c=cache[clamp(base+1,sh)&3],d=cache[clamp(base+2,sh)&3];
            for(int x=0;x<dw;x++) {
                int p=0xff000000;
                for(int ch=0;ch<3;ch++) {
                    int k=3*x+ch;
                    p|=round(cubic(a[k],b[k],c[k],d[k],f))<<(16-8*ch);
                }
                dst[x]=p;
            }
            target.write(y,dst);
        }
    }
}
