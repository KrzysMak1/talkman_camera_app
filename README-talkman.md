# Aparat Lumia (talkman_camera_app)

Camera app for the Microsoft Lumia 950 (talkman, RM-1104) running the
LineageOS 19.1 port. It is a fork of **Open Camera 1.56.2** by Mark Harman
(https://opencamera.org.uk, https://sourceforge.net/projects/opencamera/),
based on upstream commit `0dd4cbe` ("Update for release."). Upstream history is
preserved; the changes of this fork are in the commits on top of it.
This is not a Microsoft product and not an official Open Camera release.

- Package: `org.lineageos.lumiacamera`, version `1.56.2-lumia.43` (versionCode 9659)
- minSdk 24, targetSdk 36
- License: GNU GPL v3 or later (see `gpl-3.0.txt`, upstream `README`/licence files kept)

## What this fork changes

- **Lumia 950 native camera modes**: Camera1 HAL integration for the talkman
  driver: manual focus, ISO, white balance, EV, exposure limits, native
  autofocus (plus an optional diagnostic contrast scan), video limits,
  JPEG and RAW/DNG paths (Camera2) where the HAL supports them.
- **Windows-style AF/AWB integration**: Windows Camera-like autofocus and
  auto white balance behaviour, touch-focus areas, AF lock sound and focus indicator.
- **Windows Phone style UI** (`lumiaui` package): viewfinder, curved zoom slider,
  capture button, Pro dials, settings screens, timer, panorama guidance,
  video trimming, review and Living Image viewers.
- Rich Capture / ARC / Living Image / bracketing helpers, geotagging, EXIF fixes.
- A catalogue of Windows camera options (`app/src/main/assets/lumia_features.json`);
  unported options are shown as inactive.
- Polish and other string updates. See `README-LUMIA.md` (Polish) for the
  detailed development notes.

## Build

Requirements: JDK 17, Android SDK platform 36 and build-tools 36.0.0.

```
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk   # or sdk.dir in an untracked local.properties
./gradlew --no-daemon assembleRelease
```

Output: `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign it with
your own key (`apksigner`). The project contains no signing configuration or
keys. An APK signed with a different key cannot update an installation signed
with another key. The first build needs network access for dependencies.
Unit tests: `./gradlew testDebugUnitTest`.

## Device tree

The LineageOS device tree (`android_device_msft_talkman`) ships the built
APK as `apps/lumiacamera/AparatLumia.apk`.

## Windows-derived assets are not shipped

This repository and the APK contain no Microsoft assets. The Windows-style UI
uses Segoe UI / Segoe MDL2 / CamMDL2 fonts, `win_*.wav` sounds and two
`win_jit_*.png` icons, which are read at runtime from the ROM's vendor
partition:

- `/vendor/etc/lumiacamera/fonts/` (`segoeui.ttf`, `segoeuil.ttf`, `segoeuisl.ttf`,
  `seguisb.ttf`, `segoeuib.ttf`, `seguibl.ttf`, `segmdl2.ttf`, `CamMDL2.ttf`)
- `/vendor/etc/lumiacamera/sounds/` (`win_shutter.wav`, `win_shutterstart.wav`,
  `win_shutterstop.wav`, `win_videostart.wav`, `win_videostop.wav`, `win_aflock.wav`)
- `/vendor/etc/lumiacamera/icons/` (`win_jit_moments.png`, `win_jit_rich_capture.png`)

The files are provided by the device tree's `extract-all.sh`, which extracts
them from the user's own device image when the ROM is built. Nothing is
committed to this repository.

Every file is optional; a missing one never crashes the app:

- fonts fall back to system sans-serif faces, and the icon glyphs fall back to
  plain Unicode symbols;
- sounds fall back to the system camera sounds (`MediaActionSound`);
- icons fall back to upstream Open Camera drawables.

Upstream Open Camera assets keep their own licences
(`androidx_LICENSE-2.0.txt`, `google_material_design_icons_LICENSE-2.0.txt`).

## Credits

Open Camera: Mark Harman and contributors (GPLv3+). Fork changes: KrzysMak1.
