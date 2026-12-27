#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Ordinary positive source/host checks; no Android runtime or handset timing."""
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

HERE=Path(__file__).resolve().parent
LOCAL='--local-proof' in sys.argv
JAVA=HERE if LOCAL else HERE.parents[1]/'app/src/main/java/net/sourceforge/opencamera'
helper=JAVA/'LumiaArcVerticalCrop.java'
arc=JAVA/('LumiaWindowsArc.java')
swap=JAVA/('LumiaArcJpeg.base' if LOCAL else 'LumiaArcJpeg.java')
source=swap.read_text()
# Actual existing pure swapCrop/swapRows implementation, not a second model.
body=source[source.index('    static void swapCrop('):source.index('    static void copyTags(')]
assert body.count('static void swapRows(')==1
harness='''package net.sourceforge.opencamera;
import java.util.Arrays;
class VerticalPackPositive {
 static void ok(boolean b) { if(!b)throw new AssertionError("ordinary sample check"); }
 static long checkCase(int width,int height,int top,int rows,int prefix,int chunk) throws Exception {
  int full=width*height*3/2, packed=width*rows*3/2, y=width*rows;
  byte[] source=new byte[prefix+full];
  for(int i=prefix;i<source.length;i++)source[i]=(byte)(i*29^(i>>>4)^(i>>>11));
  long[] seen={0,0};
  ok(LumiaArcVerticalCrop.eligible(width,height,0,top,width,rows,prefix));
  byte[] got=LumiaArcVerticalCrop.read((dst,at,count,pos)->{
   int n=Math.min(count,chunk); int plane=at<y?0:1;
   int expected=plane==0?prefix+top*width+at:prefix+width*height+top/2*width+(at-y);
   ok(pos==expected); ok(n>0&&n<=count);
   System.arraycopy(source,(int)pos,dst,at,n); seen[plane]+=n; return n;
  },width,height,0,top,width,rows,prefix);
  ok(seen[0]==y&&seen[1]==y/2&&got.length==packed);
  byte[] fullNV=Arrays.copyOfRange(source,prefix,prefix+full);
  swapCrop(fullNV,width,height,0,top,width,rows);
  swapCrop(got,width,rows,0,0,width,rows);
  for(int i=0;i<y;i++)ok(got[i]==fullNV[top*width+i]);
  for(int i=0;i<y/2;i++)ok(got[y+i]==fullNV[width*height+top/2*width+i]);
  return packed;
 }
 public static void main(String[] args) throws Exception {
  long bytes=checkCase(64,96,16,64,32,89);
  bytes+=checkCase(128,128,32,64,0,4096);
  long rear=checkCase(5344,3744,368,3008,56,1<<20); bytes+=rear;
  ok(rear==24112128L); ok(5344L*3744*3/2-rear==5899776L);
  System.out.println("ordinary vertical pack cases=3 exact NV21 bytes="+bytes+" rear-packed="+rear+" rear-saved=5899776");
 }
'''+body+'}\n'

# Test actual helper, its normal short successful reads, all packed bytes, and exact old swap body.
with tempfile.TemporaryDirectory(dir=HERE if LOCAL else None) as td:
    work=Path(td); test=work/'VerticalPackPositive.java';test.write_text(harness)
    javac=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
    p=subprocess.run(javac+['-d',str(work),str(helper),str(test)],text=True,capture_output=True)
    if p.returncode: raise SystemExit(p.stderr)
    p=subprocess.run(['java','-cp',str(work),'net.sourceforge.opencamera.VerticalPackPositive'],text=True,capture_output=True)
    if p.returncode: raise SystemExit(p.stderr)
    print(p.stdout.strip())
    assert 'ordinary vertical pack cases=3' in p.stdout

s=arc.read_text();m=s[s.index('private static byte[] softwareJpeg('):s.index('/** E8 protocol v8')]
assert '"2".equals(fast) && "ARC".equals(render)' in m
assert 'flag("persist.debug.lumia.arc_pack_vertical")' in m
assert 'width == 5344 && height == 3744' in m
assert 'LumiaArcVerticalCrop.eligible(width,height,win.left,win.top,win.width(),win.height(),offset)' in m
assert 'LumiaArcJpeg.swapCrop(packed, width, win.height(), 0, 0, width, win.height())' in m
assert 'return jpegFor(yuv, new Rect(0,0,width,win.height()), tw, th, fast, capture, render);' in m
assert m.index('LumiaArcVerticalCrop.read') < m.index('int outBytes = width * height * 3 / 2;')
assert 'return jpegFor(yuv, win, tw, th, fast, capture, render);' in m
assert 'if ("verify2".equals(fast))' in s and 'return same ? candidate : baseline;' in s
print('actual opt-in and original fallback bindings PASS')
