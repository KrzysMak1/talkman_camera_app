# Experimental stock NR highlight gain cap

This independent GPL-3.0-or-later experiment is inspired by the public Arco
[highlight-aware gain planning](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/processing/MultiFrameProcessor.kt#L456).
Arco works from RAW data; this experiment does **not** copy its processing
pipeline, use shorter exposures, recover RAW highlights or change calibration.

It defaults off. Explicit owner experiment (on a development build where the
existing property mechanism permits setting it):

```sh
adb shell setprop persist.debug.lumia.nr_highlight_cap 1
# Disable after comparing stock Open Camera NR photos:
adb shell setprop persist.debug.lumia.nr_highlight_cap 0
```

The save path checks the property only for rear ordinary Camera2 JPEG
AVERAGE (stock NR), not image-capture intents, front camera, extensions or
nonstandard output formats. It does not change exposure, ISO, source JPEG,
merge/alignment or any Windows ARC/PureView/RAW/HAL path. The current stock
max-RGB histogram is used without extra image traversal. A lower target is
considered only for the existing dark-scene/no-DRO-contrast branch, valid
positive request ISO/exposure, median 1–100, maximum >=245 and >=2% of pixels
in bins >=235. When stock gain exceeds 1.25, a lower target is passed to the
existing piecewise model; only a valid lower gain <=1.25 and positive finite
gamma is accepted. Existing black level, white preprocessing, median
filtering and normal save path are untouched. This can deliberately reduce
shadow brightening; it is not an established Lumia photo-quality improvement.

Host check (JDK with compiler module, no Android dependency):

```sh
python -B tools/tests/test_lumia_nr_highlight.py
```

The host harness extracts and compiles the actual stock factor functions with
the new gate. Neutral histograms and independently evaluated existing
piecewise mapping exercise the cap, tie/default cases and monotonic finite
output. This does not execute Android Bitmap or the actual renderer; use
the same static scene, exact settings, stock NR mode and comparable frame
sets to compare output JPEGs on a handset. No Android/device claim.
