# Experimental stock NR temporal residual taper

Independent GPL-3.0-or-later stock JPEG NR experiment inspired by public Arco
[Shaders.kt temporal merging](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/processing/Shaders.kt#L256).
Arco reduces contributions when aligned differences look more like scene
motion than noise. Talkman's existing stock JPEG NR computes a residual
against its existing first/reference data and Wiener cutoff, then rejects
a new contribution above that cutoff. This experiment smooths the existing
contribution near its cutoff; it does not import Arco's RAW noise estimate,
hardware model, motion measurement or fusion shader.

Explicit owner experiment (development build property support required):

```sh
adb shell setprop persist.debug.lumia.nr_temporal_taper 1
# Disable after comparing stock NR behaviour:
adb shell setprop persist.debug.lumia.nr_temporal_taper 0
```

The flag defaults off and is considered only for Talkman rear ordinary
Camera2 JPEG AVERAGE (stock NR), no extensions or capture intent. The
setting is sampled once before the first merge and stored in AvgData for
all successive frames, so changing the property does not switch policy
mid-merge. The old public processAvg API defaults to false. With the
experiment enabled, below and at half of the existing positive cutoff
the stock contribution remains identical. In its upper half, multiply
the existing new-frame weight by a linear taper from one to zero, with
zero contribution exactly at cutoff. Above cutoff the existing rejection
remains unchanged. The retained-aggregate weight remains complementary;
the existing averaging formula, residual computation, alignment and
ISO-based limits are not changed. No additional frame, image buffer,
allocation, traversal or sensor setting.

This only reduces new-frame contribution near a stock residual threshold,
not a demonstrated motion/ghost classification. It can trade away
noise reduction on legitimately varying or noisy detail. Real matched
static and moving-scene A/B is needed for noise, apparent ghosting and
detail; no claim about photo quality, latency, energy or camera hardware.
Windows ARC, HAL, RAW, default capture and existing finish experiments are
unchanged.

Host source test extracts and executes the actual temporal blend branch
using neutral numeric inputs; it checks bit-identical default/low-residual
cases, monotonic diminishing contributions and cutoff boundaries across
ordinary stock cutoff ratios, and initial/update binding:

```sh
python -B tools/tests/test_lumia_nr_temporal.py
```

No Android runtime or physical test, no actual/user photos.
