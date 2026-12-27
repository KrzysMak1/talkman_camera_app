# Actual Android stock NR pipeline qualification

This is a source-only Android instrumentation package for the existing
independent stock NR experiments (not a capture or production feature).
It invokes the real Talkman public app `ImageUtils.loadBitmap`,
`HDRProcessor.processAvg`, `updateAvg` and `avgBrighten` on four generated
ordinary in-memory JPEGs per fixture. It does not start an application
Activity, camera, media provider or storage access, and uses no user photos.
The Android target context is supplied directly to the existing HDRProcessor
constructor. Existing production files, controls and defaults are unchanged.

Two neutral synthetic fixture categories:
- Flat grey, low ISO/short exposure metadata.
- Mixed static structure, color patches, bright areas and a shifted shape,
  high ISO/longer exposure metadata.

Each fixture is decoded using the same single-image ImageUtils function
and the existing HDRProcessor sampling choice. The old public process/finish
APIs and the current explicit all-off APIs must produce identical dimensions
and every output pixel. Each of the four current processing options is then
activated **one at a time** through the actual internal parameter, separately
from production property/capture controls:

- Temporal merge residual taper.
- Highlight gain-factor cap.
- Scalar luma sharpening.
- Additive chroma alignment.

The test checks actual output geometry/opaque pixels, ownership cleanup of
the original and subsequent frame bitmaps, and SHA-256 integrity of the
unchanged synthetic JPEG inputs. It reports only aggregate changed-pixel
count and maximum encoded channel delta relative to all-off. A zero
difference can legitimately mean the fixture does not trigger an algorithm;
no minimum difference, quality ranking, ghosting, latency, or optical
improvement is asserted.

This test isolates the real stock NR processing pipeline after capture,
not ImageSaver's full storage/media path, Camera2 capture/metadata, actual
device sensor data or the Windows path. It uses sequential decoding for
all cases to isolate processing; the separate existing
`LumiaNrDecodeInstrumentedTest` compares the Android SMP and sequential
decoder outputs.

## Owner-side native test

With the exact app source, local Android SDK/Gradle and development target:

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=net.sourceforge.opencamera.LumiaNrPipelineInstrumentedTest
adb logcat -d -s LumiaNrPipelineTest:I
```

Source-binding host test (no Android):

```sh
python -B tools/tests/test_lumia_nr_pipeline.py
```

No Android SDK/device was available here, so instrumentation was **not
compiled or executed**. Host checks confirm exact current API routing and
the absence of camera/media/file operations in this test's source only.
The actual Android output equality and per-option observations require
the owner-side run, then matched-scene photo tests for visual evaluation.
