# Experimental ARC zoom interpolation

Default off: `persist.debug.lumia.arc_zoom_bicubic=1` selects a separate
quality experiment for the ordinary rear single-still software ARC zoom path.
It is not a Windows 10 Mobile parity feature and is not enabled by fast2.

Arco inspiration: giannoccarol/cityman-camera, GPL-3.0, commit
[637ad02d](https://github.com/giannoccarol/cityman-camera/tree/637ad02da924ca9db0d8c4f3204ebff7f4361ea3),
`processing/Shaders.kt` UPSCALE and `processing/MultiFrameProcessor.kt` zoom.
This implementation is independent standard separable Catmull-Rom with local
per-pass central-pair envelope clipping; the donor clips to global RGB range.
No RAW calibration, HAL, capture association, crop, output dimensions,
metadata, rotation, JPEG quality or hardware JPEG selection changes.

The gate excludes paired captures, ZSL, unknown/non-OFF flash evidence, cropped-input and
service-scaler experiments (including retries), and verify2. It requires the
actual rear 5344x3744 packet, positive exact RAW/result timestamp match,
known request AE_ON and FLASH_MODE_OFF plus observed READY or UNAVAILABLE
flash state (not missing, FIRED or PARTIAL), even in-frame crop, zoom at least
1.5, true
1.25–2.5x upscale on both axes with aspect agreement within 0.5%, and at most
8 Mi output pixels. Software input must decode as opaque sRGB ARGB_8888 on
API 26+. Ineligible cases retain the existing bilinear path; a candidate
allocation or ordinary processing exception releases its partial output and
uses that original path. Existing outer original-JPEG fallback remains.
Four cached horizontal rows, row input/output and axis indices/fractions use
at most roughly 0.5 MiB of primitive array storage plus the same one output
bitmap allocation as scaling previously required. Unknown request/state leaves the experiment off; this narrow gate may not
activate on a particular HAL until handset evidence confirms actual fields.
No measured memory or
latency claim: CPU work increases and the experimental mode may be slower.

Host checks use deterministic synthetic images only: flat colors, channel
independence, center-sampled ramps, edge envelope, and several analytic
signals compared with rounded bilinear. Results depend on the signal, so
no image-quality improvement is claimed for a real Lumia. Android
instrumentation is compiled in SDK QA but not run there. Owner acceptance
requires same-handset fixed-scene zoom A/B (default vs experimental,
matched exposure and JPEG dimensions), fine text/slanted edges, flat
color/noise, halos/ringing, save latency and peak memory. Keep the Windows
baseline and hardware JPEG path unchanged. #55 performance-only work is
compatible in source with this design but is not a dependency; test their
actual combined tree before integration.
