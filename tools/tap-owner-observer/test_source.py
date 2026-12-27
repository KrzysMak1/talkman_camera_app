#!/usr/bin/env python3
"""Exact #41 production source binding and observer action boundary; no Android runtime."""
from pathlib import Path
root = Path(__file__).resolve().parents[2]
src = root / "app/src/main/java/net/sourceforge/opencamera"
test = root / "app/src/androidTest/java/net/sourceforge/opencamera"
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
