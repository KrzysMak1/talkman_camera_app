# Optional stock NR thermal workload cap

Original GPL-3.0-or-later experiment inspired by public Arco's
[thermal-aware burst plan](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/CameraController.kt#L1641).
On Talkman it is restricted to the existing normal rear stock JPEG NR Low
Light dark-scene 15-frame path; active RAW, video, manual exposure,
flash/torch, extensions, Windows ARC/rich/FnF, non-Talkman and ordinary
8-frame NR are not changed. The previous optional motion cap remains intact.

On a development build where the existing property mechanism permits setting it:

```sh
adb shell setprop persist.debug.lumia.nr_thermal_cap 1
# Disable after comparing stock NR behaviour:
adb shell setprop persist.debug.lumia.nr_thermal_cap 0
```

With the explicit flag enabled, a best-effort system thermal status sample
is obtained before the local capture lock using
[PowerManager.getCurrentThermalStatus](https://developer.android.com/reference/android/os/PowerManager#getCurrentThermalStatus())
(API 29+). The complete stock NR scope is rechecked and the sample must be
at most one second old. Only documented status 3–6 may reduce the planned
frame count to no more than the existing ordinary dark-scene 8. The flag
defaults off, older Android, missing status, service exception and unknown
codes retain the original plan; there is no sensor monitoring thread or
thermal setting override. The platform's own thermal and shutdown policies
are unchanged. This may trade away some multi-frame noise reduction, and
Lumia's legacy thermal reporting may not provide meaningful status.

Host planner/source binding test:

```sh
python -B tools/tests/test_lumia_nr_thermal.py
```

For handset verification, use actual naturally occurring system status and
matched ordinary stock NR scenes/settings, never deliberately heat the
handset. Existing capture plan and the new log `stock NR thermal status=...`
can establish the frame budget change, while actual JPEG detail, noise,
capture duration and thermal status must be compared separately. This
source-level experiment establishes neither thermal mitigation nor latency,
quality or hardware operation; no Android runtime or physical test here.
