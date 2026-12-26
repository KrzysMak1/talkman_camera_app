# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera/cameracontroller'
class TestThermal(unittest.TestCase):
    def test_planner(self):
        java="""package net.sourceforge.opencamera.cameracontroller;
public class Probe {
  public static void main(String[] args) {
    int count=0;
    for(int status=-1; status<=7; status++)
      for(int requested=3; requested<=15; requested++) {
        int expected=status>=3 && status<=6 ? Math.min(requested,8):requested;
        int got=LumiaNrThermal.capFrames(requested,8,status);
        if(got!=expected) throw new AssertionError();
        count++;
      }
    if(!LumiaNrThermal.fresh(100,100) || !LumiaNrThermal.fresh(100,1000000100L) ||
        LumiaNrThermal.fresh(100,1000000101L) || LumiaNrThermal.fresh(100,99) ||
        LumiaNrThermal.fresh(0,100)) throw new AssertionError();
    System.out.println("thermal cap cases="+count+" freshness cases=5");
  }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp)
            (tmp/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java'),str(SRC/'LumiaNrThermal.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.cameracontroller.Probe'],check=True)
    def test_actual_binding(self):
        src=(SRC/'CameraController2.java').read_text()
        self.assertEqual(src.count('persist.debug.lumia.nr_thermal_cap'),1)
        burst=src.split('private void takePictureBurst(boolean continuing_fast_burst) {',1)[1]
        pre, inside=burst.split('synchronized( background_camera_lock ) {',1)
        self.assertIn('getNrThermalStatus()', pre)
        self.assertIn('Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q',pre)
        self.assertIn('LumiaWindowsArc.flag("persist.debug.lumia.nr_thermal_cap")',pre)
        apply=inside.split('LumiaNrThermal.capFrames(',1)[0].split('if( nrThermalStatus >= 0',1)[1]
        for marker in ('noise_reduction_low_light','BURSTTYPE_NORMAL','!continuing_fast_burst','!previewIsVideoMode','!raw_todo','!camera_settings.has_iso','"talkman".equals(Build.DEVICE)','"0".equals(cameraIdS)','SESSIONTYPE_NORMAL','"flash_off".equals(camera_settings.flash_value)','!LumiaWindowsArc.richCaptureActive','!LumiaWindowsArc.fnfActive','!LumiaWindowsArc.enabled(context)'):
            self.assertIn(marker,apply)
        self.assertIn('HDRProcessor.sceneIsLowLight',inside.split('LumiaNrThermal.capFrames(',1)[0])
        self.assertIn('N_IMAGES_NR_DARK, nrThermalStatus',inside)
        self.assertIn('LumiaNrThermal.fresh(nrThermalSampleNs, SystemClock.elapsedRealtimeNanos())',apply)
        helper=src.split('private int getNrThermalStatus()',1)[1].split('private void takePictureBurst',1)[0]
        self.assertIn('getCurrentThermalStatus()',helper)
        self.assertIn('catch (RuntimeException',helper)
if __name__=='__main__': unittest.main()
