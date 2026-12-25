# Optional owner-only current HDR and still-face RAW identity review

Private repository `talkman-private`, branch `experiment/camera-parallel-current-review`, commit `233a0499d3fbc552dea77bec0f6bcb2e97f71a29`, directory `camera-parallel-review/` and `README.md`. Current App `7704910b1ce877212e7ea91e5f98e9f1461da748` source review: use the exact combined HDR+face patch or individually qualified routes; historical full App patch is not applicable.

Fourteen actual source/host tests passed (22800 bracket ISO, 32161 FnF, 229 HDR and 196 face neutral Java checks). Actual timestamp correspondence gates preserve existing app ownership, native fallback, renderer selection, current history/unzoom and defaults. No implementation in this public note, no Android build, camera/native worker or physical image-quality test.
