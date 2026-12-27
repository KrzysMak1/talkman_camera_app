# Optional owner-only isolated capture timing observations

This adds one stage to the existing optional `RE16_SHOT_TIME` diagnostics, not
a capture feature or benchmark automation. The existing app timing flag is
obtained from its existing Windows feature query; the helper does not enable
it or change any setting. No new photo/media reads, request, update, error
return, storage operation or camera operation is introduced. If the owner’s
existing qualified configuration does not emit these marks, the observation
cannot be made.

The existing `press`, `request` and `jpeg_native` marks respectively occur at
entry to the app shutter operation, immediately before the ordinary Camera2
capture submission, and at entry to the app JPEG callback. They are not
physical button, exposure-start or image-availability timestamps.

The existing `shutter_ready` mark is the app phase normal, preview-started
state and acceptance by the next-photo queue check. It does **not** show
when the first recovered preview frame is displayed or when AF/AE converges.
It may precede the save event. The existing legacy `file_ready` mark is
not used by this tool: its success predicate is not the direct provider
update result and appears after the save exception handlers.

The new `scoped_publish_update_return` mark describes one normal JPEG
request row update on Talkman: rear non-extension Camera2, one standard
JPEG in this request, not a capture intent, not RAW-only, and not the
background ARC replacement path. It occurs inside the existing Android 10+
scoped MediaStore path immediately after its existing `IS_PENDING=0`
update returns exactly one row. These request-local gates do **not** prove
stock capture or the absence of companion processing. Synchronous ARC
processing can occur in the non-background path; separate RAW+JPEG companion
requests and Living Image processing may also accompany the JPEG. The
marker alone cannot establish that the overall capture excludes them.
The update arguments, number of operations, storage result handling,
actual save/capture behavior and legacy marker are not changed. The new
mark does not prove metadata is fully correct, observer/gallery visibility,
later processing, final ARC replacement, or durable file bytes (there is no
new fsync or readback).
The two endpoint marks use the existing `System.nanoTime()/1000` app clock.

## Deliberate owner comparison

Use only a matching separately qualified owner build on the same handset.
Keep the existing optional timing diagnostics and ordinary stock rear
Camera2 JPEG standard mode, scoped MediaStore, no synchronous or background
ARC, no RAW/RAW+JPEG companion, no Living Image, no intent, no rich/FnF, no
timer/burst/repeat, no face or person or private content, no location/metadata
additions, neutral non-person target, stable lighting and settings. The owner
must independently establish these stock/isolation conditions; the marker
and numeric tool do not establish or change them. The owner chooses and initiates **one** ordinary
manual shutter action; no automated capture is performed by this tool.
Start with an idle app and empty pending capture/save queues. Do not
initiate another shutter action until the two endpoints and activity
settle; any overlapping capture, missing mark, repeated mark, timeout,
different app process/session, or uncertainty about scope makes this
observation inconclusive. Explicitly repeat in a separate isolated session
for the comparison; keep all other settings unchanged.

Existing marks have no shared capture ID, so do **not** join overlapping
shots or infer their identity from the timestamps. Only if the owner has
independently observed one isolated matching set of all five marks in
their local diagnostics, manually transcribe the five numeric microsecond
values from that set. No full logs, images, paths, metadata or upload is
needed. The helper is an offline arithmetic tool; it does not open files,
read logs, run adb, change a property/preference, launch the camera, inject
a shutter request, save or inspect media. Example (synthetic numbers only):

```sh
python -B tools/capture-latency/measure.py --isolated-one-shot \
  --press-us 1000 --request-us 1500 --jpeg-native-us 3200 \
  --shutter-ready-us 5200 --scoped-publish-update-return-us 7000
```

The two named endpoint intervals are separate app observations, not actual
first-visible-preview and durable-file latency. The owner may compare those
two intervals between separately matched ordinary sessions, but should not
report them as optical performance or physical write timings. The required
isolation flag is an owner assertion; it cannot independently correlate marks.

## Repeated isolated A/B observations

For a descriptive comparison, preselect the same neutral target, handset,
lighting, ordinary stock scope and repeat count for A and B. The owner
independently establishes the no synchronous/background ARC, no RAW/RAW+JPEG,
no Living Image and other stock conditions above. **Each** included shot
must be one independently isolated, matching five-mark set in one session,
with no overlap or uncertain identity. The five input fields for a shot are
exactly the existing `press request jpeg_native shutter_ready
scoped_publish_update_return` microsecond values, in that order. Never join
marks from different shots or rely on their absolute clock origins.

Use the numeric-only `aggregate.py` helper to enter each qualifying set,
and separately report every attempted shot that was inconclusive
(missing/repeated mark, overlap, scope/process uncertainty, timeout, etc.).
It does not read logs, files, media, invoke a device, perform capture,
change settings or upload anything; the owner manually transcribes values.
The explicit `--confirm-owner-isolation` flag is the owner's assertion,
not proof of shot identity or conditions. Example with synthetic numbers:

```sh
python -B tools/capture-latency/aggregate.py --confirm-owner-isolation \
  --control-inconclusive 1 --candidate-inconclusive 0 \
  --control-shot 1000 1100 1300 1800 2200 \
  --control-shot 3000 3100 3300 3800 4300 \
  --candidate-shot 5000 5100 5300 5650 6000 \
  --candidate-shot 7000 7100 7300 7700 8000
```

The helper computes each shot's two separate press-relative endpoint
intervals via the existing `measure.intervals` arithmetic. It summarizes
included, inconclusive and attempted counts per condition, nearest-rank
p50 (rank ceil(0.50*n), not interpolation) and p95 (rank ceil(0.95*n)).
For fewer than 20 included samples p95 is explicitly null, not an
extrapolated percentile; report enough ordinary isolated attempts in
both conditions if tail comparison matters. If a group has no qualifying
shots, its endpoints are null. Candidate-minus-control values are
differences of the independent descriptive percentiles, not paired-shot
differences or statistical significance; unequal included counts remain
visible. Inconclusive attempts are never counted as zero latency or
silently discarded. A reported difference does not establish a hardware,
optical, first-visible-preview or durable-file timing improvement.

Host-only verification in the matching reviewed source checkout:
`cd tools/capture-latency && python -B -m unittest -v test_measure test_aggregate`.
These tests verify ordinary numerical intervals (including either endpoint
ordering), count-aware p50/p95 summaries, CLI output and exact source-stage bindings; no Android SDK,
instrumentation, installation or handset execution is implied.
