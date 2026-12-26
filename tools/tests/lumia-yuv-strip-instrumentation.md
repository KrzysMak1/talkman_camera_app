# Android NV21/YuvImage strip qualification (explicit synthetic test)

This is the next step after dormant `LumiaStripJpeg` (#17), before any parallel
encoder is permitted into the real save path. The idea is inspired by Lorenzo
Giannoccaro and contributors' [Arco parallel JPEG](https://github.com/giannoccarol/cityman-camera/blob/main/app/src/main/java/org/cityman/camera/processing/ParallelJpeg.kt)
(GPL-3.0-or-later); the code here is independent. Exact owner App #17 head
`75cc14e1ba9d8d9657d4caefb9315a1876ad740d`, existing `LumiaWindowsArc.java`
`da7572f495018daf6be2e9e2d488cb04232d4988` uses packed NV21 and `new YuvImage(nv,
ImageFormat.NV21,width,height,null)` then its one-shot `compressToJpeg(win,95,
encoded)`, with conditional scaling later. No changes to that code or its
hardware fallback, settings, default, threads, or capture behavior. The test
runs only synthetic NV21 in memory and requests no camera, file/media or
location permission. The pure `LumiaNv21Strip` helper has no production caller.

## Why a native Android test is necessary

[Android YuvImage](https://developer.android.com/reference/android/graphics/YuvImage)
accepts explicit per-plane strides or packed input and may modify an unaligned
crop rectangle for chroma alignment. The test only qualifies even geometry;
copy the precise requested crop's Y and paired VU rows (including nonzero crop
origin and padded source strides), using independent packed arrays and fresh
YuvImage and Rect objects in up to four diagnostic workers. Neither a mutable
encoder nor the original source is modified/shared among writers. Every call to
Android's actual `compressToJpeg` must report success and preserve the even Rect.
The ordinary single native encode of the entire requested window is the reference.
The actual prior `LumiaStripJpeg` must accept all native strips and produce a
complete joined JPEG. No candidate is written or used by the app. A failed
qualification fails the test; it cannot change the primary photo.

An independent header comparison verifies that the complete actual reference
and assembled header match except for the expected DRI interval, and Android
BitmapFactory decodes both sequentially. Every decoded ARGB pixel in scan order
is included in SHA-256, with actual dimensions checked. No full-size duplicate
bitmap retention. Synthetic source is independently rehashed after both paths.
The test logs full encode wall time, parallel strip wall time, copy/encode summed
worker times (not latency), join time, both-decode time, encoded byte sizes and
header/pixel equivalence. A single diagnostic sample is not a benchmark; repeat
on the same handset and system, record thermal/background conditions and distinguish
encoding time from shutter-to-file. The encoded-byte budget is 32 MiB for each
reference or entire strip set, four workers maximum, finite synthetic cases and
bounded test waiting. Cancelled native calls are not assumed to be interruptible;
worker termination is asserted after the test. This is not a qualified live
worker lifetime policy.

## Owner run (requires actual Android test APK)

Use the existing Gradle Android test workflow, or after the matching app and test
APK are installed, explicitly select the instrumentation class:

```sh
adb shell am instrument -w \
  -e class net.sourceforge.opencamera.LumiaYuvStripInstrumentedTest#actualAndroidYuvImageSmallCrops \
  net.sourceforge.opencamera.test/androidx.test.runner.AndroidJUnitRunner
```

Four small actual native synthetic cases cover packed grayscale, padded/nonzero
color crop, packed nonzero non-MCU width, and current 5344-pixel-width geometry
with short height. For the two **optional full-size synthetic** windows matching
current public rear crop sizes (4992×3744 and 5344×3008), explicitly request:

```sh
adb shell am instrument -w -e lumiaFullCrop 1 \
  -e class net.sourceforge.opencamera.LumiaYuvStripInstrumentedTest#actualAndroidYuvImageFullCropsOptIn \
  net.sourceforge.opencamera.test/androidx.test.runner.AndroidJUnitRunner
```

This method is skipped unless the argument is `1` and the app heap maximum is
at least 256 MiB. It can still be resource intensive; no full-size test is
forced. Inspect `adb logcat -s LumiaYuvStripTest` for neutral numeric results.
Pass means only the tested synthetic crop/producer and decoder matched; failure,
skip or absent results are not qualification. No production property or live
save path is enabled. No device/app installation or APK build was performed in
the preparation environment (JDK only, no Android SDK/adb/device).

## Host evidence

`python3 tools/tests/test_lumia_nv21_strip.py` compiles the actual pure Java strip
copy and exact #17 planner. It checks every packed Y/VU byte against independent
synthetic coordinates across five frames/crop patterns, including the two full
public rear geometry windows with explicit strides. It also checks original
source arrays remain equal and ordinary unaligned crops do not silently round.
Static source checks verify the instrumentation invokes actual Android native
encoder/decoder, correct helper and no media/camera access. This is **not** a
run or compilation of the Android instrumentation itself. The prior #17
ImageIO/libjpeg host evidence is not substituted for Android results.
