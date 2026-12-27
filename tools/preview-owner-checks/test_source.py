# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib,unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
TEST=ROOT/'app/src/androidTest/java/net/sourceforge/opencamera/LumiaHistogramHighCodeInstrumentedTest.java'
class TestBinding(unittest.TestCase):
    def test_actual_producer_call(self):
        p=(SRC/'preview/Preview.java').read_text()
        t=TEST.read_text()
        for expr in ('ComputeHistogramApplyFunction.Type.TYPE_LUMINANCE','JavaImageProcessing.applyFunction(function,','function.getHistogram()','LumiaHistogramHighCode.measure('):
            self.assertIn(expr,p)
            self.assertIn(expr,t)
        self.assertIn('Bitmap.Config.ARGB_8888',t)
        self.assertIn('bitmap.recycle();',t)
        self.assertIn('assertArrayEquals(expected, actual);',t)
        self.assertIn('assertArrayEquals(expected, changed);',t)
    def test_neutral_fixture_expectations(self):
        for n in (100,400):
            high=n//100
            bins={249:n-high-3,250:(high+1)//2,255:high//2,76:1,150:1,29:1}
            self.assertEqual(sum(bins.values()),n)
            self.assertEqual(sum(v for k,v in bins.items() if k>=250),high)
            self.assertEqual(high*100,n)
            self.assertGreater((high+1)*100,n)
            # Exact integer half-up tenths, independent of production Java.
            rounded_tenths=(2000*(high+1)+n)//(2*n)
            self.assertEqual(rounded_tenths,20 if n==100 else 13)
if __name__=='__main__':unittest.main()
