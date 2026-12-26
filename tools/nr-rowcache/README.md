# Stock Noise Reduction: per-worker cache prewarm

The stock NR average merge builds two per-worker `FastAccessBitmap` caches
(new and original image). Previously every worker eagerly read the first
128 rows even when the worker would immediately begin much farther down
the image and read its own band. The actual NR full-image caller partitions
the height into contiguous worker bands. Prewarm the two caches at the
first valid aligned row in that band, using the existing two-row look-ahead
and the existing cache bounds/pixel copy routine. A band without aligned
overlap retains the original row-zero prewarm. The ordinary constructor for
all other callers still prewarms row zero, and this change does not alter
worker count, input ownership, cache allocation size, blend/filter math,
image order, NR mode/settings, compression or capture behavior. The first
copy remains on the existing caller thread before worker start.

## First-pair seed via the retained original cache

The first integer average normally passes the first Bitmap as a separate
input to the worker framework, while the average function also has an
original-image halo cache of that same Bitmap. When the actual NR caller
proves those are the **same object**, the first seed can read the original
RGB integer pixels through its existing per-worker halo cache instead of
allocating/copying a second 64-row input buffer per worker. If the aligned
new image does not cover a row, initialize that row from the retained
original exactly as before. If no seed is selected, keep the old input
branch (including constructors used by other callers) and the existing
subsequent float update behavior. No input Bitmap is mutated, recycled at a
different point, or omitted from the original owner lifecycle. The
first-pair original cache prewarms at its band start, including unaligned
leading rows; the new-image cache and all other worker/cache behavior are
unchanged.

The removed dedicated input cache stores up to `width*64` integer pixels
per worker (as bounded by its band height). The existing halo caches and
three-channel float output remain unchanged. Actual read-copy counts
depend on the image/offset geometry. These are source/model allocation and
copy counts, not a measured Android heap or latency change.

## Final NR median: reuse adjacent horizontal samples

The final average-brighten filter uses a five-point cross to select a median
by the existing max-channel luminance and strict comparison network. The
centre and right samples of one interior x are the next left and centre
from the same immutable float input row. Keep the same five local RGB/luma
objects and array, rotate horizontal object references after the first
interior pixel each row, and initialize only the new right, top and bottom.
Restart horizontal values at the first interior x of each row/band (including
partial rectangles), and restore the exact original top/left/centre/right/
bottom array order before the unmodified sorting network. No input,
arithmetic, tie order, median strength, spatial/sharpen/gamma stages, worker
ownership or edge output is changed. No additional buffer or object is
allocated.

The first interior centre still initializes five samples; subsequent
interior centres initialize three instead of five. Each avoided
initialization avoids the repeated RGB fetch and luminance max computation;
the implementation adds reference assignments/rotations. This is a modeled
count of sample initializations, **not** measured latency or heap savings.

## Host equivalence and modeled copy counts

Run on a supported local JDK 17+ with Python 3 in the reviewed source:

```sh
cd tools/nr-rowcache && python -B -m unittest -v test_rowcache
```

The tests reverse the exact changed source fragments and check the
original file blob hashes for the preceding row-prewarm and first-pair seed
changes and the final median change. They compile the actual JavaImageProcessing
worker code and the complete extracted stock AvgApply and AvgBrighten
render computations for each version, using the same actual existing
NR scalar helpers. The legacy input/floating-point constructor execution
and the identity-gated seed execution are compared separately. The median
test reruns the complete neutral pipeline and direct render fixtures with
flat/equal-max RGB ties, fractional colours, edges, small images, partial
rectangles and worker boundaries; it compares complete float/ARGB hashes
and counts actual extracted setRGB initializations with a host-only counter,
not present in production. A neutral in-memory pixel-array Bitmap fixture supports
the ordinary getPixels/setPixels API used by these classes and counts read
calls and integer elements. No actual Android Bitmap, hardware, JPEG codec,
APK, image files, personal media or camera is used. It compares first merge
float bits and final running-average float plus rendered ARGB bytes via
SHA-256 for each ordinary positive fixture. It also checks the unchanged
legacy row-zero preload. The numeric result is a modeled reduction in
redundant pixel copies with the existing partition and halo cache sizes;
the first-pair input cache allocation estimate is separate. Neither is
measured Android performance, JPEG-encoding equality or optical quality. A real device benchmark and actual APK/codec
qualification remain separate.
