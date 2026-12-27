# Owner-local exact camera app build and source-level SDK verification

This helper qualifies nine exact reviewed application source pins.
The default remains **App #29**; select App #31 explicitly to include its
optional coherent preview ISO/exposure overlay, or App #35 for its integrated
optional manual exposure seed and ordinary FPS menu qualification, or App #40
for the integrated high-code cue, tap ROI lifecycle and new neutral Android
histogram instrumentation source, or App #42 for the optional owner-only
read-only tap AF/AE observation test source, or App #45 for its integrated
normal JPEG provider-return timing diagnostic and stock NR row-cache optimization,
or App #47 for its additional identity-gated stock NR first-pair input cache sharing,
or App #49 for its final stock NR median horizontal sample reuse, or App #52
for its bounded optional Living/Rich JPEG XMP assembly and owner timing A/B tooling.
The labels are fixed choices,
not arbitrary branches or Git refs.

| `--source` | Immutable commit | Exact tree |
| --- | --- | --- |
| `29` (default) | `319fa456826a41c37afc700ee06048d3a3a181f2` | `f89461efd19d8005dcccfc84a4e8509fcdc3b899` |
| `31` | `db0fd4c1b48dd172741682bf8444e998c58b62c7` | `bc96bd46be2e6e746dc134d11f4167501390d0fd` |
| `35` | `ffd88f6a4518d0f88ef60d1af414c45545de53b8` | `87c6141d45154a054eea9c183376d84c2bf3ced1` |
| `40` | `bc7aa8b9f5311cec2a056cacd5b0ba4e38294554` | `baf1c0711a3be04aa718f2598c16805ef4883300` |
| `42` | `67fc26d5bd71bef60f54887a1d4a32c07722bb8d` | `f672b76bb277a695079942090822c427bbea6eb3` |
| `45` | `0050be77a6c1f99fc7cdd04d0e1561687d011438` | `063c34dd287495b06de610e8a2111946acbf6f79` |
| `47` | `f4359e10572236d95fd41d7c999d458d402641a3` | `0bb6e1626b9dd0687af23a12f202512d62cada42` |
| `49` | `32d54aed240965ede4e2bb101608b0ee0257d967` | `89f625186523eb747d53d1427cc3a2fd1b8fbc40` |
| `52` | `3eafac5bb51240c4ec9fb8d02eff2b595cd52b08` | `c1b2757606c6ea2f6922390850b27bdaf9e47486` |

All nine reviewed pins have identical manifest, SDK/Gradle configuration and
wrapper bytes:
- Application ID `org.lineageos.lumiacamera`, manifest versionCode 9674,
  minSdk 24, compileSdk/targetSdk 36.
- Existing Gradle Wrapper 8.13, AGP 8.13.2, JDK 17 toolchain (automatic JDK
  download disabled in existing settings).

Current README requests platform 36/build-tools 36.0.0; the module has no
`buildToolsVersion` override. The official
[AGP 8.13 compatibility table](https://developer.android.com/build/releases/agp-8-13-0-release-notes)
specifies default build-tools 35.0.0. Install both existing SDK packages
35.0.0 (Gradle default) and 36.0.0 (artifact inspection), plus platform 36,
using the owner's existing trusted SDK installation. The script checks
local package metadata and uses 36.0.0 aapt2/apksigner for read-only inspection;
it does not alter the project's Gradle configuration or claim actual
resolved tools before a successful build.

## Linux owner procedure

Keep the helper in the newer tools checkout and use a separate clean
detached checkout of the exact source pin (the helper itself is not part
of #29; use this updated helper for any listed checkout). From the repository with
the selected commit available:

```sh
git worktree add --detach /your/path/talkman-camera-app29 319fa456826a41c37afc700ee06048d3a3a181f2
export JAVA_HOME=/your/path/jdk17
export ANDROID_HOME=/your/path/android-sdk
# Reuse your trusted Gradle dependency cache if already populated.
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app29
```

For the optional App #31 source, explicitly select its immutable pin:

```sh
git worktree add --detach /your/path/talkman-camera-app31 db0fd4c1b48dd172741682bf8444e998c58b62c7
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app31 --source 31
```

For the combined App #35 source, select its exact immutable pin:

```sh
git worktree add --detach /your/path/talkman-camera-app35 ffd88f6a4518d0f88ef60d1af414c45545de53b8
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app35 --source 35
```

For App #40 and its new neutral Android instrumentation source, explicitly
select the exact immutable pin with this newer helper:

```sh
git worktree add --detach /your/path/talkman-camera-app40 bc7aa8b9f5311cec2a056cacd5b0ba4e38294554
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app40 --source 40
```

The owner checklist in #40 was written before this exact pin was added.
Use the separate newer helper as shown; do not edit the source checkout or
change its previous helper to bypass any check. This does not qualify a
later aggregate or arbitrary branch.

For App #42 and its optional owner-only tap observer test source, explicitly
select the exact immutable pin with this newer helper:

```sh
git worktree add --detach /your/path/talkman-camera-app42 67fc26d5bd71bef60f54887a1d4a32c07722bb8d
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app42 --source 42
```

The App #42 source checkout retains its earlier helper; use this reviewed
separate helper rather than editing the source checkout or bypassing any check.

For App #45 (including its preceding #44 timing diagnostic), explicitly
select the exact immutable pin with this newer helper:

```sh
git worktree add --detach /your/path/talkman-camera-app45 0050be77a6c1f99fc7cdd04d0e1561687d011438
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app45 --source 45
```

As with earlier pins, use the separate newer helper; the exact #45 source
checkout itself retains the previous helper. Do not edit that checkout
or bypass any source/SDK/task-plan check.

For App #47 (including the #45 row-cache and #44 timing changes and the
additional first-pair seed cache change), explicitly select its exact
immutable pin with this newer helper:

```sh
git worktree add --detach /your/path/talkman-camera-app47 f4359e10572236d95fd41d7c999d458d402641a3
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app47 --source 47
```

As with other pins, use this separate newer helper; the exact #47 source
checkout retains its previous helper. Do not edit that checkout or bypass
any source/SDK/task-plan check.

For App #49, integrating the three reviewed stock NR changes (#45, #47,
#49), the #44 timing diagnostic and prior optional owner test source,
explicitly select the exact immutable pin with this newer helper:

```sh
git worktree add --detach /your/path/talkman-camera-app49 32d54aed240965ede4e2bb101608b0ee0257d967
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app49 --source 49
```

As with other pins, use this separate newer helper; the exact #49 source
checkout retains its previous helper. Do not edit that checkout or bypass
any source/SDK/task-plan check.

For App #52 (including the existing #51 owner A/B timing tool and the
bounded optional Living/Rich XMP assembly), explicitly select its exact
immutable pin with this newer helper:

```sh
git worktree add --detach /your/path/talkman-camera-app52 3eafac5bb51240c4ec9fb8d02eff2b595cd52b08
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app52 --source 52
```

As with other pins, use this separate newer helper; the exact #52 checkout
retains its previous helper. Do not edit that checkout or bypass checks.

The default is **check-only**: exact HEAD/tree, clean worktree, tracked
build config/wrapper bytes, no skip-worktree/assume-unchanged entries,
SDK package presence/version, JDK17. It never invokes Gradle, signs or
installs anything. Use the clean worktree without a local.properties SDK
override; this helper selects the explicit environment SDK. If
ANDROID_SDK_ROOT is also set, it must agree. The selected pin is reported in
JSON and checked again before the dry run, after it, and after the actual
build; no arbitrary commit selection or source fallback.

When ready for a real local compile, explicitly add `--build`:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app29 --build
```

For App #31, keep its explicit selection in the build command:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app31 --source 31 --build
```

For App #35, keep its explicit selection as well:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app35 --source 35 --build
```

For App #40, keep its explicit selection as well:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app40 --source 40 --build
```

For App #42, keep its explicit selection as well:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app42 --source 42 --build
```

On #42 the existing compile-only Android test task includes
`LumiaTapOwnerObserverInstrumentedTest`. This helper does not package a debug
or Android test APK, start instrumentation, change a property/preference,
launch the camera, inject taps, capture or install anything. A successful
compile-only check is not execution or hardware evidence. The owner-only
manual observation session remains separate and follows the exact App #42
[`tools/tap-owner-observer/README.md`](../tap-owner-observer/README.md):
explicit test selection and argument, manually foregrounded eligible preview,
one owner tap and a disposable session (the standard runner may finish the
app/test process). OFF observes the effective app getter, not proof the
literal property was read. If the owner cannot establish the separate
qualified test workflow, do not report the observation as passed.

For App #45, keep its explicit selection as well:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app45 --source 45 --build
```

This qualifies an owner-requested production compile and unsigned release
artifact plus the existing compile-only Android test sources, not a signed
installable update or test APK. The row-cache neutral in-memory host evidence
([test notes](../nr-rowcache/README.md)) compares stock computation float and
ARGB outputs and modeled copy counts; it does not qualify Android Bitmap,
JPEG codec output, measured latency or handset performance. The preceding
provider-return timing diagnostic ([test notes](../capture-latency/README.md))
is a scoped normal JPEG row-update observation, not durable file bytes or
displayed-preview recovery. Any owner instrumentation/manual observation
requires a separately qualified owner workflow; no instrumentation is run
by this helper and no real timing/quality result is inferred.

For App #47, keep its explicit selection as well:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app47 --source 47 --build
```

Both stock NR changes in #47 (including #45) have neutral in-memory host
computation evidence ([row-cache and seed test notes](../nr-rowcache/README.md)):
identical tested float/ARGB output, modeled redundant copy counts, and a
separate modeled dedicated first-pair input cache estimate. These are not
measured Android heap/latency, JPEG codec equality or optical results. The
#44 diagnostic remains provider row-update return, not physical preview or
durable-file completion. A successful owner-requested production compile
qualifies only the unsigned artifact and existing compile-only test sources;
any separately qualified instrumentation/manual owner session remains
outside this helper.

For App #49, keep its explicit selection as well:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app49 --source 49 --build
```

All three stock NR changes now have neutral in-memory host computation
evidence ([row-cache, seed and median test notes](../nr-rowcache/README.md)):
identical tested float/ARGB outputs, modeled redundant copy counts, a
separate modeled dedicated first-pair input cache estimate, and modeled
median sample initializations. These are not measured Android heap/latency,
JPEG codec equality or optical results. The #44 diagnostic remains provider
row-update return, not physical preview or durable-file completion. The
owner-requested production compile still qualifies only the unsigned
artifact and compile-only test sources; deliberate instrumentation/manual
owner observation requires a separately qualified workflow. This helper
does not extend any runtime or signing permissions.

For App #52, keep its explicit selection as well:

```sh
python /your/path/helper-checkout/tools/sdk-qualify/qualify.py --repo /your/path/talkman-camera-app52 --source 52 --build
```

The optional metadata assembly has neutral valid-JPEG host byte-equivalence
and a modeled avoided output copy ([test notes](../opc-metadata-copy/README.md));
it does not enable Living/Rich modes or change stock rendering and is not
measured Android latency. The owner-only numeric A/B timing tool
([test notes](../capture-latency/README.md)) summarizes isolated manually
entered app stages, not physical preview or durable-file completion.
Existing NR host/model qualification limits and separate owner instrumentation
requirements remain unchanged. No runtime, signing or installation permission
is added.

The existing compile-only Android test task includes
`LumiaHistogramHighCodeInstrumentedTest` on #40; instrumentation execution
remains the separate owner-local workflow.

Gradle runs the existing pinned wrapper with no daemon, forced task rerun
and no build cache. The expected release APK must be absent before the
dry-run and still absent immediately afterwards; the helper never deletes
an existing output. Use a fresh checkout if an old APK exists. A dry-run
task plan must list the required tasks, including actual `:app:packageRelease`,
and must not include any signing-related task (including any task name
containing `Signing`), connected/device or debug APK packaging tasks.
No signing-metadata exception is presumed safe for this exact AGP version.
If the local AGP task graph cannot compile tests without such tasks, the
helper stops instead of bypassing or changing signing. The planned tasks:

- `:app:compileDebugJavaWithJavac`
- `:app:compileDebugAndroidTestJavaWithJavac` (includes the new synthetic
  Android YuvImage, decode and NR pipeline tests; compile only)
- `:app:testDebugUnitTest`
- `:app:assembleRelease` (existing unsigned release configuration)

Dependency resolution uses Gradle offline mode by default. The wrapper
bootstrap can still fetch its pinned official distribution if not cached;
do not interpret Gradle offline mode as a network sandbox. To resolve
missing official dependencies deliberately, add `--online` along with
`--build`. Use a trusted local Gradle/JDK/SDK environment without custom
init scripts or signing injection. The helper does not download alternate
tools, install SDK packages, request credentials or change source.

On successful actual tasks, require a newly created ordinary non-symlink APK
and verify the expected
`app/build/outputs/apk/release/app-release-unsigned.apk`: ZIP CRC/entries,
absence of conventional v1 signature files and APK signing block,
aapt2 package/version/SDK, signature verification must **not** pass,
and SHA-256/size. It does not print certificates, read or create user
keystores, sign, build a debug APK, deploy, invoke adb or run a device test.
The unsigned APK is **not a deployable signed update**. These checks do
not independently authenticate dependencies or prove app/ROM execution;
the owner's existing signing and installation workflow remains separate.

After a successful compile, the previously documented native
`LumiaYuvStripInstrumentedTest`, `LumiaNrDecodeInstrumentedTest` and
`LumiaNrPipelineInstrumentedTest` can be executed in the owner's separate
Android test workflow. They were not compiled or run in the current cloud
environment (no SDK/Gradle/device).

Host-only neutral qualification fixtures:

```sh
cd tools/sdk-qualify && python -B -m unittest -v test_qualify
```

These exercise actual local git source checks against a temporary ordinary
fixture, explicit immutable pin selection/default, mock-isolated check-only CLI
routing for every pin, and source recheck ordering,
JDK version parsing, Gradle command/dry-run planning, and unsigned
ZIP/badging logic on ordinary synthetic archives. They do not execute
Gradle, an Android compiler, APK packaging, signer, or any device action.
