// SPDX-License-Identifier: GPL-3.0-or-later
import net.sourceforge.opencamera.preview.LumiaHistogramHighCode;

public final class HighCodePositive {
    private static int checks;
    private static void expect(boolean v) { checks++; if (!v) throw new AssertionError(); }
    public static void main(String[] args) {
        for (int high=0; high<=1000; high++) {
            int[] bins = new int[256]; bins[249] = 1000-high; bins[250] = high/2; bins[255] = high-high/2;
            int[] immutable = bins.clone();
            LumiaHistogramHighCode value = LumiaHistogramHighCode.measure(bins, 5, 4000);
            expect(value != null);
            expect(value.label.equals("\u2265250: " + high/10 + "." + high%10 + "%"));
            expect(value.warning == (high > 10));
            expect(value.current(5,4000) && value.current(5,4750));
            expect(!value.current(6,4250) && !value.current(5,4751));
            expect(java.util.Arrays.equals(immutable,bins));
        }
        int[] ordinary = new int[256];
        java.util.Arrays.fill(ordinary,1000);
        LumiaHistogramHighCode equal = LumiaHistogramHighCode.measure(ordinary,9,5000);
        expect(equal.warning && equal.label.equals("\u2265250: 2.3%"));
        // Large ordinary count accumulation exercises arithmetic without per-bin truncation.
        java.util.Arrays.fill(ordinary,1000000000);
        LumiaHistogramHighCode balanced = LumiaHistogramHighCode.measure(ordinary,10,6000);
        expect(balanced.warning && balanced.label.equals(equal.label));
        System.out.println("PASS " + checks + " ordinary histogram / generation / freshness checks");
    }
}
