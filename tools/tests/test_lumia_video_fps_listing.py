# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
class TestListing(unittest.TestCase):
    def test_source_binding(self):
        main=(SRC/'MainActivity.java').read_text()
        cc=(SRC/'cameracontroller/CameraController2.java').read_text()
        self.assertIn('strictOrdinaryFpsListing && !strictVideoController.supportsAdvertisedOrdinaryVideoRate(fps, video_sizes)',main)
        for key in ('CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES','getOutputMinFrameDuration(MediaRecorder.class, recorderSize)','LumiaVideoFpsListing.qualifies','cameraIdSPhysical == null'):
            self.assertIn(key,cc)
        self.assertIn('!preview.supportsVideoHighSpeed()',main)
    def test_ordinary_metadata(self):
        java="""package net.sourceforge.opencamera.cameracontroller;
public class Probe {
  static int checks;
  static void check(boolean b){checks++; if(!b)throw new AssertionError();}
  public static void main(String[] args) {
    for(int fps:new int[]{15,24,25,30,60,96,100,120,240}) {
      long bound=(1000000000L+fps-1)/fps;
      check(LumiaVideoFpsListing.qualifies(fps,fps,fps,bound));
      check(LumiaVideoFpsListing.qualifies(fps,Math.max(1,fps/2),fps,bound));
      check(!LumiaVideoFpsListing.qualifies(fps,Math.max(1,fps/2),fps*2,bound));
      check(!LumiaVideoFpsListing.qualifies(fps,fps,fps,bound+1));
      check(!LumiaVideoFpsListing.qualifies(fps,fps,fps,0));
    }
    System.out.println("ordinary FPS listing checks="+checks);
  }
}"""
        with tempfile.TemporaryDirectory() as d:
            p=pathlib.Path(d);(p/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',d,str(p/'Probe.java'),str(SRC/'cameracontroller/LumiaVideoFpsListing.java')],check=True)
            subprocess.run(['java','-cp',d,'net.sourceforge.opencamera.cameracontroller.Probe'],check=True)
if __name__=='__main__': unittest.main()
