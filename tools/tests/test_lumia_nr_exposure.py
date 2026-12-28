# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera/cameracontroller'
class TestExposure(unittest.TestCase):
    def test_pairing(self):
        java="""package net.sourceforge.opencamera.cameracontroller;
public class Probe {
  static int checks=0;
  static void check(boolean b){checks++;if(!b)throw new AssertionError();}
  public static void main(String[] args) {
    for(int count=3;count<=15;count++) {
      LumiaNrExposure p=new LumiaNrExposure(count);
      for(int n=0;n<count;n++) check(p.image(101+n));
      for(int n=count-1;n>=0;n--) check(p.result(101+n,200+n,1000L+n));
      String report=p.summary();
      check(report!=null && report.startsWith("frames="+count+" "));
      for(int n=0;n<count;n++) check(report.contains(n+":"+(200+n)+":"+(1000+n)));
      check(p.summary()==null);
      LumiaNrExposure q=new LumiaNrExposure(count);
      for(int n=0;n<count;n++) {
          check(q.result(201+n,400+n,2000L+n));
          check(q.image(201+n));
      }
      check(q.summary()!=null);
    }
    LumiaNrExposure duplicate=new LumiaNrExposure(3);
    check(duplicate.image(1));check(!duplicate.image(1));check(duplicate.summary()==null);
    LumiaNrExposure duplicateResult=new LumiaNrExposure(3);
    check(duplicateResult.result(2,100,1000));check(!duplicateResult.result(2,100,1000));
    check(duplicateResult.summary()==null);
    LumiaNrExposure missing=new LumiaNrExposure(3);
    check(missing.image(1));check(missing.image(2));check(missing.image(3));
    check(missing.result(1,100,1000));check(missing.result(2,100,1000));check(missing.summary()==null);
    check(missing.result(4,100,1000));check(missing.summary()==null);
    LumiaNrExposure invalid=new LumiaNrExposure(3);
    check(!invalid.result(1,0,1000)); check(invalid.summary()==null);
    System.out.println("exposure pairing checks="+checks);
  }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp)
            (tmp/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java'),str(SRC/'LumiaNrExposure.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.cameracontroller.Probe'],check=True)
    def test_binding(self):
        s=(SRC/'CameraController2.java').read_text()
        self.assertEqual(s.count('persist.debug.lumia.nr_exposure_trace'),1)
        self.assertIn('LumiaNrExposureTrace nrTrace = lumiaNrExposureTrace;',s)
        self.assertIn('nrTrace.reader == reader',s)
        self.assertIn('nrTrace == lumiaNrExposureTrace',s)
        self.assertIn('nrTrace.pairs.image(nrImageNs)',s)
        self.assertIn('result.getSequenceId() == trace.sequence',s)
        self.assertIn('request == trace.request || request == trace.lastRequest',s)
        self.assertIn('result.get(CaptureResult.SENSOR_TIMESTAMP)',s)
        self.assertIn('result.get(CaptureResult.SENSOR_SENSITIVITY)',s)
        self.assertIn('result.get(CaptureResult.SENSOR_EXPOSURE_TIME)',s)
        self.assertIn('trace.session == session && trace.session == captureSession',s)
        self.assertIn('clearPending() {\n        cancelPrimaryIdentity();\n        lumiaNrExposureTrace = null;',s)
        listener=s.split("private class OnImageAvailableListener",1)[1]
        self.assertIn("!burst_single_request && nrTrace != null",listener)
        self.assertLess(listener.index("nrTrace.pairs.image(nrImageNs)"),listener.index("picture_cb.onPictureTaken(bytes)"))
        take=s.split("private void takePictureBurst(boolean continuing_fast_burst) {",1)[1]
        self.assertLess(take.index("burst_single_request = false;"),take.index("doTakePhotoBurst(request, last_request);"))
        submit=s.split("private void doTakePhotoBurst(",1)[1].split("private int getNrThermalStatus()",1)[0]
        self.assertLess(submit.index("lumiaNrExposureTrace = newNrTrace"),
                        submit.index("sequenceId = captureSession.captureBurst("))
        self.assertLess(submit.index("sequenceId = captureSession.captureBurst("),
                        submit.index("newNrTrace.sequence = sequenceId"))
        self.assertIn("newNrTrace.sequence < 0",submit)
        for token in ("Thread.holdsLock(background_camera_lock)", "burst_for_noise_reduction",
                      "BURSTTYPE_NORMAL", "!burst_single_request", "n_burst_taken == 0", "n_burst_total == n_burst",
                      "!previewIsVideoMode", "!raw_todo",
                      "!camera_settings.has_iso", '"talkman".equals(Build.DEVICE)', '"0".equals(cameraIdS)',
                      "SESSIONTYPE_NORMAL", '"flash_off".equals(camera_settings.flash_value)',
                      "!LumiaWindowsArc.richCaptureActive", "!LumiaWindowsArc.fnfActive",
                      "!LumiaWindowsArc.enabled(context)"):
            self.assertIn(token,submit)
        self.assertIn("trace.sequence >= 0",s)
        self.assertIn("trace.sequence == failure.getSequenceId()",s)
        self.assertIn("trace.sequence == sequenceId",s)
        close=s.split("private Object closeCaptureSession(PrimaryRefresh preserve) {",1)[1].split("return primarySetupEpoch;",1)[0]
        self.assertIn("lumiaNrExposureTrace = null;",close)
        self.assertIn("private Object closeCaptureSession() { return closeCaptureSession(null); }",s)
if __name__=='__main__': unittest.main()
