# Owner-local preview source and handset qualification

This is **test source and a checklist only**. No production app behavior,
Gradle configuration, SDK pin, signing, camera/HAL, RAW or Windows control
changes.

## Synthetic Android test

The existing AndroidJUnit4 runner can compile
`net.sourceforge.opencamera.LumiaHistogramHighCodeInstrumentedTest` with
the app's other instrumented tests. Use the existing owner-local reviewed
SDK/JDK workflow for a new immutable source checkout; do not broaden the
existing SDK helper's reviewed #29/#31/#35 pins to this candidate.
Neither the new test APK nor existing app is built, signed, installed or
run here.

The two ordinary generated ARGB fixtures exercise the actual Android Bitmap
and existing JavaImageProcessing + ComputeHistogram(TYPE_LUMINANCE) path
with one and four processing threads. Gray 249 is below the threshold,
gray 250 and white are high; fully saturated individual RGB channels are
not high luminance. Exactly 1% is non-warning; adding one high-code sample
uses the actual display helper and expected rounded label. The fixture
checks actual Bitmap generation changes on mutation but not reads, and
the application helper's separate logical epoch. It does **not** test
TextureView readback, sensor frames, preview timing or optical calibration.

## Owner same-device checks (separate from synthetic instrumentation)

Keep one handset, exact app+ROM build, constant scene/lighting and stock
rear Camera2 standard JPEG capture. Test only neutral scenes (paper chart,
lamp off, bright/dark regions); no private images are needed in this
checklist. Default all experimental flags off, record the baseline, then
enable one flag at a time and reopen the app as its prior feature notes
require. Restore flags after testing.

- **Coherent preview ISO/exposure:** compare the ordinary overlay and the
  optional coherent display; check camera close/reopen and photo/video
  switching do not show stale values. A Camera2 result is not proof of
  sensor exposure or Windows parity.
- **Manual seed:** stock Auto ISO, flash off, wait for preview, press the
  ordinary generic M button with the optional feature enabled. Confirm a
  fresh pair is applied together only on the explicit action; otherwise
  the unavailable toast leaves the preference unchanged. Re-enter Auto
  and repeat. Actual still exposure requires checking the output separately.
- **High-code histogram:** enable the optional cue and existing Luminance
  histogram. Compare a neutral scene with few bright preview pixels and
  one with more; cue only appears with a witnessed readback, and may be
  omitted if freshness cannot be established. Switch histogram type or
  camera/video mode and confirm the cue is removed; do not interpret it
  as RAW clipping or highlight recovery.
- **Tap ROI release:** optional stock still-photo AF/AE tap only, flash off,
  Auto ISO, no exposure/WB lock or face detection, continuous-picture AF.
  Compare an ordinary tap then idle with an ordinary tap followed by a
  new tap, shutter press, or physical half-press/volume focus. Confirm the
  optional release applies only to the eligible prior tap at the existing
  reset and is not applied while observed hardware keys are held. Record
  shutter responsiveness and focus recovery separately; no speed or
  optical benefit is presumed. Restore the default-off behavior.
- **Ordinary FPS listing:** observe that the optional menu retains plausible
  advertised targets and the default still exists; actual selected size/
  FPS, encoder support and frame cadence require separate recording tests.

Use the existing same-device Windows/Android comparison for any claim
of camera quality. These observations are not results until the owner
actually performs them.

Polski: test syntetyczny sprawdza istniejący histogram luminancji Androida,
nie matrycę aparatu. Lista kontroli właściciela rozdziela zachowanie podglądu,
przełączenie Auto→Manual, zwalnianie obszaru dotyku oraz rzeczywistą ostrość
i opóźnienie. Bez wykonania prób na tym samym telefonie nie deklarujemy
poprawy zdjęć ani szybkości.
