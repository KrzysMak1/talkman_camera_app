# Experimental stock NR scalar luminance sharpening

An independent GPL-3.0-or-later stock JPEG NR experiment inspired by Arco's
public [luminance-only SHARPEN shader](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/processing/Shaders.kt).
The Arco shader applies a common luminance residual to RGB; this experiment
uses the existing Talkman stock NR blur/residual and independently limits
the equal-channel shift. It does not import Arco's GPU shader or RAW processing.

Explicit owner experiment (development build property support required):

```sh
adb shell setprop persist.debug.lumia.nr_luma_sharpen 1
# Disable after same-scene comparison:
adb shell setprop persist.debug.lumia.nr_luma_sharpen 0
```

The flag defaults off and is considered only for Talkman rear ordinary
Camera2 JPEG AVERAGE (stock NR), no extensions or capture intent. The
existing independently applied RGB unsharp residual remains unchanged when
off. When enabled, the existing residual is projected onto standard
luminance weights, a small soft threshold of four and a maximum absolute
shift of sixteen are applied in the existing 8-bit RGB scale (experimental
values, not sensor calibration). The same shift is further limited by the
RGB headroom of the pre-sharpen pixel. For finite in-range RGB, this
preserves channel differences at the sharpening stage and avoids additional
per-channel clipping at that stage. Later stock black/white mapping, gamma,
contrast and JPEG encoding can still alter colors. The experiment may also
reduce sharpening of color-only edges or fine detail; optical/color quality
requires actual matched-scene A/B. It changes no exposure, ISO, alignment,
merge, save path, RAW, Windows ARC, HAL or default capture.

Host source test extracts and executes the actual renderer branch with
neutral RGBs, checking stock example, flat/chroma-only detail cases, finite
common shift, bounded headroom and channel differences:

```sh
python -B tools/tests/test_lumia_nr_sharpen.py
```

This is not Android Bitmap/renderer execution, no device or photo access.
