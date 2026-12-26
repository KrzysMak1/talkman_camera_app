#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Actual host NV21 copy and source-binding test; no Android runtime."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
ROOT=Path(__file__).resolve().parents[2]
JAVA=ROOT/'app/src/main/java/net/sourceforge/opencamera'

class Nv21StripTest(unittest.TestCase):
    def test_exact_packed_crops_from_neutral_planes(self):
        with tempfile.TemporaryDirectory() as d:
            d=Path(d); java=d/'Nv21Positive.java'
            java.write_text('''package net.sourceforge.opencamera;
import java.util.Arrays;
class Nv21Positive {
 static long checks,bytes;
 static void ok(boolean b){checks++;if(!b)throw new AssertionError("check "+checks);}
 static byte y(int x,int y){return (byte)((x*7+y*13+17)&255);}
 static byte vu(int x,int y){return (byte)((x&1)==0?(x*3+y*17+71)&255:(x*5+y*19+149)&255);}
 static byte[] neutral(int fw,int fh,int ys,int vs){
  byte[] a=new byte[ys*fh+vs*(fh/2)];Arrays.fill(a,(byte)0xab);
  for(int row=0;row<fh;row++)for(int x=0;x<fw;x++)a[row*ys+x]=y(x,row);
  int base=ys*fh;
  for(int row=0;row<fh/2;row++)for(int x=0;x<fw;x++)a[base+row*vs+x]=vu(x,row);
  return a;
 }
 static void crop(int fw,int fh,int ys,int vs,int left,int top,int w,int h,int desired){
  byte[] src=neutral(fw,fh,ys,vs),before=src.clone();
  int[] heights=LumiaStripJpeg.planHeights(w,h,desired);ok(heights!=null);
  int y0=0;
  for(int rows:heights){
   byte[] packed=LumiaNv21Strip.copy(src,fw,fh,ys,vs,left,top,w,h,y0,rows);
   ok(packed!=null&&packed.length==w*rows*3/2);
   for(int row=0;row<rows;row++)for(int x=0;x<w;x++){ok(packed[row*w+x]==y(left+x,top+y0+row));bytes++;}
   for(int row=0;row<rows/2;row++)for(int x=0;x<w;x++){ok(packed[w*rows+row*w+x]==vu(left+x,(top+y0)/2+row));bytes++;}
   y0+=rows;
  }
  ok(y0==h&&Arrays.equals(src,before));
  System.out.println("actual packed crop "+fw+"x"+fh+" stride="+ys+"/"+vs+" crop="+left+","+top+" "+w+"x"+h+" strips="+heights.length+" bytes="+(long)w*h*3/2);
 }
 public static void main(String[] args){
  crop(64,64,64,64,0,0,64,64,2);
  crop(320,240,336,344,14,10,142,130,4);
  crop(320,240,320,320,30,18,258,192,4);
  crop(5344,3744,5344,5344,176,0,4992,3744,4);
  crop(5344,3744,5344,5344,0,368,5344,3008,4);
  byte[] src=neutral(64,64,64,64);
  // Ordinary YuvImage can round these crops, but the explicit packed-strip
  // helper cannot silently change selected geometry.
  ok(LumiaNv21Strip.copy(src,64,64,64,64,1,0,62,64,0,32)==null);
  ok(LumiaNv21Strip.copy(src,64,64,64,64,0,0,64,64,0,18)==null);
  System.out.println("actual NV21 neutral checks="+checks+" bytes="+bytes);
 }
}
''')
            compiler=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
            subprocess.run(compiler+['-source','8','-target','8','-Xlint:-options','-d',str(d),str(JAVA/'LumiaNv21Strip.java'),str(JAVA/'LumiaStripJpeg.java'),str(java)],check=True)
            result=subprocess.run(['java','-Xmx192m','-cp',str(d),'net.sourceforge.opencamera.Nv21Positive'],capture_output=True,text=True)
            print(result.stdout.strip())
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertIn('actual NV21 neutral checks=',result.stdout)

    def test_instrumentation_source_binding(self):
        path=ROOT/'app/src/androidTest/java/net/sourceforge/opencamera/LumiaYuvStripInstrumentedTest.java'
        s=path.read_text()
        for required in ('new YuvImage(', 'ImageFormat.NV21', 'compressToJpeg(', 'LumiaNv21Strip.copy(',
                         'LumiaStripJpeg.planHeights(', 'LumiaStripJpeg.join(', 'BitmapFactory.decodeByteArray(',
                         'elapsedRealtimeNanos()', 'assertArrayEquals(', 'headerWithoutDri(', 'lumiaFullCrop',
                         'Executors.newFixedThreadPool(', 'awaitTermination('):
            self.assertIn(required,s)
        self.assertNotIn('MediaStore',s)
        self.assertNotIn('getExternalStorageDirectory',s)
        self.assertNotIn('CameraManager',s)

if __name__=='__main__':unittest.main()
