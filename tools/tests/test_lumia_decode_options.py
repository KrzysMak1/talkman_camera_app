#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Source binding for independent options in ordinary parallel JPEG decoding."""
from pathlib import Path
import sys

root=Path(__file__).resolve().parents[2]
path=Path(sys.argv[1]) if len(sys.argv)==2 else root/'app/src/main/java/net/sourceforge/opencamera/ImageUtils.java'
s=path.read_text()
worker=s[s.index('private static class LoadBitmapThread extends Thread'):s.index('/** Converts the array of jpegs')]
load=s[s.index('static List<Bitmap> loadBitmaps('):s.index('/** Loads the bitmap from the supplied jpeg data, rotating')]
sample=s[s.index('private static void setBitmapOptionsSampleSize'):s.index('/** Loads a single jpeg')]
assert 'final BitmapFactory.Options options;' in worker
assert 'LoadBitmapThread(boolean mutable, int inSampleSize, byte [] jpeg)' in worker, 'worker must create its own options, not receive a shared instance'
assert worker.count('new BitmapFactory.Options()')==1
assert 'options.inMutable = mutable;' in worker
assert 'setBitmapOptionsSampleSize(options, inSampleSize);' in worker
assert 'this.bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, options);' in worker
assert 'new BitmapFactory.Options()' not in load, 'no batch-shared mutable decode output state'
assert 'threads[i] = new LoadBitmapThread((i==mutable_id || mutable_id==-2), inSampleSize, jpeg_images.get(i));' in load
assert 'options.inDensity = inSampleSize;' in sample and 'options.inTargetDensity = 1;' in sample
assert 'threads[i].start();' in load and 'threads[i].join();' in load and 'bitmaps.add(bitmap);' in load
print('PASS: each existing worker creates its own option state; ordinary mutability, sample, decode and ordering bindings preserved')
