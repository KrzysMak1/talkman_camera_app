# Optional stock tap ROI release at the existing CAF reset

Independent GPL-3.0-or-later source experiment. Public donor
[Arco CameraController.kt at 637ad02d](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/CameraController.kt#L448-L528)
temporarily retains a tap point and releases AF/AE areas after a timeout.
The target already returns AF to continuous mode three seconds after its
manual autofocus callback but retains the tap ROI unless explicitly cleared.
This change reuses that existing timer and existing clearFocusAreas action,
not Arco's timer or hardware request code.

Owner opt-in: set `persist.debug.lumia.tap_roi_release=1` before reopening
the application; default off. Scope: Talkman rear logical normal Camera2,
stock UI and pipeline (no Windows ARC/UI, rich/FnF), standard JPEG-only
photo preview, flash off, automatic ISO and continuous-picture UI AF,
no exposure/WB lock, face detection, extension, capture or recording.
No metering-only or failed AF path qualifies. The existing Camera2 method
must report AF area support; this is not proof of actual HAL acceptance.

Only a successful explicit single tap that set an AF area can supply a
token to its own existing AF callback. The existing manual AF callback
path for hardware half-press and volume keys carries no token. The existing
Activity dispatch observes focus/shutter-capable physical, volume and media
key-down/up before view or handler suppression: a down disarms any previous
tap and prevents a new tap token while observed held keys remain down.
Ordinary direct handlers observe the same events idempotently; no key
return values, delays or behavior are changed. A missing key-up keeps the
optional gate conservatively disarmed until the release is observed; no
physical key state is inferred for events not delivered to this Activity.
A fresh tap
replaces an older token; cancellation, clear, close, pause, mode change,
shutter press and existing CAF-reset cancellation invalidate it. At the
existing delayed reset it must be the same runnable, token and current
controller, successful AF, current scope and temporary AUTO mode. It is
consumed once, then existing clearFocusAreas and CAF reset are called.
No new timer, new request type, parameter value, flash/sensor/RAW/HAL control
or default behavior. Expiry reuses the existing clearFocusAreas path,
which submits its ordinary preview repeating request; there is no new
programmed shutter wait or retry. Optional expiry can be skipped if
scope/state changes; shutter latency effects are untested. This is source-only; actual focus retention,
metering recovery, responsiveness and image quality need same-handset testing.

Polski: opcjonalny powrót ze wskazanego dotykiem obszaru AF/AE do normalnego
CAF po dotychczasowym opóźnieniu, tylko dla potwierdzonego zwykłego zdjęcia
JPEG. Nie dotyczy przycisku fizycznego ani trybu Windows i nie zmienia
domyślnych ustawień. Brak pomiaru poprawy ostrości na telefonie.

Host only: compile the two Java files below in a temporary directory, run
the neutral token test and source checks.

```sh
javac -d /tmp/tap-release-test app/src/main/java/net/sourceforge/opencamera/preview/LumiaTapRelease.java tools/tap-release/TapReleasePositive.java
java -cp /tmp/tap-release-test net.sourceforge.opencamera.preview.TapReleasePositive
python -B tools/tap-release/test_source.py
```
