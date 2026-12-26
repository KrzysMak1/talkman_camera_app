#!/usr/bin/env python3
"""Exact #41 production source binding and observer action boundary; no Android runtime."""
from pathlib import Path
import hashlib
root = Path(__file__).resolve().parents[2]
src = root / "app/src/main/java/net/sourceforge/opencamera"
test = root / "app/src/androidTest/java/net/sourceforge/opencamera"
def blob(p):
    data = p.read_bytes()
    return hashlib.sha1(f"blob {len(data)}\0".encode()+data).hexdigest()
pins = {
    root/"app/build.gradle": "e88ead2dc9eac3cc32fef5123bcaec03343d0234",
    src/"preview/Preview.java":"57544ca5f1f422671f3235e1d5346c26145ce3b3",
    src/"MainActivity.java":"76dc1bf07f94949e423e567196739f4c5d930883",
    src/"cameracontroller/CameraController2.java":"655af231e6dabd589324e544787982b05f9e9332",
    src/"MyApplicationInterface.java":"032d3da3fbcda53bc5006618f5350b5190eb88fa",
    src/"LumiaWindowsArc.java":"da7572f495018daf6be2e9e2d488cb04232d4988",
    src/"PreferenceKeys.java":"58caa6b3fa8216b0dda2f3a79fc65f5a6a087e3b",
}
for path, expected in pins.items():
    assert blob(path)==expected, f"production source pin mismatch {path.name}"
p=(src/"preview/Preview.java").read_text()
a=(src/"MyApplicationInterface.java").read_text()
c=(src/"cameracontroller/CameraController2.java").read_text()
g=(root/"app/build.gradle").read_text()
o=(test/"LumiaTapOwnerObserverInstrumentedTest.java").read_text()
d=(test/"LumiaTapObservation.java").read_text()
assert 'testInstrumentationRunner "androidx.test.runner.AndroidJUnitRunner"' in g
assert 'androidx.test:runner:1.7.0' in g
assert 'getFocusCompleteTime()' in p and 'return focus_complete_time;' in p
assert 'count_cameraAutoFocus++' in p and 'public volatile int count_cameraTakePicture;' in p
assert 'tapReleaseGate.consume(tapReleaseToken, camera_controller)' in p
assert 'reset_continuous_focus_handler.postDelayed(reset_continuous_focus_runnable, 3000)' in p
assert 'clearFocusAreas();\n                        continuousFocusReset();' in p
assert 'camera_controller.clearFocusAndMetering();' in p
assert 'return value.equals("single");' in a and 'return value.equals("double");' in a
assert 'previewBuilder.get(CaptureRequest.CONTROL_AF_REGIONS)' in c
assert 'previewBuilder.get(CaptureRequest.CONTROL_AE_REGIONS)' in c
assert 'ActivityLifecycleMonitorRegistry.getInstance()' in o and 'getActivitiesInStage(Stage.RESUMED)' in o
assert 'Assume.assumeTrue("explicit owner tap observation only",arg!=null)' in o
assert o.index('Assume.assumeTrue') < o.index('boundedSample(expected)',o.index('@Test'))
assert 'getTouchCapturePref()' in o and 'getDoubleTapCapturePref()' in o
assert 'getFocusCompleteTime()' in o and 'SystemClock.elapsedRealtime()' in o
assert 'count_cameraTakePicture' in o and 'getFocusAreas()' in o and 'getMeteringAreas()' in o
assert 'done.await(MAIN_SAMPLE_TIMEOUT_MS,TimeUnit.MILLISECONDS)' in o
for prohibited in ('startActivity(', 'startActivitySync(', 'ActivityScenario.launch(', '.finish(', 'sendPointerSync(',
                   'sendKeySync(', 'dispatchKeyEvent(', 'clickView(', '.edit(', '.apply(', '.commit(',
                   'takePicture(', 'takePhoto(', 'captureImage(', 'getBitmap(', 'getFacesDetected(',
                   'getFocusPos(', 'getLocations(', 'SystemProperties.set(', 'new File('):
    assert prohibited not in o, f"unexpected observer action {prohibited}"
assert 's.photoCount!=baseline.photoCount' in d and 'baseline.sameOwner(s)' in d
assert 's.focusComplete!=baseline.focusComplete' in d and 'WAIT_STABLE' in d
print("PASS exact #41 source pins and read-only owner observer bindings")
