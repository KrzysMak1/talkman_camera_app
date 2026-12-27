# SPDX-License-Identifier: GPL-3.0-or-later
"""Source contract for the optional stock JPEG NR first-pair reference."""
from pathlib import Path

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
