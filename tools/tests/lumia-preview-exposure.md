# Optional coherent stock preview ISO/exposure overlay

Independent GPL-3.0-or-later display-only experiment inspired by public Arco
[CameraController.kt preview ISO/exposure tracking](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/CameraController.kt#L1349).
Talkman's existing ISO overlay reads independently cached fields; this
experiment adds a separate immutable pair using the same actual total
Camera2 preview result.

Explicit development owner experiment (existing property support required):

```sh
adb shell setprop persist.debug.lumia.coherent_preview_exposure 1
# Reopen camera to apply; enable existing ISO display preference if needed.
adb shell setprop persist.debug.lumia.coherent_preview_exposure 0
# Reopen camera to restore the stock display.
```

The flag defaults off and is sampled per controller. It only applies to
Talkman rear ID 0, normal non-video Camera2 session with Windows ARC off,
and the existing ISO info overlay preference. The UI also explicitly
excludes video preview before recording begins. The independent snapshot
requires the actual current capture session, untagged preview request
targeting the real preview surface, a newer result frame number, positive
increasing sensor timestamp, positive sensitivity/exposure, and valid
monotonic callback receipt time sampled at total-result callback entry,
before trace/logging and locking. The sensor timestamp is identity/order
evidence only, never compared with the receipt clock. No values are inferred
or fabricated.

The current session generation clears on close, reconfigure and failed
preview start. The overlay checks freshness within 750 ms of receipt,
clears a missing/invalid snapshot rather than displaying stale individual
fields, and immediately refreshes a displayed pair from a different
generation/controller or after expiry. The UI holds only a weak controller
reference, clears display state when the camera or ISO display disappears
or video mode is entered, and requires a newly received pair after each
new still-display interval. Same-result AE searching state is
used for the existing auto-ISO scanning color convention. Its elapsed red
timer is reset on coherent display clear/start, missing or expired pair and
controller/session generation changes; old display time cannot carry into
a new sample interval. Ordinary
500 ms info text refresh remains for fresh same-session values; the
legacy independent-field UI path is unchanged with flag off or in
Windows/video/nonqualifying scope.

The actual cached exposure variables, AE/AF requests, capture settings,
firmware/HAL, RAW, Windows handling and image save paths are not changed.
No claim of optical accuracy or applied exposure beyond the Camera2
reported metadata; actual preview timing/handset acceptance remains
unverified.

Host source test compiles the immutable snapshot helper and checks finite
ordinary pairs, timing boundaries and actual session/preview/UI binding:

```sh
python -B tools/tests/test_lumia_preview_exposure.py
```

No Android SDK/APK/device execution or user photos here.
