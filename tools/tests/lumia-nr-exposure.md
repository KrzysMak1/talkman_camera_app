# Optional stock NR applied-exposure trace

Original GPL-3.0-or-later local diagnostic inspired by the public Arco
[per-frame applied exposure accounting](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/CameraController.kt#L1944).
The existing stock NR JPEG merge references the first input frame. Before
evaluating alternate reference selection or exposure-aware merging, this
trace measures whether the actual frame exposure metadata can be associated
with each JPEG; it does not change exposure or choose a reference.

Explicit owner test, default off (development build property support required):

```sh
adb shell setprop persist.debug.lumia.nr_exposure_trace 1
# Take an ordinary rear stock NR JPEG photo, then inspect locally:
adb logcat -d -s CameraController2:I | grep 'stock NR applied exposure'
adb shell setprop persist.debug.lumia.nr_exposure_trace 0
```

The trace runs only for ordinary rear Talkman Camera2 stock NR JPEG normal
per-image callback burst, 2–15 frames, flash off, no manual ISO/video/RAW,
extensions, rich capture, FnF or Windows ARC. Bounded numeric state only,
attached to the actual camera session, reader, two capture request identities
and returned burst sequence ID. JPEG image timestamps and total-result
sensor timestamps must match exactly, with positive ISO and exposure, one
distinct entry per frame on each side. Both callback orders work; new pending
burst, close, abort, failed submission or matching capture failure discard
the trace. Stale callbacks cannot complete a different trace through
timestamp guessing or accepting nearest results.

A single successful local log reports frame count and verified
`index:iso:exposureNs` in JPEG arrival order, with no image content, file
paths, timestamps, location, user identifiers or uploads. No line means
unqualified/incomplete, not equal exposure or a camera failure. This does
not prove driver-level integration, optical quality, captured pixel
brightness or sensor timing correctness. Existing request lists, callbacks,
image ownership/save flow, all camera controls and default behavior remain
unchanged.

Run the neutral Java source pairing harness and source binding checks:

```sh
python -B tools/tests/test_lumia_nr_exposure.py
```

No Android runtime, handset, photo data, or actual capture was accessed.
