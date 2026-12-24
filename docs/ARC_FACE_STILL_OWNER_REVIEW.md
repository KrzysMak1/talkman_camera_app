# Optional owner-only still-frame and FnF camera app review

Follow-up to app PR #2. The review patches are in the owner's private repository, not in this public PR.

- Repository: `KrzysMak1/talkman-private`
- Branch: `experiment/lineage-camera-app-still-review`
- Commit: `bd64968f941f5018db70e6eed5f3a23f4751bf33`
- Instructions: `camera-app-owner-review/README.md`
- Fresh exact App #2 base `61020c17404cedca87c82deade165eb0b0ffc662`: use only `camera-app-owner-review/arc-face-fnf-combined.patch`.
- On the exact earlier still-only tree, use only `camera-app-owner-review/fnf-pair-delta.patch`. Do not apply both routes.

Review scope: ensure current still-frame metadata is associated with its RAW image and avoid inappropriate multi-frame composition. Three still-face and four FnF source/host tests passed, including 582 and 32,161 Java checks, respectively. Exact patch forward/inverse trees passed. This public note contains no implementation. No APK, ROM, actual renderer or handset test was run and no feature was enabled. The full donor FnF tracker/worker remains unqualified; both LineageOS versions still require the appropriate actual renderer and handset tests.
