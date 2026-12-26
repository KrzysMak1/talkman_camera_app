# Optional rolling sequential stock NR JPEG decode

Independent GPL-3.0-or-later stock NR workload option inspired by public Arco's
[rolling/streaming burst merge](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/processing/MultiFrameProcessor.kt#L64).
Arco's RAW streaming pipeline is different; this experiment only opts into
Talkman's own existing dormant rolling sequential JPEG decode branch.

Explicit owner experiment (development build property support required):

```sh
adb shell setprop persist.debug.lumia.nr_sequential_decode 1
# Disable after comparing stock NR behaviour:
adb shell setprop persist.debug.lumia.nr_sequential_decode 0
```

The flag defaults off and is considered only for Talkman rear ordinary
Camera2 JPEG AVERAGE (stock NR), no extensions or capture intent, at least
two images. Stock four-frame SMP decoder prefetch remains unchanged when
off. The optional sequential route decodes first JPEG 0 and JPEG 1, then
one JPEG per existing merge, using unchanged `ImageUtils.loadBitmap` and
the same sample/density options, original image order and original
recycling/merge/save logic. On a null sequential decode, owned first
or intermediate average resources are cleaned up and saving state is
reset instead of dereferencing null. No new capture, exposure changes,
JPEG modification, buffer format conversion, RAW, Windows ARC or HAL.

The existing SMP loader shares BitmapFactory.Options within its parallel
worker group, whereas the existing single loader obtains fresh Options.
The new option avoids parallel prefetch for an explicit experiment,
not a blanket claim of a platform race or a measured heap benefit. Actual
Android decoding, memory, throughput, output pixels and photo save timing
must be tested separately. The sequential route may be slower. Existing
JPEG source files and capture order are untouched; no Android runtime or
optical quality claim.

Host scope/source-binding and independent Pillow ordinary JPEG order test:

```sh
python -B tools/tests/test_lumia_nr_decode.py
```

Synthetic Android instrumentation source (small JPEGs only), on the owner
development device with its local build/signing environment:

```sh
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=net.sourceforge.opencamera.LumiaNrDecodeInstrumentedTest
```

It generates four ordinary RGB JPEGs in memory at two small dimensions,
then compares actual Android `ImageUtils.loadBitmaps` and sequential
`ImageUtils.loadBitmap` at sample 1/2 for dimensions, density, config,
mutability, all decoded pixels and unchanged source digests. It is not a
full NR merge test and was not compiled or executed here. Use matched
stock NR scenes and separate preview-return/file-ready measurements on
the actual Lumia to determine whether enabling this option is useful.
