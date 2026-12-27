# SPDX-License-Identifier: GPL-3.0-or-later
"""Host source-binding checks for the unexecuted native stock NR instrumentation."""
import pathlib, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
ANDROID=ROOT/'app/src/androidTest/java/net/sourceforge/opencamera'
class TestPipeline(unittest.TestCase):
    def test_exact_native_pipeline_bindings(self):
        test=(ANDROID/'LumiaNrPipelineInstrumentedTest.java').read_text()
        hdr=(SRC/'HDRProcessor.java').read_text()
        image=(SRC/'ImageSaver.java').read_text()
        for token in ('new HDRProcessor(InstrumentationRegistry.getInstrumentation().getTargetContext(),false)',
                      'ImageUtils.loadBitmap(', 'processor.getAvgSampleSize(iso, exposureNs)',
                      'processor.processAvg(', 'processor.updateAvg(', 'processor.avgBrighten(',
                      'avg.destroy()', 'output.recycle()', 'processor.onDestroy()',
                      'assertArrayEquals(legacy.pixels, allOff.pixels)',
                      'Options.TEMPORAL', 'Options.HIGHLIGHT', 'Options.SHARPEN', 'Options.CHROMA',
                      'assertArrayEquals(sourceHashes.get(i),digest(jpegs.get(i)))'):
            self.assertIn(token,test)
        self.assertIn('return processAvg(bitmap_avg, bitmap_new, avg_factor, iso, exposure_time, zoom_factor, false);',hdr)
        self.assertIn('return avgBrighten(avg_data, width, height, iso, exposure_time, false);',hdr)
        self.assertIn('return avgBrighten(avg_data, width, height, iso, exposure_time, highlightCap, false);',hdr)
        self.assertIn('return avgBrighten(avg_data, width, height, iso, exposure_time, highlightCap, lumaSharpen, false);',hdr)
        self.assertIn('avg_data.temporalTaper',hdr)
        self.assertIn('hdrProcessor.updateAvg(avg_data, width, height, new_bitmap, avg_factor, request.iso, request.exposure_time, request.zoom_factor);',image)
        for token in ('CameraManager','CameraDevice','ImageReader','MediaStore','getExternalFilesDir','FileOutputStream','ActivityScenario'):
            self.assertNotIn(token,test)
    def test_only_aggregate_observations(self):
        test=(ANDROID/'LumiaNrPipelineInstrumentedTest.java').read_text()
        self.assertIn('changedPixels=',test)
        self.assertIn('maxChannelDelta=',test)
        self.assertNotIn('assertTrue(changed',test)
        self.assertNotIn('assertNotEquals',test)
if __name__=='__main__':unittest.main()
