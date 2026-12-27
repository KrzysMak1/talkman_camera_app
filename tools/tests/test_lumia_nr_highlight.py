# SPDX-License-Identifier: GPL-3.0-or-later
"""Compile the actual stock HDR gain-factor code with neutral histogram fixtures."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "app/src/main/java/net/sourceforge/opencamera"

def block(source, marker):
    start = source.index(marker)
    brace = source.index("{", start)
    depth = 1
    end = brace + 1
    while depth:
        depth += (source[end] == "{") - (source[end] == "}")
        end += 1
    return source[start:end]

class HighlightTest(unittest.TestCase):
    def test_actual_gain_mapping(self):
        src = (SRC / "HDRProcessor.java").read_text()
        helper = SRC / "LumiaNrHighlight.java"
        pieces = [block(src, marker) for marker in (
            "private static int getBrightnessTarget(",
            "public static class BrightenFactors",
            "public static BrightenFactors computeBrightenFactors(",
            "private static BrightenFactors computeBrightenFactors(",
            "static BrightenFactors qualifyNrHighlights(")]
        java = """package net.sourceforge.opencamera;
class HDRProcessor {
static class MyDebug { static final boolean LOG=false; }
static class Log { static void d(String a,String b) {} }
static final String TAG="";
""" + "\n".join(pieces) + """
static void check(boolean yes) { if(!yes) throw new AssertionError(); }
static double map(BrightenFactors f, int x, int max) {
  if(x <= f.low_x) return x;
  if(x <= f.mid_x) return x*(f.gain*f.mid_x-f.low_x)/(f.mid_x-f.low_x)
          + f.low_x*f.mid_x*(1-f.gain)/(f.mid_x-f.low_x);
  return Math.pow(x/(double)max,f.gamma)*255.0;
}
public static void main(String[] args) {
  int[] backlit = new int[256]; backlit[40]=960; backlit[245]=20; backlit[250]=20;
  BrightenFactors stock=computeBrightenFactors(true,1600,50000000L,40,250);
  BrightenFactors capped=qualifyNrHighlights(stock,backlit,1600,50000000L,40,250,true);
  check(stock.gain>1.25f && capped.gain<=1.25f && capped.gain>=1f);
  check(capped.gain<stock.gain && capped!=stock);
  check(Math.abs(map(capped,250,250)-255.0)<0.01);
  double prev=-1;
  for(int x=0;x<=250;x++) {
      double y=map(capped,x,250);
      check(Double.isFinite(y) && y>=prev && y>=0 && y<=255.01);
      prev=y;
  }
  check(qualifyNrHighlights(stock,backlit,1600,50000000L,40,250,false)==stock);
  check(qualifyNrHighlights(stock,backlit,100,10000000L,40,250,true)==stock);
  check(qualifyNrHighlights(stock,backlit,0,50000000L,40,250,true)==stock);
  int[] dark = new int[256]; dark[40]=999; dark[250]=1;
  check(qualifyNrHighlights(stock,dark,1600,50000000L,40,250,true)==stock);
  BrightenFactors ordinary=computeBrightenFactors(true,1600,50000000L,40,150);
  check(qualifyNrHighlights(ordinary,dark,1600,50000000L,40,150,true)==ordinary);
  int[] lessDark=new int[256]; lessDark[130]=960; lessDark[250]=40;
  check(qualifyNrHighlights(stock,lessDark,1600,50000000L,130,250,true)==stock);
  int[] sparse=new int[256]; sparse[40]=1000;
  check(qualifyNrHighlights(stock,sparse,1600,50000000L,40,250,true)==stock);
  int[] stronger = new int[256]; stronger[15]=940; stronger[255]=60;
  BrightenFactors strongStock=computeBrightenFactors(true,1600,50000000L,15,255);
  BrightenFactors strong=qualifyNrHighlights(strongStock,stronger,1600,50000000L,15,255,true);
  check(strong.gain<=1.25f && strong.gain>=1f && strong.gain<strongStock.gain);
  int cases=0, mappings=0, changed=0;
  for(int m=1;m<=100;m++) for(int peak=245;peak<=255;peak++) {
      int[] hist=new int[256]; hist[m]=970; hist[peak]=30;
      BrightenFactors before=computeBrightenFactors(true,1600,50000000L,m,peak);
      BrightenFactors after=qualifyNrHighlights(before,hist,1600,50000000L,m,peak,true);
      check(after.gain<=before.gain);
      if(after!=before) {
          changed++;
          check(after.gain>=1.0f && after.gain<=1.25f);
          double last=-1;
          for(int x=0;x<=peak;x++) {
              double y=map(after,x,peak);
              check(Double.isFinite(y) && y>=last-0.00001 && y>=0 && y<=255.01);
              last=y;
              mappings++;
          }
          check(Math.abs(last-255.0)<0.02);
      }
      cases++;
  }
  check(cases==1100 && changed>100);
  System.out.println("actual stock gain/factor cases="+cases+" changed="+changed+" neutral mapping points="+mappings);
}}
"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=Path(tmp)
            (tmp/"HDRProcessor.java").write_text(java)
            subprocess.run(["java","-m","jdk.compiler/com.sun.tools.javac.Main","-source","8","-target","8","-Xlint:-options","-d",str(tmp),str(tmp/"HDRProcessor.java"),str(helper)],check=True)
            subprocess.run(["java","-cp",str(tmp),"net.sourceforge.opencamera.HDRProcessor"],check=True)

    def test_actual_binding(self):
        image = (SRC / "ImageSaver.java").read_text()
        hdr = (SRC / "HDRProcessor.java").read_text()
        self.assertEqual(image.count("persist.debug.lumia.nr_highlight_cap"),1)
        binding=image.split('persist.debug.lumia.nr_highlight_cap')[0]
        self.assertIn("request.process_type == Request.ProcessType.AVERAGE",binding)
        for token in ("!request.is_front_facing", "request.using_camera2", "!request.using_camera_extensions", "!request.image_capture_intent", "request.image_format == Request.ImageFormat.STD"):
            self.assertIn(token,binding[-900:])
        self.assertIn("request.exposure_time, nrHighlightCap)",image)
        self.assertIn("return avgBrighten(avg_data, width, height, iso, exposure_time, false);",hdr)
        self.assertIn("brighten_factors = qualifyNrHighlights(brighten_factors, histo, iso, exposure_time,",hdr)

if __name__ == "__main__":
    unittest.main()
