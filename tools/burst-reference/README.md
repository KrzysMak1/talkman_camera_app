# Same-capture burst reference lab (read-only)

An independent GPL-3.0-or-later offline experiment inspired by Arco's reference
selection. Arco's public
[MultiFrameProcessor.kt](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/processing/MultiFrameProcessor.kt#L199)
selects the sharpest of its first held normal-exposure RAW frames and uses
per-frame exposure information for highlight frames. This lab uses finished
JPEGs instead; it does not implement or copy Arco's RAW pipeline, shader,
calibration or exposure control.

Use only frames from the **same static scene, capture session, framing, mode,
exposure and intended orientation**. For stock Open Camera NR, explicitly save
base images using the existing option, then provide the first two or three
frames in capture order. The first is the current pipeline's reference.

```sh
python -m pip install numpy pillow
python tools/burst-reference/reference.py first.jpg second.jpg third.jpg
cd tools/burst-reference && python -B -m unittest -v test_reference
```

The JSON reports frame indices (zero-based), dimensions, mean encoded
luminance, full-resolution near-clipping fraction (any RGB channel >=250),
median edge proxy, count of improved spatial tiles and a suggested reference
index. No image, embedded metadata, filename or new output file is emitted.
Nothing is changed in the source files, application or capture route.

The edge proxy uses a reduced grayscale image, slight smoothing and the mean
two-direction central difference magnitude in 16 tiles. A later frame can be
suggested only after a distributed edge increase (>=10 tiles), materially
higher median edge proxy and limited brightness/near-clipping change. This
conservative heuristic is not calibrated for Lumia, does not verify scene
alignment, does not establish true RAW saturation, noise, MTF, exposure,
optical sharpness, motion or overall photo quality. Inspect the same scene
visually; a different framing, exposure, JPEG sharpening or noise can fool it.
Geometry/orientation mismatch is not comparable; flat or tied scenes retain
the first frame. The tool does not read or emit extended EXIF except to check
orientation. Inputs are explicitly named local JPEGs, 2–3 only, at most
32MiB encoded and 40MP each. It decodes one image at a time.

## Integration is deliberately not enabled

At Talkman camera app #18 `fcba49ae9245c2861258a8fd086c88b91643b44f`,
stock `ImageSaver.saveImageNow(AVERAGE)` decodes the first two JPEGs, passes
their original order to `HDRProcessor.processAvg`, then calls `updateAvg`
for later frames. `HDRProcessor.AvgData` retains the first original bitmap
and alignment reference; the final save still supplies the first captured
JPEG as source metadata. A live reference change therefore needs verified
per-frame identity/metadata propagation, ownership/recycling, merge
alignment and device evidence. A highlight exposure change additionally
needs measured per-frame applied exposure and a proper merge. This offline
probe changes neither. Windows ARC/PureView/HAL and stock defaults are
untouched.
