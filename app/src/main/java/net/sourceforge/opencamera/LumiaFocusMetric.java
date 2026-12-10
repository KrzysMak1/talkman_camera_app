/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

/** Contrast of real preview luminance. No JPEG sharpening or invented AF results. */
public final class LumiaFocusMetric {
    private LumiaFocusMetric() { }
    public static final class Sample {
        public final double score, mean, variance, clipped;
        public final boolean usable;
        Sample(double score, double mean, double variance, double clipped, boolean usable) {
            this.score=score; this.mean=mean; this.variance=variance;
            this.clipped=clipped; this.usable=usable;
        }
    }
    private static double y(byte[] data, int width, int x, int y) {
        int p=y*width+x;
        // Small box filter suppresses isolated preview noise before measuring edges.
        return ((data[p]&255)+(data[p+1]&255)+(data[p+width]&255)+(data[p+width+1]&255))*0.25;
    }
    public static Sample measure(byte[] data, int width, int height, int[] roi) {
        if(width<16 || height<16 || data==null || (long)width*height>data.length || roi==null || roi.length!=4)
            return new Sample(0,0,0,1,false);
        int step=Math.max(1, Math.max(roi[2]-roi[0],roi[3]-roi[1])/160);
        int left=Math.max(step,roi[0]), top=Math.max(step,roi[1]);
        int right=Math.min(width-step-2,roi[2]), bottom=Math.min(height-step-2,roi[3]);
        double total=0, total2=0, energy=0; int n=0, clipped=0;
        for(int yy=top; yy<bottom; yy+=step) for(int xx=left; xx<right; xx+=step) {
            double a=y(data,width,xx-step,yy-step), b=y(data,width,xx,yy-step), c=y(data,width,xx+step,yy-step);
            double d=y(data,width,xx-step,yy), e=y(data,width,xx,yy), f=y(data,width,xx+step,yy);
            double g=y(data,width,xx-step,yy+step), h=y(data,width,xx,yy+step), i=y(data,width,xx+step,yy+step);
            double gx=c+2*f+i-a-2*d-g, gy=g+2*h+i-a-2*b-c;
            energy+=gx*gx+gy*gy; total+=e; total2+=e*e; n++;
            if(e<=4 || e>=250) clipped++;
        }
        if(n<64) return new Sample(0,0,0,1,false);
        double mean=total/n, variance=Math.max(0,total2/n-mean*mean);
        double score=energy/(n*64.0*(mean*mean+100));
        double clipping=(double)clipped/n;
        boolean usable=mean>=8 && mean<=247 && variance>=4 && clipping<0.85 && score>0.00015;
        return new Sample(score,mean,variance,clipping,usable);
    }
    public static double median(double a, double b, double c) {
        return a+b+c-Math.min(a,Math.min(b,c))-Math.max(a,Math.max(b,c));
    }
    /** Deterministic bounded refinement around the measured coarse peak. */
    public static int[] refine(int centre) {
        if(centre<0 || centre>100) throw new IllegalArgumentException("focus scale");
        java.util.ArrayList<Integer> values=new java.util.ArrayList<>();
        for(int delta: new int[]{-6,-3,0,3,6}) {
            int value=Math.max(0,Math.min(100,centre+delta));
            if(!values.contains(value)) values.add(value);
        }
        int[] result=new int[values.size()];
        for(int i=0;i<result.length;i++) result[i]=values.get(i);
        return result;
    }
    public static boolean confident(double best, double worst, double verified) {
        return Double.isFinite(best) && best>0.00015 && worst>=0 &&
            best-worst>Math.max(0.00003,best*0.06) && verified>=best*0.65;
    }
}
