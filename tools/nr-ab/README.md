# Local stock NR JPEG A/B evaluator

Read-only comparison for matched-scene, same-handset JPEG experiments.
Uses the existing `tools/burst-reference/reference.py` for full-frame
encoded-luma, clipping and edge measurements. The separate
`tools/burst-lab/paired_noise.py` measures Bayer flat-pair statistics; it is
not reused for JPEG noise because finished JPEGs are not RAW sensor samples.

## Run locally

Dependencies: Python 3, Pillow, NumPy. Nothing is uploaded or written by the
tool; it reads the two explicitly supplied JPEGs and a small ROI JSON file
and prints numeric JSON to stdout. The documented CLI also disables
bytecode-cache writes before importing the in-repository helper. Input
errors use fixed messages without filenames. The tool does not print file
paths or image content. It does not choose winners or assign a photo-quality score.

```sh
python tools/nr-ab/compare.py baseline.jpg candidate.jpg --rois regions.json
cd tools/nr-ab && python -B -m unittest -v test_compare
```

Create `regions.json` with 1–16 manually inspected corresponding rectangles.
Coordinates are in **stored JPEG pixels, without applying EXIF rotation**.
Each pair must have equal width/height (8px minimum dimensions, 1MP maximum
per ROI); positions may differ to select the same measured scene region.
For example (replace illustrative coordinates with the actual chart):

```json
[
  {"role":"flat","a":[200,200,100,100],"b":[200,200,100,100]},
  {"role":"edge","a":[600,200,100,100],"b":[602,200,100,100]},
  {"role":"highlight","a":[200,600,100,100],"b":[200,600,100,100]},
  {"role":"color","a":[600,600,100,100],"b":[600,600,100,100]}
]
```

There is no automatic feature alignment, registration, resampling, warping
or orientation correction. Only explicit paired regions are compared.
The photos' stored EXIF orientation must match. Whole-frame statistics are
reported separately and may not be comparable if geometry/framing differs.
Use a stationary chart, fixed tripod/framing, or manually measured
corresponding fiducials. Do not compare different subject content.

## Measurements and limitations

- Whole-frame existing tool: mean encoded luminance, fraction of pixels
  with any RGB channel >=250, median spatial edge proxy.
- Every ROI: mean encoded luma, near-clip fraction, fraction with all RGB
  channels <=5.
- Flat: luma standard deviation, adjacent-luma difference RMS, and combined
  spread of R−luma/B−luma. Flat texture, gradients, JPEG processing and
  illumination changes can masquerade as noise; these are **not sensor noise**
  or a RAW noise profile.
- Edge: mean, RMS and 95th percentile of central-difference luma gradient.
  Blur can conserve mean gradient while reducing large gradients, and
  oversharpening/noise can increase RMS. This is not MTF or optical sharpness.
- Color: mean encoded R−luma/B−luma and chroma spread, not color accuracy
  or a calibrated color difference.
- Four limited numeric EXIF tags: ISO, exposure seconds, f-number, focal
  length in mm. Missing/invalid/conflicting top-level and EXIF-IFD values
  report null. They are reported metadata, not proof of actual applied
  sensor settings. No timestamps, serials, maker notes, GPS or free-text
  fields are emitted.

The metric outputs are individual observations, not a quality ranking.
Inspect the actual JPEGs visually, including color edges, text, halos,
shadow texture and moving subjects. The same saved JPEGs remain unchanged.

## Suggested owner A/B order

Build/sign/install the exact selected app source and ROM locally, keeping
the same phone, lens, scene, lighting, framing, resolution, stock NR mode,
output quality and all unrelated settings. Keep Windows parity path
separate. Start with all experimental flags off, then enable **one** option
at a time using its documented property; disable it again for the next
test. Alternate A/B capture order and repeat at least five matched pairs
for each scene to expose shot variation.

| Experiment | Same-scene focus |
| --- | --- |
| Motion cap `nr_motion_cap` | Fixed chart with controlled gentle motion; frame count, detail/noise tradeoff |
| Thermal cap `nr_thermal_cap` | Only naturally reported severe thermal status, do not deliberately heat phone; frame count and duration separately |
| Highlight gain-factor cap `nr_highlight_cap` | Dark interior with bright patch, near clipping versus shadow detail |
| Luma sharpen `nr_luma_sharpen` | Fine neutral text and color edges; edge proxies, false-color halos |
| Additive chroma `nr_chroma_additive` | Dark neutral and saturated patches; chroma spread, color-edge preservation |
| Temporal taper `nr_temporal_taper` | Static and gently moving subject; inspect double edges/ghosting and noise-detail tradeoff |

Optional `nr_exposure_trace` is a local metadata diagnostic, not an image
algorithm. Enable separately if the capture needs verified frame correspondence;
only complete exact timestamp matches emit a frame/ISO/exposure line.
Do not infer a matching burst exposure from missing metadata. Timing
measurements need actual capture/file-ready boundaries, not this JPEG tool.

Only after independent effects are characterized should a combined profile
be compared against the all-off stock baseline. This tool cannot qualify
the application APK, ROM, actual mount, optical parity or performance.
