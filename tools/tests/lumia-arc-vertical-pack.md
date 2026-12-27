# Optional ARC software JPEG full-width vertical crop read

Default off. This is a separate debug experiment for Talkman ordinary ARC
single-image software JPEG only, with existing app fast mode `2`.
It is not a camera mode, new codec, change to JPEG quality or new renderer.
Existing hardware JPEG selection, service outputs, HDR/FnF, 4:3 horizontal
crop, front camera, non-aligned windows, EXIF logic and default behavior
stay unchanged. It uses no extra camera frame, permission, or sharing.

For the existing 5344×3744 rear NV12 buffer, the ordinary 16:9 vertical
window 5344×3008 (top 368) uses full-width contiguous rows in each plane.
The candidate reads just those Y and UV ranges into a private tightly
packed buffer, uses the existing UV swap and the same YuvImage quality 95
and existing decode/scale path if necessary. The source row stride, samples,
coded dimensions and target size are unchanged. Strict 16-aligned fully
in-bounds geometry required; otherwise the ordinary full read remains.
An optional-path exception falls back to the existing full read/encoder.

For that exact window the full input allocation/read is 30,011,904 B;
packed input is 24,112,128 B (5,899,776 B fewer, about 19.66%). This is a
source/sample result, not a measured handset speed, heap peak or optical
quality improvement. The contiguous reads may use a different number
of system calls; actual savings and encoder output require owner proof.

## Owner qualification (not performed here)

- Use a matching independently SDK-qualified app and separately compiled
  test source. `LumiaArcVerticalCropInstrumentedTest` compares actual
  Android `YuvImage.compressToJpeg` output bytes for two ordinary synthetic
  positive full-width crops, no camera or media. It has not been run.
- Before enabling the packed mode for use, the owner may use the existing
  `persist.camera.talkman.arcfast=verify2` comparison and independently set
  `persist.debug.lumia.arc_pack_vertical=1` in their ordinary permitted
  debug configuration. Keep ordinary rear 16:9 ARC, neutral non-person
  scene and matching software JPEG path (hardware JPEG is unchanged).
  Existing `ARC_APP_VERIFY` must report `same=true`; `ARC_APP_STAGE` must
  show `pread_crop` and no packed fallback. The existing verify2 branch
  compares full final encoded bytes and returns the baseline on mismatch.
  A different mode, no observation, or any mismatch is inconclusive; do
  not switch to fast2 packed mode on that basis. Restore properties after
  separately isolated tests. No raw photos or full logs need be shared.
- Timing/quality claims require owner same-device A/B; this is not a test
  of Windows optical parity. Record counts of qualified same-byte
  comparisons and inconclusive trials, not metadata values or pictures.

Host source tests: `python3 -B tools/tests/test_lumia_arc_vertical_pack.py`.
They execute the actual pure pack helper, the existing actual UV swap
source and ordinary neutral NV12 buffers, checking every selected byte
and the exact read spans, including legal successful partial reads.
No Android runtime or handset timing is established by that host test.
