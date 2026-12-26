# Experimental additive stock NR chroma alignment

Independent GPL-3.0-or-later stock JPEG NR experiment inspired by public Arco
[Shaders.kt additive chroma transfer](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/processing/Shaders.kt#L591).
Arco's RAW/linear pipeline uses additive luminance adjustment instead of a ratio
in very dark regions. This experiment uses the existing Talkman encoded-RGB
stock NR 5×5 colour-only Wiener stage; it does not import the donor shader,
RAW/CCM processing, spatial noise model or calibration.

Explicit owner experiment (development build property support required):

```sh
adb shell setprop persist.debug.lumia.nr_chroma_additive 1
# Disable after same-scene comparison:
adb shell setprop persist.debug.lumia.nr_chroma_additive 0
```

The flag defaults off and is considered only for Talkman rear ordinary
Camera2 JPEG AVERAGE (stock NR), no extensions or capture intent. Stock
green-channel ratio normalization remains unchanged when off. When enabled
and the centre RGB is finite and in gamut, each valid neighbor's weighted
luma is shifted to match centre luma. Its chroma is compressed only as
needed to fit the 0–255 RGB gamut; no division by neighbor brightness.
The existing Wiener weighting and neighborhood/averaging are retained.
An out-of-gamut/nonfinite center retains the stock path; an unqualified
neighbor contributes the centre only in the additive branch. The goal is
to avoid disproportionate near-black ratio scaling, not to recover sensor
noise statistics.

For valid synthetic pixels this preserves the weighted centre luma
(with floating-point tolerance) through the isolated normalization/Wiener
arithmetic. The center already passed prior stock median filtering, and
later stock sharpening, black/white mapping, gamma, contrast and JPEG may
change output luma and color. The experiment may also desaturate some
neighbors near gamut edges; actual visual quality needs matched-scene A/B.
No additional capture, image allocation or traversal is introduced; no
device performance, energy or quality improvement is established. No
exposure/ISO/align/merge/save controls, RAW, Windows ARC, HAL or default
capture changes.

Host source test extracts and executes the actual normalization/Wiener
branch with neutral RGB samples, dark neighbors, the unchanged stock ratio
formula, full gamut and an explicit 25-neighbor average:

```sh
python -B tools/tests/test_lumia_nr_chroma.py
```

No Android renderer or physical device execution, no user photos.
