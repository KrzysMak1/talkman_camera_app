# Optional request-key-backed Auto → Manual exposure seed

Independent GPL-3.0-or-later stock camera UI feature inspired by public Arco
[CameraCaps.kt](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/CameraCaps.kt#L23)
manual sensor capability and
[CameraController.kt](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/CameraController.kt#L1285)
manual exposure planning from the current auto exposure. This independent
experiment does not copy Arco's exposure planning or change hardware values.

Existing stock generic M button when switching Auto → Manual tries to
preserve ISO and shutter from independently cached fields (or uses ISO800
if missing). Optional strict seed uses the current #31 coherent preview
pair and actual advertised capability/ranges instead of guessing.

Explicit owner experiment (development build property support required):

```sh
adb shell setprop persist.debug.lumia.manual_preview_seed 1
# Reopen camera, select stock rear photo Auto ISO, flash off,
# wait for preview then explicitly press the ordinary exposure panel M button.
adb shell setprop persist.debug.lumia.manual_preview_seed 0
# Reopen camera to restore the stock behavior.
```

The flag defaults off, sampled per controller, and is independent from
`coherent_preview_exposure` (display). Either flag can enable the same
bounded current-session immutable preview pair collector, but only the
display flag enables the existing coherent overlay. This action is scoped
to Talkman rear ordinary normal Camera2 photo, flash off, no video,
extension session, rich/FnF or Windows ARC, and only the user pressing
the **generic Manual ISO button while Auto ISO is selected**. Other ISO
buttons, automatic mode, existing manual-to-manual changes, capture
requests and Windows/custom controls remain unchanged.

Before the existing UI commits either preference, verify:

- actual current camera/session, same-generation fresh positive paired ISO
  and exposure (receipt freshness ≤750ms; no sensor-to-boot clock comparison);
  the separate manual-seed snapshot is eligible only when its originating
  preview request explicitly contains AE_MODE_ON and FLASH_MODE_OFF,
  the same total result reports AE_MODE_ON, and current camera settings
  still have automatic ISO. Newer unqualified
  preview results clear seed eligibility without suppressing the ordinary
  coherent exposure display; current automatic state is checked again
  immediately before the existing action;
- advertised MANUAL_SENSOR capability and AE_MODE_OFF;
- available request keys CONTROL_AE_MODE, SENSOR_SENSITIVITY,
  SENSOR_EXPOSURE_TIME, SENSOR_FRAME_DURATION and FLASH_MODE, corresponding
  to actual existing Camera2Settings manual request writes;
- positive valid advertised ISO/shutter ranges containing the exact pair
  (no guessed defaults or clamping);
- the same current photo controller, generation and freshness immediately
  before the existing preference transaction.

When unqualified, the explicit M action shows a localized unavailable toast
and restores the existing panel without changing either preference. When
qualified, it stores the exact pair together through the existing
SharedPreferences editor/apply and updateForSettings path. The current
ordinary user photo/video switch reopens the camera; #31 session generation
and current controller checks avoid seeding across an old camera session.

No new hardware control APIs, sensor timings, RAW or Windows HAL code.
Advertised capabilities and reported Camera2 metadata do not prove that the
hardware actually honors a manual request. On-device testing is needed
for the resulting exposure, and the stock user controls may still apply
their own existing capture behavior. No claim of brighter images,
correct exposure or Windows parity improvement.

Host pure Java capability/range checks and actual source binding:

```sh
python -B tools/tests/test_lumia_manual_seed.py
```

No Android SDK/APK/device execution or user photos here.
