# SPDX-License-Identifier: GPL-3.0-or-later
"""Source contract only; no simulated decoder failure or device execution."""
import os
import pathlib
import re
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / 'app/src/main/java/net/sourceforge/opencamera'

def read(name, env):
    return pathlib.Path(os.environ.get(env, SRC / name)).read_text()

class BatchContract(unittest.TestCase):
    def setUp(self):
        saver = read('ImageSaver.java', 'NR_SAVER_SOURCE')
        self.segment = saver.split('final boolean use_smp = !(', 1)[1].split(
            'final boolean nrHighlightCap', 1)[0]
        self.decoder = read('ImageUtils.java', 'NR_UTILS_SOURCE')

    def test_decode_failure_keeps_first_frame(self):
        saver = read('ImageSaver.java', 'NR_SAVER_SOURCE')
        fallback = saver.split('private boolean saveNrDecodeFallback(', 1)[1].split('private void saveBaseImages', 1)[0]
        self.assertIn('main_activity.savingImage(false);', fallback)
        self.assertIn('saveSingleImageNow(request, request.jpeg_images.get(0), null, ""', fallback)

    def test_batch_return_ownership(self):
        block = self.decoder.split('static List<Bitmap> loadBitmaps(', 1)[1]
        cleanup = block.split('if( !ok ) {', 1)[1].split('return bitmaps;', 1)[0]
        self.assertIn('threads[i].bitmap.recycle();', cleanup)
        self.assertIn('threads[i].bitmap = null;', cleanup)
        self.assertIn('bitmaps.clear();', cleanup)
        self.assertIn('return null;', cleanup)

    def test_first_batch_contract(self):
        s = self.segment
        after = s.split('bitmaps = ImageUtils.loadBitmaps(sub_jpeg_list, -1, inSampleSize);', 1)[1]
        # The return contract is resolved before the list is observed or used.
        self.assertRegex(after, r'^\s*if \(bitmaps == null\) \{\s*return saveNrDecodeFallback\(request\);\s*\}\s*if\( MyDebug\.LOG \)')
        self.assertLess(after.index('bitmap0 = bitmaps.get(0);'), after.index('HDRProcessor.AvgData avg_data ='))

    def test_later_batch_contract(self):
        s = self.segment
        after = s.split('List<Bitmap> new_bitmaps = ImageUtils.loadBitmaps(sub_jpeg_list, -1, inSampleSize);', 1)[1]
        self.assertRegex(after, r'^\s*if \(new_bitmaps == null\) \{\s*avg_data\.destroy\(\);\s*return saveNrDecodeFallback\(request\);\s*\}\s*bitmaps\.addAll\(new_bitmaps\);')
        # Refill occurs after the previous list was consumed, not while it owns a frame.
        self.assertLess(s.index('if( i < bitmaps.size() )'), s.index('List<Bitmap> new_bitmaps ='))
        self.assertIn('bitmaps.set(0, null);', s)
        self.assertIn('bitmaps.set(1, null);', s)
        self.assertIn('bitmaps.set(i, null);', s)

if __name__ == '__main__':
    unittest.main()
