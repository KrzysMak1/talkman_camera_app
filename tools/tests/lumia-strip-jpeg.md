# Dormant baseline JPEG strip planner/assembler

Inspired by Lorenzo Giannoccaro and contributors' GPL-3.0-or-later [Arco
ParallelJpeg](https://github.com/giannoccarol/cityman-camera/blob/main/app/src/main/java/org/cityman/camera/processing/ParallelJpeg.kt)
(public source blob `ea57a882c7f57fd0a2b433fc88ff38646e18dd90`). The implementation
here is independent. No Android/Windows camera calibration or protected
camera source is copied. The ordinary JPEG restart marker syntax is used to
join independently encoded complete strips whose DC predictors start fresh.

## What the actual code accepts

`LumiaStripJpeg.planHeights(width,height,desired)` plans equal full MCU-row
strips (16 pixel rows); only the last may end part-way through an MCU row.
The restart interval is the number of MCUs in an ordinary full strip and
must fit in 16 bits. `join(strips,width,height)` verifies actual encoded strip
dimensions and format: baseline 8-bit, three ordered components, exact Y 2×2
and chroma 1×1 sampling, one complete interleaved sequential scan. It accepts
only fixed JFIF APP0 (or no APP0), no other metadata, no existing DRI or restart
markers, no unknown markers, and no trailing data. Actual DQT/DHT declarations
are parsed; all selected tables must exist. Full header bytes must be identical
in every strip except for the SOF height, including DQT/DHT, declared component
IDs/sampling/quant tables, and SOS table selections.

For each strip the actual canonical Huffman codes and entropy bytes are checked:
exact geometry-derived MCU count, six expected baseline blocks per MCU, baseline
DC/AC symbol consumption, byte stuffing and complete all-one end padding. Only
then does the assembler copy the first header, change its height, add DRI,
join exact entropy spans with cyclic RST0..RST7 markers, and finish with one
EOI. It returns a wholly new byte array or null, never partial external output;
inputs are not changed. The future caller must own immutable strip byte arrays
throughout verification/assembly. The initial limits are 2..16 strips, 40M
pixels and 32 MiB sum of encoded inputs. This is a narrow baseline JPEG helper,
not a general JPEG decoder, quality enhancer or Android encoder.

## Why it is not wired into the app yet

Exact owner App #16 (`89aba7e80e249941bfdbb676e8e6ec8367a3b422`) still has its
existing `LumiaWindowsArc.java` (`da7572f495018daf6be2e9e2d488cb04232d4988`)
software fallback: `jpegFor` calls one `YuvImage.compressToJpeg(win,95,encoded)`
and checks its success. The hardware JPEG path and existing fallback do not
change. There are **no callers** of this helper, no default/property/UI changes
and no extra threads. Host JPEG encoders are not Android's actual NV21 encoder.
Before a live opt-in, qualify actual `YuvImage` source/crop coordinates, luma/UV
stride and chroma alignment, actual per-strip dimensions and tables, safe
independent encoder workers (no mutable shared Rect/encoder assumptions),
worker count/memory/cancellation and a complete decoded output on the device.
Compute each crop against the original source, not a repeatedly adjusted
rectangle, and verify success from each `compressToJpeg` call. Only select a
complete qualified joined JPEG, otherwise use the exact existing one-shot
software fallback without partial output or changing its EXIF path. The scaled
JPEG path and hardware encoder require separate evaluation. Measure both actual
JPEG-stage latency and shutter-to-file latency under repeatable conditions;
there is no current speed or image-quality claim.

## Host evidence

`python3 tools/tests/test_lumia_strip_jpeg.py` compiles the actual Java helper
(Java compiler/runtime required). The standard JDK ImageIO encoder/decoder
produces and decodes actual ordinary neutral grayscale/color JPEGs at quality 86
and 95, including widths not divisible by an MCU, non-full final strips and
11 strips (restart marker wrap). A second optional test uses independently
produced Pillow/libjpeg JPEGs with the actual helper and independent decoder;
it is skipped if Pillow is unavailable. For all selected neutral cases decoded
joined pixels equal decoded single full-frame reference pixels exactly. This is
observed for these controlled samples only, not a guarantee of chroma filtering
or JPEG pixel equivalence for arbitrary Android captures. Ordinary valid strips
with different quantization or optimized differing Huffman tables, or unsuitable
nonfinal geometry, are not joined. Tests also verify original strip bytes and
actual JPEG DRI/RST marker interval/sequence. No Android APK/handset tests.
