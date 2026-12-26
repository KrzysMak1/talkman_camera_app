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

## Host equivalence and modeled copy counts

Run on a supported local JDK 17+ with Python 3 in the reviewed source:

```sh
cd tools/nr-rowcache && python -B -m unittest -v test_rowcache
```

The test reverses the two exact changed source fragments and checks the
original file blob hashes. It then compiles the actual JavaImageProcessing
worker code and the complete extracted stock AvgApply and AvgBrighten
render computations for both versions, using the same actual existing
NR scalar helpers. A neutral in-memory pixel-array Bitmap fixture supports
the ordinary getPixels/setPixels API used by these classes and counts read
calls and integer elements. No actual Android Bitmap, hardware, JPEG codec,
APK, image files, personal media or camera is used. It compares first merge
float bits and final running-average float plus rendered ARGB bytes via
SHA-256 for each ordinary positive fixture. It also checks the unchanged
legacy row-zero preload. The numeric result is a modeled reduction in
redundant pixel copies with the existing partition and cache sizes, not an
allocation reduction, measured Android performance, JPEG-encoding equality
or optical-quality result. A real device benchmark and actual APK/codec
qualification remain separate.
