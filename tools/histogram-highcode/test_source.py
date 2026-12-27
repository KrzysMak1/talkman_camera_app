# SPDX-License-Identifier: GPL-3.0-or-later
"""Ordinary source binding only; Android preview not executed."""
from pathlib import Path
import unittest
ROOT=Path(__file__).resolve().parents[2]
JAVA=ROOT/'app/src/main/java/net/sourceforge/opencamera'
P=(JAVA/'preview/Preview.java').read_text()
D=(JAVA/'ui/DrawPreview.java').read_text()
class Binding(unittest.TestCase):
    def test_existing_histogram_pipeline(self):
        self.assertIn('LumiaWindowsArc.flag("persist.debug.lumia.histogram_highcode")',P)
        self.assertIn('update_histogram && preview.histogramHighCodeScope()',P)
        self.assertIn('switch( actualHistogramType )',P)
        self.assertIn('actualHistogramType == HistogramType.HISTOGRAM_TYPE_LUMINANCE',P)
        self.assertIn('result.new_histogram = function.getHistogram();',P)
        self.assertIn('LumiaHistogramHighCode.measure(result.new_histogram, highCodeGeneration, highCodeReceivedMs)',P)
        self.assertIn('preview.histogram = result.new_histogram;',P)
        self.assertIn('highCodeController.get() == preview.camera_controller',P)
        self.assertIn('preview_bitmapReference.get() == preview.preview_bitmap',P)
        self.assertIn('sample.current(preview.highCodeGeneration.get(), SystemClock.elapsedRealtime())',P)
        self.assertIn('!is_video && !is_paused && !applicationInterface.isPreviewInBackground() && isPreviewStarted()',P)
        self.assertIn('!isTakingPhotoOrOnTimer() && controller instanceof CameraController2',P)
        self.assertIn('histogram != displayedHistogram',P)
        self.assertIn('Bitmap sampled = textureView.getBitmap(preview_bitmap);',P)
        self.assertIn('sampled == preview_bitmap && textureView.isAvailable() &&',P)
        self.assertIn('generationBefore != preview_bitmap.getGenerationId()',P)
        self.assertLess(P.index('int generationBefore = preview_bitmap.getGenerationId();'), P.index('Bitmap sampled = textureView.getBitmap(preview_bitmap);'))
        self.assertIn('LumiaHistogramHighCode highCode = preview.getHistogramHighCode(histogram);',D)
        self.assertIn('drawHistogramChannel(canvas, histogram, max);\n                        LumiaHistogramHighCode highCode',D)
        self.assertIn('if (highCode != null) drawHistogramHighCode(canvas, highCode);',D)
    def test_lifecycle_and_explicit_scope(self):
        for sig in ('private void closeCamera(boolean async, final CloseCameraCallback closeCameraCallback)',
                    'public void pausePreview(boolean stop_preview)', 'private void cameraOpened()',
                    'private void freePreviewBitmap()', 'public void switchVideo(boolean during_startup, boolean change_user_pref)'):
            self.assertIn(sig+' {\n        clearHistogramHighCode();',P)
        self.assertIn('preview_started_state == PREVIEW_NOT_STARTED ) {\n            clearHistogramHighCode();',P)
        self.assertIn('if (!want_histogram || this.histogram_type != histogram_type) clearHistogramHighCode();',P)
        self.assertIn('if (want_histogram) clearHistogramHighCode();',P)
        self.assertIn('highCodeGeneration.incrementAndGet();\n            highCodeSample = null;',P)
        self.assertIn('preview.highCodeSample = null;',P)
        self.assertIn('LumiaWindowsArc.mark("press");\n        clearHistogramHighCode();',P)
        self.assertIn('if (highCodePaint == null) highCodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);',D)
if __name__=='__main__': unittest.main()
