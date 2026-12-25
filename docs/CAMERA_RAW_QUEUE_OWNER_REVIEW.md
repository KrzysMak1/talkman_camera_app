# Owner-only RAW queue review

A reviewed source candidate and regression test are available in the owner's private camera review branch at `camera-parallel-review/round10/README.md` (commit `ac83dce803c4fd53b5ba69b4220aa4aa79c02ef0`). This PR contains a note only, not the owner-only implementation or test.

The review covers cleanup of queued RAW images which were not handed to the app. It preserves the existing capture and result matching paths. The selected host/source app suite passed 31 checks; this does not establish an Android build, a signed APK, camera operation or optical parity. Apply the private delta only on the exact documented source tree; use the existing owner build and signing checks.
