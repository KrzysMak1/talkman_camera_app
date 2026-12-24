# Optional owner-only still-frame, FnF and bracket ISO camera app review

Follow-up to app PR #2. The review patches are in the owner's private repository, not in this public PR.

- Repository: `KrzysMak1/talkman-private`
- Branch: `experiment/lineage-camera-app-still-review`
- Commit: `c8292ce76c930e8f6671cb0d2831cf85e8901a84`
- Instructions: `camera-app-owner-review/README.md`
- Fresh exact App #2 base `61020c17404cedca87c82deade165eb0b0ffc662`: use only `camera-app-owner-review/arc-face-fnf-iso-combined.patch`.
- On the exact earlier still+FnF tree, use only `camera-app-owner-review/bracket-iso-delta.patch`. Do not apply both routes.

Review scope: ensure current still-frame metadata is associated with its RAW image, avoid inappropriate multi-frame composition, and keep invalid sensitivity from replacing ordinary bracket fallback. Eleven source/host tests passed, including 582 still-face, 32161 FnF, and 22800 bracket ISO Java checks. Exact patch forward/inverse trees passed. This public note contains no implementation. No APK, ROM, actual renderer or handset test was run and no feature was enabled. The full donor FnF tracker/worker remains unqualified; both LineageOS versions still require appropriate actual renderer and handset tests.
