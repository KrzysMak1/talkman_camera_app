# SPDX-License-Identifier: GPL-3.0-or-later
import contextlib
import hashlib
import io
import json
from pathlib import Path
import unittest
import measure

class MeasureTest(unittest.TestCase):
    def test_isolated_ordinary_intervals(self):
        for origin in (-1000000, 0, 123456789):
            for request_delta in (0, 1000, 8000):
                for jpeg_delta in (0, 80000, 160000):
                    request = origin + request_delta
                    jpeg = request + jpeg_delta
                    for ready_delta in (0, 10000, 200000):
                        for publish_delta in (0, 10000, 200000):
                            actual = measure.intervals(origin, request, jpeg,
                                                       jpeg+ready_delta, jpeg+publish_delta)
                            self.assertEqual(actual, {
                                "press_to_request_mark_us": request_delta,
                                "request_mark_to_jpeg_callback_us": jpeg_delta,
                                "press_to_app_shutter_ready_us": request_delta+jpeg_delta+ready_delta,
                                "press_to_scoped_publish_update_return_us": request_delta+jpeg_delta+publish_delta,
                                "jpeg_callback_to_scoped_publish_update_return_us": publish_delta,
                            })
    def test_numeric_only_cli(self):
        with contextlib.redirect_stdout(io.StringIO()) as out:
            self.assertEqual(measure.main(["--isolated-one-shot", "--press-us", "100",
                "--request-us", "110", "--jpeg-native-us", "130", "--shutter-ready-us", "200",
                "--scoped-publish-update-return-us", "180"]), 0)
        self.assertEqual(json.loads(out.getvalue())["press_to_scoped_publish_update_return_us"], 80)
    def test_source_stage_bindings(self):
        root = Path(__file__).resolve().parents[2]
        src = root/"app/src/main/java/net/sourceforge/opencamera"
        def blob(p):
            data = p.read_bytes()
            return hashlib.sha1(f"blob {len(data)}\0".encode()+data).hexdigest()
        pins = {
            "preview/Preview.java":"57544ca5f1f422671f3235e1d5346c26145ce3b3",
            "cameracontroller/CameraController2.java":"655af231e6dabd589324e544787982b05f9e9332",
            "LumiaWindowsArc.java":"da7572f495018daf6be2e9e2d488cb04232d4988",
        }
        for path, expected in pins.items():
            self.assertEqual(blob(src/path), expected)
        p = (src/"preview/Preview.java").read_text()
        c = (src/"cameracontroller/CameraController2.java").read_text()
        a = (src/"LumiaWindowsArc.java").read_text()
        s = (src/"ImageSaver.java").read_text()
        self.assertIn('LumiaWindowsArc.mark("press");', p)
        self.assertIn('LumiaWindowsArc.mark("jpeg_native");', p)
        self.assertIn('preview_started_state == PREVIEW_STARTED && applicationInterface.canTakeNewPhoto()', p)
        self.assertIn('LumiaWindowsArc.mark("shutter_ready");', p)
        self.assertIn('LumiaWindowsArc.mark("request");\n                                    captureSession.capture(', c)
        self.assertIn('LumiaWindowsArc.mark("request");\n                            captureSession.capture(', c)
        self.assertIn('if (timing()) Log.i(TAG, "RE16_SHOT_TIME stage="+stage+" us="+System.nanoTime()/1000);', a)
        publish = s.split('contentValues.put(MediaStore.Images.Media.IS_PENDING, 0);',1)[1]
        update = 'final int publishedRows = main_activity.getContentResolver().update(saveUri, contentValues, null, null);'
        marks = 'LumiaWindowsArc.mark("scoped_publish_update_return");'
        self.assertTrue(publish.index(update) < publish.index('publishedRows==1') < publish.index(marks))
        self.assertEqual(s.count(marks), 1)
        self.assertIn('LumiaWindowsArc.timing() && publishedRows==1', publish)
        self.assertIn('!background && !raw_only && !request.image_capture_intent', publish)
        self.assertIn('request.process_type==Request.ProcessType.NORMAL', publish)
        self.assertIn('request.jpeg_images!=null && request.jpeg_images.size()==1', publish)
        self.assertIn('request.image_format==Request.ImageFormat.STD', publish)
        self.assertIn('LumiaWindowsArc.mark("file_ready");', s)
        # Existing synchronous ARC and Living Image operations are separate
        # from this row-return marker. It does not attest stock capture.
        self.assertIn('data = background ? data.clone() : LumiaWindowsArc.process(main_activity, data);', s)
        self.assertIn('data = LumiaLivingImage.attach(main_activity, data, lumia_living, LumiaWindowsArc.richCaptureActive);', s)
        self.assertIn('boolean raw_only = !ignore_raw_only && applicationInterface.isRawOnly();', s)
        doc = (root/"tools/capture-latency/README.md").read_text()
        self.assertIn('Synchronous ARC', doc)
        self.assertIn('RAW+JPEG companion', doc)
        self.assertIn('Living Image processing', doc)
        self.assertIn('must independently establish these stock/isolation conditions', doc)
if __name__ == "__main__":
    unittest.main()
