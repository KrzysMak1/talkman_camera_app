# Optional owner-only still-frame camera app review

Follow-up to app PR #2. The review patch is in the owner's private repository, not in this public PR.

- Repository: `KrzysMak1/talkman-private`
- Branch: `experiment/lineage-camera-app-still-review`
- Commit: `27cc00162bf1d7895ac2ece25f706513d91600df`
- Files: `camera-app-owner-review/README.md` and `camera-app-owner-review/arc-face-still.patch`
- Intended base: app PR #2 at `61020c17404cedca87c82deade165eb0b0ffc662`.

Review scope: ensure current still-frame metadata is associated with its RAW image and avoid stale face hints. Three source/host tests passed, including 582 pure Java checks. Exact patch forward/inverse tree checks passed. This public note contains no implementation. No APK, ROM, actual renderer or handset test was run; no feature was enabled. Apply the review patch privately only on the stated app base. Both 19.1 and 24 still require the appropriate actual renderer and handset tests.
