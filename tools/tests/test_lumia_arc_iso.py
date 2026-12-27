# SPDX-License-Identifier: GPL-3.0-or-later
"""Bind the supplemental ISO correction to the existing single-RAW metadata override."""
from pathlib import Path
import itertools
import re

root = Path(__file__).resolve().parents[2] / "app/src/main/java/net/sourceforge/opencamera"
jpeg = (root / "LumiaArcJpeg.java").read_text(encoding="utf-8")
arc = (root / "LumiaWindowsArc.java").read_text(encoding="utf-8")
saver = (root / "ImageSaver.java").read_text(encoding="utf-8")
body = jpeg.split("static void copyTags(", 1)[1].split("static byte[] writeExif(", 1)[0]
start = body.index("if (exposureNs > 0 && sensitivity > 0) {")
end = body.index('dst.setAttribute(ExifInterface.TAG_SOFTWARE,', start)
override = body[start:end]
assert "int donorSensitivity = src.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0);" in override
assert "if (donorSensitivity > 0 && donorSensitivity < 65535 && sensitivity < 65535\n                    && donorSensitivity != sensitivity) {" in override
tags = [
    "SENSITIVITY_TYPE", "STANDARD_OUTPUT_SENSITIVITY", "RECOMMENDED_EXPOSURE_INDEX",
    "ISO_SPEED", "ISO_SPEED_LATITUDE_YYY", "ISO_SPEED_LATITUDE_ZZZ",
]
assert re.findall(r"dst\.setAttribute\(ExifInterface\.TAG_(\w+), null\);", override) == tags
for tag in tags:
    assert jpeg.count(f"dst.setAttribute(ExifInterface.TAG_{tag}, null);") == 1
assert override.index("TAG_ISO_SPEED_LATITUDE_ZZZ, null") < override.index(
    "dst.setAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, Integer.toString(sensitivity));")
assert "dst.setAttribute(ExifInterface.TAG_EXPOSURE_TIME, Double.toString(seconds));" in override
assert 'dst.setAttribute(ExifInterface.TAG_SHUTTER_SPEED_VALUE, apex + "/1000000");' in override
assert "copyTags(src, dst, rotation, flash, exposureNs, sensitivity);" in jpeg
assert "rotation, flash, fast, capture, render, null);" in arc
assert "long exposureNs = singleRaw != null ? singleRaw.exposureNs : 0;" in arc
assert "int sensitivity = singleRaw != null ? singleRaw.sensitivity : 0;" in arc
assert "LumiaArcJpeg.writeExif(source, encoded, rotation, flash,\n                        exposureNs, sensitivity);" in arc
assert "LumiaArcJpeg.copyTags(src, dst, rotation, flash, exposureNs, sensitivity);" in arc
assert saver.index("data = background ? data.clone() : LumiaWindowsArc.process(main_activity, data);") < saver.index("data = LumiaExifIso.apply(data);")

# Ordinary eligibility table, including the valid EXIF saturated representation.
for donor, rendered, exposure in itertools.product((0, 100, 400, 65534, 65535),
                                                    (0, 100, 400, 65534, 65535),
                                                    (0, 10000000)):
    selected = exposure > 0 and rendered > 0 and 0 < donor < 65535 and rendered < 65535 and donor != rendered
    expected = exposure != 0 and donor in (100, 400, 65534) and rendered in (100, 400, 65534) and rendered != donor
    assert selected == expected
print("Single-RAW ISO scope, six standard EXIF tags and 50 ordinary eligibility combinations PASS; Android runtime not executed")
