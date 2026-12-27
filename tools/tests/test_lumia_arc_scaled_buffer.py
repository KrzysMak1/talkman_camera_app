#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Ordinary positive source and geometry evidence; Android JPEG equality is separate."""
from pathlib import Path
import subprocess
import tempfile

arc=Path(__file__).resolve().parents[2]/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java'
s=arc.read_text()
a=s.index('    /** JPEG of the window')
z=s.index('    /** Called by the background saver',a)
m=s[a:z]
assert '"2".equals(fast) && "ARC".equals(render)' in m
assert '((win.left | win.top | win.width() | win.height()) & 1) == 0' in m
assert '(win.width() != tw || win.height() != th)' in m
assert 'new ArcJpegBuffer(jpegInitialCapacity(win.width(), win.height()))' in m
assert 'return BitmapFactory.decodeByteArray(buf, 0, count);' in s
assert 'b = ((ArcJpegBuffer) encoded).decode();' in m
assert 'byte[] full = encoded.toByteArray();' in m and 'BitmapFactory.decodeByteArray(full, 0, full.length)' in m
assert 'if (win.width() == tw && win.height() == th) return encoded.toByteArray();' in m
assert 'new ByteArrayOutputStream(jpegInitialCapacity(tw, th))' in m
assert m.count('new ByteArrayOutputStream(8 << 20)')==2
assert 'yuv.compressToJpeg(win, 95, encoded)' in m
assert 'Bitmap.createScaledBitmap(b, tw, th, true)' in m
assert 'scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)' in m
assert 'return out.toByteArray();' in m
assert 'return same ? candidate : baseline;' in s
assert '.invoke(null, "persist.camera.talkman.arcfast", "0")' in s
# Compile the actual pure production capacity method, not a second model.
a=s.index('    private static int jpegInitialCapacity(')
z=s.index('    private static final class ArcJpegBuffer',a)
helper=s[a:z]
harness='''class ArcScaledPositive {
'''+helper+'''
  public static void main(String[] args) {
    int[][] cases={{128,96,65536},{640,480,153600},{2592,1944,2519424},
      {5344,3008,8037376},{5344,3744,8388608}};
    for (int[] c:cases) if (jpegInitialCapacity(c[0],c[1])!=c[2])
      throw new AssertionError("ordinary capacity");
    System.out.println("ordinary scaled ARC source + actual capacity: 5 cases PASS");
  }
}
'''
with tempfile.TemporaryDirectory() as td:
    path=Path(td)/'ArcScaledPositive.java'
    path.write_text(harness)
    subprocess.run(['javac','-d',td,str(path)],check=True)
    subprocess.run(['java','-cp',td,'ArcScaledPositive'],check=True)
