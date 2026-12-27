# Paired RAW noise lab (optional, offline)

This GPL-3.0-or-later host tool prepares a controlled camera comparison without
changing the Android app, capture path, Windows ARC renderer or defaults. Arco
on the Lumia 950 XL uses aligned RAW pair differences to estimate a shot/read
noise curve ([Arco, git tree 637ad02d](https://github.com/giannoccarol/cityman-camera),
`MultiFrameProcessor.kt`, `estimateNoise`). Credit: Lorenzo Giannoccaro and
contributors. The utility here is an independent paired-flat calibration, not
a port of Arco's GPU or processing code. No Arco code or calibration blobs are
copied. Neither module-specific values nor another handset's model is installed.

## Collect a valid comparison

Use the **same handset, sensor, sensor mode, crop, ISO, exposure, lighting and
focus** for two independent RAW captures of a stable, evenly lit gray step
chart. Large uniform brightness steps across the frame provide several bands;
for a single flat level the tool can measure variance but cannot fit a curve.
Do not use a moving scene, ordinary photos with detail or changing illumination:
there is no image registration, robust texture rejection or exposure correction
here. Record the actual capture metadata independently, not only UI settings.
Use Windows and Android pairs separately; retain provenance and never combine
the two different pipelines into one pair.

Export the **unprocessed visible Bayer plane** of each DNG into a contiguous
little-endian unsigned 16-bit binary file (no header, no line padding). Do not
apply demosaicing, linearization, gain, orientation, or black subtraction. For
example, in a separate environment with `rawpy` installed, `raw_image_visible`
provides the Bayer samples; `raw_colors_visible[:2, :2]` provides their phase
indices. Map those indices to `color_desc` and `black_level_per_channel`, check
that a 2×2 Bayer pattern repeats, and verify white level and exposure metadata
from the capture. Export only if the two captures have exactly the same raw
shape, phase order and levels. With NumPy, the plane can be saved using
`raw_image_visible.astype('<u2').tofile(output_path)`. The tool itself uses the
Python 3 standard library only and consumes no DNG or EXIF metadata directly.

```sh
python3 tools/burst-lab/paired_noise.py first.raw16 second.raw16 \
  --width 256 --height 256 --bayer RGGB \
  --black-levels 64 65 66 67 --white-level 1023 \
  --iso 100 --exposure-ns 10000000
```

The dimensions and levels above are **synthetic examples**, not Lumia values.
Black levels are ordered top-left, top-right, bottom-left, bottom-right of the
visible Bayer plane. The two green phases are kept separate. Supply the actual
capture values. ISO and exposure are caller-attested because RAW16 carries no
embedded metadata. The CLI writes numeric JSON to stdout; it does not edit the
sources, save images, or send data anywhere. Redirection is optional.

## Output and limitations

For each Bayer phase separately, the utility bins the mean signal after black
subtraction, excludes pairs where either sample is 0 or at the white level (values below black are kept), leaves out bands with more than 0.1 % clipped pairs (`clipped_bands`),
then computes half the unbiased centered variance of the pair difference. The
identity `Var(A−B)/2 = Var(A)` assumes independent equal-noise captures at the
same light level. The signed mean difference is reported to help flag drift;
nonzero drift, clipping, poor fit or too few bands mean the estimate needs care.
At least three populated brightness bands are required for an optional
nonnegative weighted fit `variance = slope*signal + intercept`. Variance is in
sensor code²; slope is code²/code. These are exploratory fits, **not DNG
NoiseProfile values or automatic tuning constants**; clipping/censoring, binning
on measured intensity, residual nonuniformity and sensor quantization can bias
the estimate. Use many neutral pairs, independent repeats, and compare actual
raw code scales before interpreting fit parameters. The tool is not Arco's
robust production estimator nor a proof of Windows parity or better photos.

Tests (six ordinary, deterministic neutral cases):

```sh
python3 -m unittest discover -s tools/burst-lab -p 'test_*.py' -v
```

Tests cover exact centered variance, an analytical nonnegative fit, controlled
synthetic heteroscedastic independent noise on all four phases, insufficient
brightness range, clipping counts and a full CLI run with unchanged input files.
No APK, phone capture, Windows calibration material, or physical performance
claim is included. Integration into live JPEG/RAW processing remains a separate
step requiring a qualified same-handset A/B result.
