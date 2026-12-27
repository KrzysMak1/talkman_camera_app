# Optional original JPEG alongside qualified background ARC output

Inspired by Arco's optional standard JPEG companion to its processed photo
([Lorenzo Giannoccaro and contributors](https://github.com/giannoccarol/cityman-camera),
public GPL-3.0-or-later source tree 637ad02d). Independently implemented, no Arco
code or Windows calibration copied. Useful for comparing the same capture's
native JPEG and processed ARC JPEG; it does not change rendering, quality,
exposure, or other camera behavior.

## Opt-in and deliberately narrow scope

`persist.debug.lumia.arc_keep_source` is absent/0 by default. In an owner
userdebug experiment only, it may be set to 1 through the ROM's existing
permitted debug mechanism. This does **not** enable background ARC itself,
change its service capabilities, or create a new media permission. The feature
only runs in the existing qualified ordinary **background** ARC/JPEG save path
using scoped MediaStore (Android 10+). It does not duplicate synchronous captures,
SAF/intent/RAW-only, HDR/rich/FnF, Living Image, or unsupported save paths.
Set the property back to 0 at any time to stop making new companions; existing
files remain user-owned. The property is checked before preparing the optional
copy and again before publishing it.

Once an ordinary native JPEG is published, existing background code may replace
it with the ARC JPEG after verifying the original file digest and owner. This
experiment takes a bounded read-only copy of that exact finalized native JPEG
and checks SHA-256 against the existing prepublication snapshot. Only after the
primary replacement succeeds and the existing MediaStore notification runs may
a separate `_ARC_SOURCE.jpg` (or `.jpeg`) entry be created in the original row's
relative folder using the existing primary-volume MediaStore API. If rendering
returns the original, the original was edited/moved, the final output is byte
identical, or replacement fails, no new companion is created. The new row is
pending while the bytes are written, closed before publication, and only its
own pending row is cleaned up on failed completion. Main capture success and
fallback do not depend on companion creation. No new thumbnail/last-file or
sharing operation. No direct companion filesystem path, source edits, or new
EXIF generation. The original source bytes are preserved exactly, bounded to
16 MiB per optional copy; unavailable/too large sources are skipped.

## Location and metadata restrictions

Companions are deliberately unavailable when location/direction/YPR preferences
are enabled, even if comparison is explicitly enabled. To avoid propagating
location or opaque metadata in uncertain cases, source qualification accepts
only ordinary baseline JPEG envelopes (single scan, no trailing data). APP0
is accepted only as the exact fixed JFIF header with no thumbnail payload;
APP1 only as one standard EXIF block; ICC/Adobe APP2/APP14, every other APP,
comment, XMP and IPTC blocks are skipped. TIFF primary/EXIF/interoperability
and optional thumbnail IFDs accept only explicitly listed standard tag/type/count
shapes. These include ordinary numeric geometry/exposure fields, exact EXIF
version constants, structured date/time without timezone offsets, and only
exact fixed known Microsoft/Nokia/Lumia identity labels. Arbitrary manufacturer,
model, software, owner, artist, comments, unknown/OEM, and all GPS pointer tags
are not accepted. The standard IFD chain must be bounded and non-overlapping;
untagged nonzero payload is skipped. A standard JPEG thumbnail is accepted
only if separately qualified without EXIF and other uncertain metadata. Android's
existing EXIF library additionally checks for all known GPS attributes,
coordinates and opaque fields. This is a restrictive eligibility check, not a
general JPEG decoder, sanitization tool, or a promise to detect deliberately
concealed content. Ineligibility leaves the ordinary main capture unchanged.
There may be no companion on some HAL-native JPEGs with OEM metadata, ICC
profiles or unqualified layouts, including valid EXIF variants; do not strip
source EXIF or alter the original merely to get a companion. The file receives
exactly the already-published source bytes, without adding EXIF/location information.

## Verification

`python3 tools/tests/test_lumia_arc_source_companion.py` compiles the actual pure
Java helper and uses a real neutral ImageIO JPEG, real synthetic standard EXIF
orientation/date and ordinary thumbnail, normal legitimate artist/owner/unknown,
timezone, ICC/Adobe metadata-presence exclusions, exact digest/copy equality
and ordinary pending-row lifecycle observers. Static assertions bind the actual
Android code to the existing owner/snapshot checks, successful primary
replacement, pending publish/cleanup and lack of last-file/EXIF rewriting. These
are not Android MediaStore execution tests; no APK or phone proof. On a qualified
Talkman, compare property off/on with an ordinary background ARC capture under
controlled lighting, and only assert a companion exists when both source
eligibility and processed primary success hold. Compare decoded images, actual
same-capture EXIF and storage behavior before considering broader support.
