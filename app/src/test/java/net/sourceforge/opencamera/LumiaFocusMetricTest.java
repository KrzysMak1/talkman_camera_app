/* SPDX-License-Identifier: GPL-3.0-or-later */
package net.sourceforge.opencamera;

/** Standalone regression tests: javac + java -ea, no device, no external test libraries. */
public final class LumiaFocusMetricTest {
    private static final int W=256,H=192;
    private static final int[] ROI={48,32,208,160};
    private static void check(boolean condition,String message) {
        if(!condition) throw new AssertionError(message);
    }
    private static byte[] texture() {
        byte[] a=new byte[W*H];
        for(int y=0;y<H;y++) for(int x=0;x<W;x++)
            a[y*W+x]=(byte)(((x/12+y/12)%2==0)?60:180);
        return a;
    }
    private static byte[] blur(byte[] a,int radius) {
        byte[] b=new byte[a.length];
        for(int y=0;y<H;y++) for(int x=0;x<W;x++) {
            int sum=0,n=0;
            for(int yy=Math.max(0,y-radius); yy<=Math.min(H-1,y+radius); yy++)
                for(int xx=Math.max(0,x-radius);xx<=Math.min(W-1,x+radius);xx++) { sum+=a[yy*W+xx]&255; n++; }
            b[y*W+x]=(byte)(sum/n);
        }
        return b;
    }
    public static void main(String[] args) {
        byte[] a=texture();
        double previous=Double.POSITIVE_INFINITY;
        for(int r=0;r<=5;r++) {
            LumiaFocusMetric.Sample s=LumiaFocusMetric.measure(r==0?a:blur(a,r),W,H,ROI);
            check(s.usable,"Printed-like edges must be measurable, radius="+r);
            check(s.score<previous,"Blur must reduce contrast, radius="+r);
            previous=s.score;
            System.out.println("blur_radius="+r+" score="+s.score);
        }
        for(int value:new int[]{0,3,100,255}) {
            byte[] flat=new byte[W*H]; java.util.Arrays.fill(flat,(byte)value);
            check(!LumiaFocusMetric.measure(flat,W,H,ROI).usable,"Flat/clipped frame cannot establish focus");
        }
        byte[] noise=new byte[W*H]; java.util.Random rng=new java.util.Random(42);
        for(int i=0;i<noise.length;i++) noise[i]=(byte)(120+rng.nextInt(7)-3);
        check(!LumiaFocusMetric.measure(noise,W,H,ROI).usable,"Low-amplitude sensor noise is not focus evidence");
        check(!LumiaFocusMetric.measure(new byte[1],W,H,ROI).usable,"Truncated frame must be rejected");
        check(!LumiaFocusMetric.measure(null,W,H,ROI).usable,"Missing frame must be rejected");
        for(int p=0;p<=100;p++) {
            int[] fine=LumiaFocusMetric.refine(p); int prev=-1;
            check(fine.length>=3 && fine.length<=5,"Bounded refinement count");
            boolean contains=false;
            for(int x:fine) { check(x>=0 && x<=100 && x>prev,"Sorted unique safe positions"); prev=x; if(x==p)contains=true; }
            check(contains,"Refinement must remeasure coarse winner");
        }
        check(LumiaFocusMetric.median(4,100,3)==4,"One spurious frame must not choose the peak");
        check(LumiaFocusMetric.confident(.01,.002,.009),"Stable peak must pass");
        check(!LumiaFocusMetric.confident(.01,.0099,.01),"Flat lens response must fail");
        check(!LumiaFocusMetric.confident(.01,.002,.001),"Target lost after lens return must fail");
        check(!LumiaFocusMetric.confident(Double.NaN,0,.01),"NaN must not report AF success");
        System.out.println("PASS: blur, flat/dark/clipped/noisy/invalid frames, all 101 refinement centres, peak confidence");
    }
}
