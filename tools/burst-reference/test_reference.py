# SPDX-License-Identifier: GPL-3.0-or-later
import contextlib
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest

import numpy as np
from PIL import Image, ImageFilter

from reference import compare, main

class ReferenceTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        yy, xx = np.indices((384, 512))
        # Broad edges across the entire scene, with no clipping.
        levels = (80 + 90 * ((xx // 13 + yy // 19) % 2)).astype(np.uint8)
        self.chart = Image.fromarray(levels).convert("RGB")
    def save(self, img, name):
        path = self.root / (name + ".jpg")
        img.save(path, quality=95, subsampling=0)
        return path
    def test_prefers_sharper_consistent_reference(self):
        paths = [self.save(self.chart.filter(ImageFilter.GaussianBlur(3)), "first"),
                 self.save(self.chart, "second"),
                 self.save(self.chart.filter(ImageFilter.GaussianBlur(2)), "third")]
        before = [hashlib.sha256(p.read_bytes()).hexdigest() for p in paths]
        report = compare(paths)
        self.assertEqual(report["suggested_index"], 1)
        self.assertGreater(report["frames"][1]["median_edge_score"], report["frames"][0]["median_edge_score"])
        self.assertEqual(before, [hashlib.sha256(p.read_bytes()).hexdigest() for p in paths])
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            self.assertEqual(main([str(p) for p in paths]), 0)
        self.assertEqual(json.loads(stdout.getvalue())["suggested_index"], 1)
    def test_identical_keeps_first(self):
        paths = [self.save(self.chart, str(i)) for i in range(3)]
        self.assertEqual(compare(paths)["suggested_index"], 0)
    def test_brighter_candidate_reports_clipping_and_keeps_reference(self):
        clipped = np.minimum(np.asarray(self.chart, dtype=np.int16) + 100, 255).astype(np.uint8)
        paths = [self.save(self.chart.filter(ImageFilter.GaussianBlur(2)), "first"),
                 self.save(Image.fromarray(clipped), "clipped")]
        result = compare(paths)
        self.assertEqual(result["suggested_index"], 0)
        self.assertGreater(result["frames"][1]["near_clip_fraction"], .3)
    def test_saturated_single_channel_reported(self):
        arr = np.asarray(self.chart).copy()
        arr[:96, :, 0] = 255
        paths = [self.save(self.chart, "original"), self.save(Image.fromarray(arr), "red")]
        result = compare(paths)
        self.assertGreater(result["frames"][1]["near_clip_fraction"], .24)
        self.assertEqual(result["suggested_index"], 0)
    def test_flat_scene_keeps_first(self):
        flat = Image.new("RGB", (512,384), (128,128,128))
        self.assertEqual(compare([self.save(flat,"flat1"), self.save(flat,"flat2")])["suggested_index"],0)
    def test_talkman_full_crop_dimensions(self):
        # One ordinary neutral full-size synthetic rear crop, no handset.
        full = Image.new("RGB", (4992, 3744), (120, 120, 120))
        paths = [self.save(full, "full1"), self.save(full, "full2")]
        result = compare(paths)
        self.assertEqual((result["width"], result["height"]), (4992, 3744))
        self.assertEqual(result["suggested_index"], 0)
        self.assertEqual(result["frames"][0]["near_clip_fraction"], 0.0)
    def test_mismatched_geometry_not_compared(self):
        paths = [self.save(self.chart, "first"), self.save(self.chart.resize((384,384)), "other")]
        with self.assertRaises(ValueError):
            compare(paths)
    def test_mismatched_orientation_not_compared(self):
        first = self.save(self.chart, "first")
        second = self.root / "other.jpg"
        exif = self.chart.getexif()
        exif[274] = 6
        self.chart.save(second, exif=exif, quality=95)
        with self.assertRaises(ValueError):
            compare([first,second])

if __name__ == "__main__":
    unittest.main()
