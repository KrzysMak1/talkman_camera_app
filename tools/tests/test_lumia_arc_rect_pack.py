# SPDX-License-Identifier: GPL-3.0-or-later
"""Source contract for optional horizontal ARC crop packing; Android encoding is separate."""
from pathlib import Path

root = Path(__file__).resolve().parents[2] / "app/src/main/java/net/sourceforge/opencamera"
arc = (root / "LumiaWindowsArc.java").read_text(encoding="utf-8")
helper = (root / "LumiaArcRectCrop.java").read_text(encoding="utf-8")
body = arc.split("private static byte[] softwareJpeg(", 1)[1].split("/** E8 protocol v8", 1)[0]
start = body.index('flag("persist.debug.lumia.arc_pack_rect")')
rect = body[start:body.index("int outBytes = width * height * 3 / 2;", start)]
assert '"2".equals(fast) && "ARC".equals(render)' in body
assert "width == 5344 && height == 3744" in rect
assert "LumiaArcRectCrop.eligible(width,height,win.left,win.top,win.width(),win.height(),offset)" in rect
assert rect.index("Os.fstat(out).st_size < offset + fullBytes") < rect.index("LumiaArcRectCrop.read")
assert "long fullBytes = (long)width * height * 3 / 2;" in rect
assert "LumiaArcJpeg.swapCrop(packed, cropWidth, cropHeight, 0, 0, cropWidth, cropHeight);" in rect
assert "YuvImage yuv = new YuvImage(packed, ImageFormat.NV21, cropWidth, cropHeight, null);" in rect
assert "jpegFor(yuv, new Rect(0,0,cropWidth,cropHeight), tw, th, fast, capture, render" in rect
assert "catch (Exception e)" in rect and "ARC_APP_RECT_PACK_FALLBACK" in rect
assert body.index("LumiaArcVerticalCrop.read") < start
assert 'flag("persist.debug.lumia.arc_pack_vertical")' in body
assert "byte[] nv = new byte[outBytes];" in body
assert 'if ("verify2".equals(fast))' in arc and "return same ? candidate : baseline;" in arc
assert "private static final int BAND_ROWS = 16;" in helper
assert "cropWidth >= width" in helper
assert "((width | height | cropWidth | rows) & 15) != 0" in helper
assert "((left | top) & 1) != 0" in helper
assert "offset <= Long.MAX_VALUE - (pixels + pixels / 2)" in helper
assert "byte[] band = new byte[(BAND_ROWS - 1) * width + cropWidth];" in helper
assert "int span = (count - 1) * width + cropWidth;" in helper
assert "long position = planeOffset + (long) (top + first) * width + left;" in helper
assert "System.arraycopy(band, i * width, packed, dest + (first + i) * cropWidth, cropWidth);" in helper
assert "input.read(dst, done, count - done, position + done)" in helper
assert "5344L * 3744 * 3 / 2" not in helper  # no hardcoded image geometry in the packing implementation
print("Optional horizontal ARC crop, existing vertical pack, full extent and fallback source bindings PASS")
