# Aparat Lumia — camera app for the Lumia 950 LineageOS port

Camera app for the Microsoft Lumia 950 (`talkman`, RM-1104) running the unofficial
**LineageOS 19.1 (Android 12L)** port. It brings back the look and behaviour of the
Windows 10 Mobile camera on top of the Lumia's own camera stack.

It is a fork of **[Open Camera](https://opencamera.org.uk) 1.56.2** by Mark Harman
(https://sourceforge.net/projects/opencamera/). The fork starts at upstream commit `0dd4cbe`
("Update for release."); the full upstream history is kept and our changes are the commits on top.
This is not a Microsoft product and not an official Open Camera release. Branch: **`talkman`**.

> **Work in progress.** The current build (1.56.2-lumia.43) reads the Windows fonts, sounds and
> icons from the ROM instead of carrying them (see below). This version is **not yet tested on a
> phone**; the previous build with the same features was used on one RM-1104.

| | |
|---|---|
| Package | `org.lineageos.lumiacamera` |
| Version | `1.56.2-lumia.52-re16-w12` (versionCode 9668) |
| Android | minSdk 24, targetSdk 36; made for the talkman ROM, other phones are not supported |
| Licence | GNU GPL v3 or later ([gpl-3.0.txt](gpl-3.0.txt)) |

## What this fork changes

- **Lumia 950 camera control**: manual focus, ISO, white balance, exposure compensation and
  limits, native autofocus (with an optional diagnostic contrast scan), video limits, JPEG and
  RAW/DNG where the camera HAL supports them.
- **Windows-style autofocus and white balance**: touch-focus areas, AF lock sound and focus
  indicator, working with the Windows-derived AF/AWB pipeline of the ROM.
- **Windows Phone style interface** (`lumiaui` package): viewfinder, curved zoom slider, capture
  button, Pro dials, settings screens, timer, panorama guidance, video trimming, review and Living
  Image viewers.
- Rich Capture / ARC / Living Image / bracketing helpers, geotagging and EXIF fixes.
- Optional ZSL for Windows ARC stills and optional "fast photo" (skips refocusing when AF and AE
  are already stable). Both are off by default and ZSL needs support from the ROM.
- ROM-controlled speed-ups, off by default: saving the native photo first and replacing it with the
  processed one in the background, and shot timing logs.
- A catalogue of the Windows camera options (`app/src/main/assets/lumia_features.json`); options
  that are not ported yet are shown as inactive.
- Polish translation updates. Older development notes (Polish, 18.1 era):
  [README-LUMIA.md](README-LUMIA.md).

## Windows assets are not in this repository

The Windows look uses the Segoe UI, Segoe MDL2 and CamMDL2 fonts, six `win_*.wav` sounds and two
`win_jit_*.png` icons. They belong to Microsoft, so neither this repository nor the APK contains
them. The app reads them at run time from the ROM:

| Folder on the phone | Files |
|---|---|
| `/vendor/etc/lumiacamera/fonts/` | `segoeui.ttf`, `segoeuil.ttf`, `segoeuisl.ttf`, `seguisb.ttf`, `segoeuib.ttf`, `seguibl.ttf`, `segmdl2.ttf`, `CamMDL2.ttf` |
| `/vendor/etc/lumiacamera/sounds/` | `win_shutter.wav`, `win_shutterstart.wav`, `win_shutterstop.wav`, `win_videostart.wav`, `win_videostop.wav`, `win_aflock.wav` |
| `/vendor/etc/lumiacamera/icons/` | `win_jit_moments.png`, `win_jit_rich_capture.png` |

When you build the ROM, the device tree's `extract-all.sh` copies them from **your own** phone's
Windows image (see
[docs/EXTRACT.md](https://github.com/KrzysMak1/android_device_msft_talkman/blob/lineage-19.1/docs/EXTRACT.md)).

Every file is optional. If one is missing, the app keeps working:

- fonts fall back to the system sans-serif faces, and the icon glyphs to plain Unicode symbols;
- sounds fall back to the system camera sounds;
- icons fall back to the Open Camera drawables.

## Build

You need JDK 17 and the Android SDK (platform 36, build-tools 36.0.0).

```
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
./gradlew assembleRelease
```

The result is `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign it with your own key
(`apksigner`); the project contains no signing configuration or keys. Android only installs an
update signed with the same key as the installed app. The first build downloads the Gradle
dependencies.

The device tree ships the built app as `apps/lumiacamera/AparatLumia.apk`
([android_device_msft_talkman](https://github.com/KrzysMak1/android_device_msft_talkman), branch
`lineage-19.1`).

## Related repositories

| Repository | Role |
|---|---|
| [android_device_msft_talkman](https://github.com/KrzysMak1/android_device_msft_talkman) | Device tree, build and install guides, [CREDITS.md](https://github.com/KrzysMak1/android_device_msft_talkman/blob/lineage-19.1/CREDITS.md) |
| [android_kernel_mmo_msm8994](https://github.com/KrzysMak1/android_kernel_mmo_msm8994) | Kernel |
| [talkman-port-notes](https://github.com/KrzysMak1/talkman-port-notes) | Research notes, including the camera reverse-engineering rounds |

## Credits and licence

Open Camera: Mark Harman and contributors, GPL v3 or later. Lumia changes: KrzysMak1, also GPL v3
or later (new files carry an SPDX header). Upstream assets keep their own licences
(`androidx_LICENSE-2.0.txt`, `google_material_design_icons_LICENSE-2.0.txt`).
