# Talkman owner-only tap release observation

This is an optional Android instrumentation **request-builder observation**, not an autofocus/AE or optical acceptance test. It adds no production code or settings. Without the explicit `lumiaTapObserver` argument it skips before touching app state.

## Owner-controlled A/B

Only use a deliberately prepared, disposable session on the same Talkman handset, with a matching owner-built and separately qualified app/test APK from the reviewed source. The existing SDK-helper pin must be reviewed and updated separately before it qualifies a new tree; this document is not a ready install/run/signing recipe.

Select only `net.sourceforge.opencamera.LumiaTapOwnerObserverInstrumentedTest#observeOwnerTapBuilderRelease` in the matching AndroidJUnitRunner session. Use `lumiaTapObserver=off` for the control and `lumiaTapObserver=on` for the candidate. Independently arrange the corresponding existing optional tap-release property before constructing the fresh app Preview. The test only checks the existing app boolean getter and never changes the property. ON means the getter returned true; OFF means effective false, including its false fallback on property-read failure, not proof that the literal property was successfully read or explicitly set to 0. If the literal property matters to the A/B record, the owner must record it separately using their established owner-side method before each session. Open/resume the camera yourself during the deliberately started instrumentation session. The test never opens or closes the Activity itself. The standard instrumentation runner may finish activities or terminate the app/test process at session end; do not rely on an existing app session surviving.

Prepare stock logical rear Camera2 JPEG-only standard photo (not RAW/HEIF, ARC/Windows UI, rich or FnF), continuous-picture focus, auto ISO, flash OFF, no AE/AWB lock, no face detection, no touch-to-capture or double-tap-to-capture. Disable audio/other remote capture triggers before the run. Use the same neutral high-contrast non-person target, phone position, lighting and settings each time. Do not press a shutter/key, record video, switch modes, or capture/save photos. The owner exclusively performs a single ordinary manual focus tap after the test logs READY, then leaves the controls alone. There is no automated tap or capture. The WAIT/READY/PASS messages carry no coordinates, images, exposure values, or identifying media metadata.

The observer waits up to 45 seconds for a stable eligible owner-foreground preview, requires one explicit AF count increment, temporary AUTO and both AF/AE areas, a fresh successful focus completion, then stable continuous-picture state with no areas (ON) or retained areas (OFF). A changed controller/scope, capture count, missing evidence, unsupported mode, missed sample, deadline or missing foreground activity is not a pass. In particular, if the standard runner cannot observe the manually foregrounded app, stop and treat the result as inconclusive rather than changing the observer to launch it.

PASS witnesses only the app's sampled request-builder and UI region state under the observed ordinary session. It does not show HAL application, actual focus or AE accuracy, optical quality, captured output, exact callback latency, or an end-to-end hardware speedup. The timestamps are used for bounded observation/stability, not a timing benchmark. Repeat independently for the second mode with a fresh matching disposable app session.

## Host-only decision test

From the reviewed source checkout, use an existing suitable JDK:

```sh
out=$(mktemp -d)
javac -d "$out" app/src/androidTest/java/net/sourceforge/opencamera/LumiaTapObservation.java tools/tap-owner-observer/TapObservationPositive.java
java -cp "$out" net.sourceforge.opencamera.TapObservationPositive
python -B tools/tap-owner-observer/test_source.py
```

The Python source binding is pinned to the exact production files in App #41; a future production change calls for a fresh source review. No Android instrumentation, APK build, install or device run is implied by these host checks.
