# Optional ordinary video FPS menu evidence

Independent GPL-3.0-or-later app experiment inspired by the public Arco
[CameraCaps.kt at 637ad02d](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/CameraCaps.kt#L126-L157).
Arco checks recorder sizes, advertised AE ranges and reported minimum duration;
this app uses its own stricter menu policy, not Arco recording configuration.

The existing Talkman ordinary list constructs a range from the global
lowest AE endpoint to each recorder size's duration-derived maximum; neither
that interval nor a zero duration is evidence that a specific target is listed.
With optional `persist.debug.lumia.strict_video_fps_listing=1` (sampled only
on opening a controller), the normal existing menu candidate is retained only
when a real AE range ends at that target and at least one existing ordinary
recorder size matches the Camera2 stream map with a positive minimum frame
duration at most the target period rounded up to integer ns. A variable AE
range can still run below the listed target. Missing metadata is unqualified,
not a hardware failure.

Scope: Talkman rear logical normal Camera2, stock non-Windows, no rich/FnF,
no constrained-high-speed support and no time-lapse or slow motion. The existing
default preference is still independently prepended by PreferenceSubVideo.
Default-off and all out-of-scope listing paths are unchanged. Existing
resolution menus, stored preferences, session configuration, actual Camera2
requests, sensor timing and recorder/encoder settings are unchanged. The listing
qualifies a target for at least one ordinary recorder size, **not all size/FPS
pairs**, an encoder guarantee or measured capture cadence. Existing settings
resolution list may reflect the FPS at the time the screen opened; actual
selected size and resulting frame cadence require local device verification.

Polski: opcjonalny filtr listy FPS ogranicza wybór do wartości, dla których
aparat zgłasza odpowiedni zakres AE i minimalny czas klatki przynajmniej
jednego zwykłego rozmiaru nagrania. Nie zmienia ustawień zapisu ani faktycznego
czasu klatki, nie gwarantuje działania każdej kombinacji rozdzielczości i FPS.
Tryb domyślny i tryby szybkiego nagrania pozostają bez zmian.

Host only: `python -B tools/tests/test_lumia_video_fps_listing.py`.
No Android SDK, APK, device, recording or user-image execution.
