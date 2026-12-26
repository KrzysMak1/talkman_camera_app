# Optional Living/Rich JPEG XMP assembly: one exact output array

The existing optional Living Image and Rich Capture metadata paths use
`LumiaOpcPackage.withSubType` to insert a new APP1 XMP segment or merge
its subtype into an existing XMP segment. The old assembler writes the
JPEG prefix, segment and suffix to a ByteArrayOutputStream and then makes
another full output copy in toByteArray(). For a bounded ordinary APP1
insertion/replacement with an exact nonnegative int output length, use one
exact array and copy the same prefix, marker/length, payload and suffix.
The input JPEG remains unchanged, the existing parser and subtype/XMP
content stay unchanged, and the original array is still returned unchanged
for the existing no-rewrite cases. The original stream implementation
remains the fallback when the ordinary assembly bounds are not established,
including the legacy capacity arithmetic check on replacement.

This is only the optional metadata byte assembly. It does not enable
Living Image or Rich Capture, change primary stock/Windows rendering,
image compression, source/tuning, output quality, storage or capture.
ZIP64 package construction is unchanged. The source-level modeled saving
is one former full output copy for each qualified transformed JPEG, not
measured heap or handset latency.

## Host equivalence

Use a local JDK 17+ with Python 3 in the reviewed checkout:

```sh
cd tools/opc-metadata-copy && python -B -m unittest -v test_metadata
```

The test reconstructs the exact original pure Java class by removing the
bounded assembly additions and verifies its original Git blob SHA. Both
full classes compile together in the host JDK. Neutral synthetic valid
JPEGs generated using host ImageIO exercise APP0, ordinary Exif APP1,
new XMP, existing XMP merge, existing subtype identity, different ordinary
APP1 sizes and preserved opaque trailing bytes. It compares all resulting
bytes and decoded neutral JPEG pixels, the unchanged input/return identity,
and separately the unchanged package builder with deterministic opaque
stored payloads. There is no Android codec/SDK, real playable Living Image
video fixture, user media, handset, signing or hardware execution.
