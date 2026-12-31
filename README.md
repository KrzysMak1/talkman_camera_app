# Aparat Lumia — camera app for the Lumia 950 LineageOS port

Camera app for the Microsoft Lumia 950 (`talkman`, RM-1104) running the unofficial
**LineageOS 19.1 (Android 12L)** port. It brings back the look and behaviour of the
Windows 10 Mobile camera on top of the Lumia's own camera stack.

It is a fork of **[Open Camera](https://opencamera.org.uk) 1.56.2** by Mark Harman
(https://sourceforge.net/projects/opencamera/). The fork starts at upstream commit `0dd4cbe`
("Update for release."); the full upstream history is kept and our changes are the commits on top.
This is not a Microsoft product and not an official Open Camera release. Branch: **`talkman`**.

> **Work in progress.** State of this page: 31 December 2026. The app is made for one phone and one
> ROM. Build 9677, with the viewfinder, photo viewer, settings and icon redrawn after the Windows app, runs on
> one RM-1104 since 31 December 2026. Build 9678 adds a faster save path that is off by default; it is
> **not tested on a phone yet**. Rear photo quality is not checked yet.

**Quick links:** [features](#what-this-fork-changes) · [status](#status) · [switches](#switches-for-testing) ·
[build](#build) · [ROM](https://github.com/KrzysMak1/android_device_msft_talkman)

| | |
|---|---|
| Package | `org.lineageos.lumiacamera` |
| Version | `1.56.2-lumia.58-re16-x11` (versionCode 9678) |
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

## Status

| Part | State |
|---|---|
| Photos with both cameras, RAW/DNG, 1080p video | works on the phone |
| Rich Capture (ARC) | works; about 7 s from the shutter to the saved file with the ROM's `arcworker` switch |
| Continuous and touch autofocus | works; the quality depends on the ROM's autofocus switches |
| Shutter pressed while the camera is still focusing | known bug: a blurred photo, or no photo until the app is closed. A fix is in the code, see below; it is on the phone, but this case was not tried |
| Flash | simple on / off; the Windows three-LED photo flash gives no light yet (kernel side) |
| ZSL and "fast photo" | in the code, off by default, not tested on a phone |
| Options marked inactive in the settings | not ported yet |

**The shutter fix.** A photo that waits for focus is no longer lost when something cancels the focusing.
This part is always on. Waiting for a running focus scan, up to 3 seconds, is a separate switch and
off by default (`persist.debug.lumia.shutterwait`). It is not checked against Windows. Burst
photos can still get stuck if the camera session is lost at the same moment.

## LineageOS 19.1 and 24

The app is meant to behave the same on LineageOS 19.1 (Android 12L) and on a LineageOS 24
(Android 17) port of the ROM. **Nothing on 24 has been tried on a phone yet.**

19.1 has a native Camera1/HAL1 path (`Camera.openLegacy`, added by a ROM patch). Android 17 has no
HAL1. When `openLegacy` is missing or fails, the app uses Camera2, even if Camera1 is stored in the
settings (the stored choice is not changed). The options that only the HAL1 path applied are then
applied through Camera2. On 19.1 with a working HAL1 this stays off; to try the Camera2 versions
there, set `persist.debug.lumia.c2_controls` to `1`.

| Area | 19.1 | 24 |
|---|---|---|
| AE and AWB lock, zoom option, "unity" RGB gains, resolution from Lumia options | HAL1 | Camera2; same values |
| ISO, shutter, Kelvin, focus with the non-Windows interface | HAL1 (Windows interface: also Camera2) | Camera2 |
| Kelvin | needs `persist.camera.talkman.windowsawb=1` | the same |
| Metering mode (spot, centre) | HAL1 | **not available**: HAL3 cannot select the algorithm; shown as unavailable |
| Manual focus 0–100 % (100 = infinity) | driver lens scale | linear in diopters; the positions may not match |
| Shutter priority with automatic ISO | driver chooses ISO | ISO 800 is used |
| Manual ISO in video (Windows interface) | HAL1 applies it | video stays on automatic ISO |
| Zoom steps | driver table | the app's Camera2 table |
| Contrast focus diagnostic, `cur-*` readbacks | HAL1 | not available |
| Camera key with the app closed or the screen off | ROM patch | ROM key handler; timing differs (see the device repository) |
| Rich Capture (ARC) | ROM service `talkman-icarosd` | the same service; without it the ordinary picture is saved and the log says `ARC_SERVICE_MISSING` |

With Camera2, manual ISO limits automatic flash, and exposure compensation does nothing while
exposure is manual. For Android 15 and newer the app keeps its controls above the system bars.

## Switches for testing

Most users do not need them. They are system properties, set with `adb shell setprop <name> 1`; close and
reopen the camera afterwards.

| Property | Purpose |
|---|---|
| `persist.debug.lumia.shutterwait` | wait for a running focus scan before the photo |
| `persist.debug.lumia.af_wait` | allow a longer focus time before the photo |
| `persist.debug.lumia.winmodes_stream` | separate viewfinder and photo sessions for the native Windows sensor modes; needs the matching ROM setting |
| `persist.debug.lumia.flash_trace` | extra flash logs |
| `persist.debug.lumia.c2_controls` | apply the HAL1-only options through Camera2 also where HAL1 works (see above) |

Image quality switches belong to the ROM and are listed in the
[device repository](https://github.com/KrzysMak1/android_device_msft_talkman#camera-switches).

## Where things are

All paths are under `app/src/main/java/net/sourceforge/opencamera/`.

| Path | Content |
|---|---|
| `LumiaCameraApi.java` | choice between Camera1 and Camera2, and the value conversions |
| `cameracontroller/CameraController2.java` | Camera2 control: focus, flash, sessions, ZSL |
| `preview/Preview.java` | viewfinder and the shutter sequence |
| `LumiaWindowsArc.java` | link to the Rich Capture service of the ROM |
| `lumiaui/` | the Windows Phone style interface |
| `LumiaLivingImage.java`, `LumiaLivingViewerActivity.java` | Living Images |
| `ImageSaver.java`, `LumiaExifIso.java`, `LumiaGeotag.java` | saving and EXIF |

Unit tests are in `app/src/test/`: `./gradlew testDebugUnitTest`.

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

> **Own key:** the ROM recognises the camera app by its certificate
> (`sepolicy/mac_permissions.xml` in the device repository). An app signed with another key is treated
> as an ordinary app and cannot use Rich Capture when SELinux is enforcing. Put your own certificate there
> if you build the app yourself.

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
