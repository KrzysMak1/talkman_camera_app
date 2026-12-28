# SPDX-License-Identifier: GPL-3.0-or-later
"""Source contract for the optional stock JPEG NR first-pair reference."""
from pathlib import Path
import subprocess
import tempfile

root = Path(__file__).resolve().parents[2] / "app/src/main/java/net/sourceforge/opencamera"
saver = (root / "ImageSaver.java").read_text(encoding="utf-8")
living = (root / "LumiaLivingImage.java").read_text(encoding="utf-8")
helper = (root / "LumiaNrReference.java").read_text(encoding="utf-8")
hdr = (root / "HDRProcessor.java").read_text(encoding="utf-8")
body = saver.split("if( request.process_type == Request.ProcessType.AVERAGE ) {", 1)[1]
body = body.split("else if( request.process_type == Request.ProcessType.WINDOWS_LLF ) {", 1)[0]
guard = body.split("final boolean nrReferenceEligible =", 1)[1].split('saveBaseImages(request, "_");', 1)[0]
for token in (
    'request.jpeg_images.size() >= 2', '"talkman".equals(Build.DEVICE)',
    'request.using_camera2', '!request.using_camera_extensions', '!request.is_front_facing',
    '!request.image_capture_intent', 'request.image_format == Request.ImageFormat.STD',
    'request.save_base == Request.SaveBase.SAVEBASE_NONE', 'request.preshot_bitmaps.isEmpty()',
    '!request.do_auto_stabilise', '!request.mirror',
    'request.remove_device_exif == Request.RemoveDeviceExif.OFF',
    'LumiaWindowsArc.flag("persist.debug.lumia.nr_sharp_reference")',
    '!LumiaLivingImage.hasTag(nrReferenceJpeg)', '!LumiaLivingImage.hasTag(request.jpeg_images.get(1))',
    '!LumiaWindowsArc.tagged(nrReferenceJpeg)', '!LumiaWindowsArc.tagged(request.jpeg_images.get(1))',
    'LumiaNrReference.sameCaptureSettings(nrReferenceJpeg, request.jpeg_images.get(1),',
):
    assert token in guard, token
assert 'byte[] nrReferenceJpeg = request.jpeg_images.get(0);' in body
assert body.index('final boolean nrReferenceEligible') < body.index('saveBaseImages(request, "_");')
assert body.index('float avg_factor = 1.0f;') < body.index('if (nrReferenceEligible && !nrTemporalTaper')
assert body.index('Bitmap first = bitmap0;') < body.index('bitmap0 = bitmap1;') < body.index('bitmap1 = first;')
assert body.index('nrReferenceJpeg = request.jpeg_images.get(1);') < body.index('hdrProcessor.processAvg(bitmap0, bitmap1')
assert 'for(int i=2;i<request.jpeg_images.size();i++)' in body
assert 'hdrProcessor.updateAvg(avg_data, width, height, new_bitmap, avg_factor,' in body
assert 'saveSingleImageNow(request, nrReferenceJpeg, nr_bitmap,' in body
assert 'request.jpeg_images.set(' not in body and 'Collections.swap(request.jpeg_images' not in body
assert 'Collections.synchronizedMap(new IdentityHashMap<>())' in living
assert 'static boolean hasTag(byte[] data) {\n        synchronized (jpegs) { return data != null && jpegs.containsKey(data); }' in living
assert 'public static Long take(byte[] data) { return data == null ? null : jpegs.remove(data); }' in living
assert 'bitmap_orig = bitmap_avg;' in hdr and 'bitmap_new.recycle();' in hdr
assert 'iso <= 0 || iso > 400' in helper
assert 'int[] colourA = new int[3], colourB = new int[3];' in helper
assert 'for (int center : new int[] {w / 4, w / 2, w - w / 4})' in helper
assert 'if (!preferSecondPatch(a, b, smoothA, smoothB)) return false;' in helper
print("Optional first-pair NR reference scope, identity/ownership and bounded patch contract PASS")

# Actual helper with neutral Android stand-ins: HAL frames have no orientation tag.
STUBS = {
    'android/graphics/Bitmap.java': """package android.graphics;
public class Bitmap { public enum Config { ARGB_8888 }
 public int getWidth(){return 0;} public int getHeight(){return 0;}
 public Config getConfig(){return null;}
 public void getPixels(int[] p,int o,int s,int x,int y,int w,int h){} }""",
    'android/util/Log.java': """package android.util;
public class Log { public static String last; public static int i(String t,String m){last=m;return 0;} }""",
    'androidx/exifinterface/media/ExifInterface.java': """package androidx.exifinterface.media;
import java.io.*;
public class ExifInterface {
 public static final String TAG_ORIENTATION="o",TAG_PHOTOGRAPHIC_SENSITIVITY="i",TAG_FLASH="f",
  TAG_WHITE_BALANCE="w",TAG_EXPOSURE_TIME="t";
 private final int orientation;
 public ExifInterface(InputStream in)throws IOException{orientation=in.read();}
 public int getAttributeInt(String tag,int d){
  if(tag.equals("o")) return orientation==255?d:orientation;
  if(tag.equals("i")) return 100;
  return 0;
 }
 public double getAttributeDouble(String tag,double d){return 0.01;}
}""",
    'net/sourceforge/opencamera/Gate.java': """package net.sourceforge.opencamera;
public class Gate {
 static void check(boolean ok,String n){if(!ok)throw new AssertionError(n);}
 static boolean same(int a,int b){return LumiaNrReference.sameCaptureSettings(
  new byte[]{(byte)a},new byte[]{(byte)b},100,10_000_000L);}
 public static void main(String[] args){
  check(same(255,255),"both untagged");
  for(int o:new int[]{1,3,6,8}) check(same(o,o),"tag "+o);
  check(android.util.Log.last==null,"accepted frames log nothing");
  check(!same(255,6),"one untagged"); check(!same(1,3),"mismatch"); check(!same(2,2),"mirrored");
  check(android.util.Log.last.endsWith("orientation"),"gate named");
  check(!LumiaNrReference.sameCaptureSettings(new byte[]{1},new byte[]{1},800,10_000_000L),"iso cap");
  check(android.util.Log.last.endsWith("request iso/exposure"),"gate named");
 }
}""",
}
with tempfile.TemporaryDirectory() as temporary:
    d = Path(temporary)
    files = []
    for name, text in STUBS.items():
        (d / name).parent.mkdir(parents=True, exist_ok=True)
        (d / name).write_text(text)
        files.append(str(d / name))
    subprocess.run(['java', '--module', 'jdk.compiler/com.sun.tools.javac.Main', '-d', str(d),
                    str(root / 'LumiaNrReference.java')] + files, check=True)
    subprocess.run(['java', '-cp', str(d), 'net.sourceforge.opencamera.Gate'], check=True)
print("Actual Java NR reference orientation gate PASS")
