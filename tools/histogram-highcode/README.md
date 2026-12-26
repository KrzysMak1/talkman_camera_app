# Optional existing-preview luminance high-code indicator

The default is **off**. For an explicit owner test, set `persist.debug.lumia.histogram_highcode=1` before opening the application, select the existing **Luminance** histogram in the preview options, and use the Camera2 still-photo preview. Reopen the app after changing the property. When both opt-ins are active, the existing chart can show `≥250: 1.2%`, colored light red if more than 1% of its rendered-preview luminance samples fall in bins 250–255. The percent is computed before rounding the label to one decimal place. This is a preview bitmap statistic, not a sensor RAW, JPEG highlight-recovery or exposure-accuracy measurement. The Camera2 preview, exposure, RAW, saved images, Windows ARC pipeline, zebra and other histogram types remain unchanged. No extra preview stream or frame is requested. No log or image storage. The cue requires a changed bitmap generation across the existing available TextureView readback, not merely its returned Bitmap identity. Its age is bounded from that successful-readback witness, not a sensor/frame timestamp; if the generation cannot be confirmed the cue is omitted.

Inspired by the public [Arco FrameAnalyzer.kt](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/camera/FrameAnalyzer.kt) (lines 82–93) and [CameraScreen.kt](https://github.com/giannoccarol/cityman-camera/blob/637ad02da924ca9db0d8c4f3204ebff7f4361ea3/app/src/main/java/org/cityman/camera/ui/CameraScreen.kt) (lines 521–529). Their own analysis uses YUV luma and red high bins; this independently written GPL-3.0-or-later implementation instead consumes the target's existing RGB-derived `TYPE_LUMINANCE` histogram and draws a numeric cue. No Arco pipeline or calibration is transplanted.

Source only; no Android runtime or optical validation. Pure Java test with JDK 17+ and ordinary static bindings:

```sh
mkdir -p /tmp/lumia-highcode-test
javac -d /tmp/lumia-highcode-test app/src/main/java/net/sourceforge/opencamera/preview/LumiaHistogramHighCode.java tools/histogram-highcode/HighCodePositive.java
java -cp /tmp/lumia-highcode-test HighCodePositive
python3 -B tools/histogram-highcode/test_source.py
```
