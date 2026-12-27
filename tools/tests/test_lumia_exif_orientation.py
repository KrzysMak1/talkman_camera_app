# SPDX-License-Identifier: GPL-3.0-or-later
"""Source contract and independent integer-coordinate model; not Android execution."""
import itertools
from pathlib import Path
import re

SOURCE = Path(__file__).resolve().parents[2] / "app/src/main/java/net/sourceforge/opencamera/ImageUtils.java"
source = SOURCE.read_text(encoding="utf-8")
body = source.split("private static Bitmap rotateForExif(Bitmap bitmap, ExifInterface exif) {", 1)[1]
body = body.split("static Bitmap rotateForExif(Bitmap bitmap, byte [] data)", 1)[0]
assert re.findall(r"case ExifInterface\.(ORIENTATION_\w+):", body) == [
    "ORIENTATION_UNDEFINED", "ORIENTATION_NORMAL", "ORIENTATION_ROTATE_180",
    "ORIENTATION_ROTATE_90", "ORIENTATION_ROTATE_270", "ORIENTATION_FLIP_HORIZONTAL",
    "ORIENTATION_FLIP_VERTICAL", "ORIENTATION_TRANSPOSE", "ORIENTATION_TRANSVERSE",
]
assert "case ExifInterface.ORIENTATION_UNDEFINED:\n            case ExifInterface.ORIENTATION_NORMAL:\n                // leave unchanged\n                break;" in body
for angle in (180, 90, 270):
    assert f"case ExifInterface.ORIENTATION_ROTATE_{angle}:\n                needs_tf = true;\n                exif_orientation = {angle};\n                break;" in body
assert "boolean flip_horizontal = false;" in body
assert "flip_horizontal = true;\n                exif_orientation = exif.getRotationDegrees();" in body
assert "m.setScale(-1.0f, 1.0f);\n                m.postRotate(exif_orientation);" in body
assert "m.setRotate(exif_orientation, bitmap.getWidth() * 0.5f, bitmap.getHeight() * 0.5f);" in body
assert "if( rotated_bitmap != bitmap ) {\n                bitmap.recycle();\n                bitmap = rotated_bitmap;" in body

checks = 0
for w, h in itertools.product(range(1, 17), repeat=2):
    for tag, rotation in ((2, 0), (4, 180), (5, 270), (7, 90)):
        def composed(x, y):
            x = -x
            return {0: (x, y), 90: (-y, x), 180: (-x, -y), 270: (y, -x)}[rotation]
        coords = [composed(x, y) for y in range(h) for x in range(w)]
        ox = min(x for x, y in coords)
        oy = min(y for x, y in coords)
        for y in range(h):
            for x in range(w):
                p, q = composed(x, y)
                want = {2: (w-1-x, y), 4: (x, h-1-y), 5: (y, x), 7: (h-1-y, w-1-x)}[tag]
                assert (p-ox, q-oy) == want
                checks += 1
assert checks == 73984
print(f"Source contract and {checks} mirrored coordinate model checks PASS; Android runtime not executed")
