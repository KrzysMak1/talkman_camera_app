# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib,subprocess,tempfile,unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
class TestExposure(unittest.TestCase):
    def test_snapshot(self):
        java="""package net.sourceforge.opencamera.cameracontroller;
public class Probe {
  static int checks=0;
  static void check(boolean b){checks++;if(!b)throw new AssertionError();}
  public static void main(String[] args) {
    for(int iso:new int[]{50,100,800,3200})for(long exp:new long[]{1000,10000000,1000000000}){
      LumiaPreviewExposure p=LumiaPreviewExposure.create(iso,exp,10,100,1,true);
      check(p!=null&&p.iso==iso&&p.exposureNs==exp&&p.generation==1&&p.scanning);
      check(p.fresh(100));check(p.fresh(750000100L));
      check(!p.fresh(750000101L));check(!p.fresh(99));
      check(p.receivedAfter(100));check(p.receivedAfter(99));
      check(!p.receivedAfter(101));check(!p.receivedAfter(0));
    }
    check(LumiaPreviewExposure.create(0,1000,10,100,1,false)==null);
    check(LumiaPreviewExposure.create(100,0,10,100,1,false)==null);
    check(LumiaPreviewExposure.create(100,1000,0,100,1,false)==null);
    check(LumiaPreviewExposure.create(100,1000,10,0,1,false)==null);
    System.out.println("coherent preview snapshot checks="+checks);
  }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp);(tmp/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java'),str(SRC/'cameracontroller/LumiaPreviewExposure.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.cameracontroller.Probe'],check=True)
    def test_actual_binding(self):
        c=(SRC/'cameracontroller/CameraController2.java').read_text()
        ui=(SRC/'ui/DrawPreview.java').read_text()
        self.assertEqual(c.count('persist.debug.lumia.coherent_preview_exposure'),1)
        self.assertIn('if (coherentExposureOverlay && request.getTag() == null)',c)
        self.assertIn('session == captureSession',c)
        self.assertNotIn('getTargets()',c)  # hidden API, absent from the public SDK
        self.assertIn('result.getFrameNumber() > lastCoherentPreviewFrame',c)
        for tag in ('SENSOR_TIMESTAMP','SENSOR_SENSITIVITY','SENSOR_EXPOSURE_TIME','CONTROL_AE_STATE'):
            self.assertIn('result.get(CaptureResult.'+tag+')',c)
        self.assertIn('coherentPreviewExposure = LumiaPreviewExposure.create(',c)
        self.assertIn('clearCoherentPreviewExposure();\n                        captureSession = session;',c)
        self.assertIn('clearCoherentPreviewExposure();\n                captureSession = null;',c)
        self.assertIn('clearCoherentPreviewExposure();\n                            captureSession = null;',c)
        self.assertIn('!LumiaWindowsArc.enabled(context)',c)
        self.assertIn('isCoherentPreviewExposureEnabled()',ui)
        self.assertIn('getCoherentPreviewExposure(nowNs)',ui)
        self.assertIn('preview.getISOString(pair.iso)',ui)
        self.assertIn('preview.getExposureTimeString(pair.exposureNs)',ui)
        self.assertIn('!displayedCoherentExposure.fresh(nowNs)',ui)
        self.assertIn('pair.generation != displayedCoherentExposure.generation',ui)
        self.assertIn('coherentPreviewGeneration++',c)
        callback=c.rsplit('public void onCaptureCompleted(@NonNull CameraCaptureSession session, @NonNull CaptureRequest request, @NonNull TotalCaptureResult result) {',1)[1]
        self.assertTrue(callback.lstrip().startswith('// Receipt time'))
        self.assertLess(callback.index('final long coherentReceiptNs = coherentExposureOverlay ? SystemClock.elapsedRealtimeNanos() : 0L;'),
                        callback.index('synchronized (background_camera_lock)'))
        self.assertIn('timestamp, coherentReceiptNs, coherentPreviewGeneration',callback)
        self.assertIn('camera_controller == null || !show_iso_pref || preview.isVideo()) clearCoherentDisplay()',ui)
        self.assertIn('CameraController2 coherent = !preview.isVideo() &&',ui)
        self.assertIn('WeakReference<CameraController2> coherentDisplayController',ui)
        self.assertIn('pair.receivedAfter(coherentDisplayStartedNs)',ui)
        self.assertIn('coherentDisplayStartedNs = nowNs',ui)
        clear=ui.split("private void clearCoherentDisplay() {",1)[1].split("}",1)[0]
        self.assertIn("if (coherentDisplayController == null) return;",clear)
        self.assertIn("ae_started_scanning_ms = -1;",clear)
        self.assertIn("if (newCoherentDisplay || pair == null || coherentGenerationChanged || displayedCoherentExpired)\n                    ae_started_scanning_ms = -1;",ui)
        self.assertIn('camera_controller.captureResultHasIso()',ui)
        self.assertIn('camera_controller.captureResultHasExposureTime()',ui)
if __name__=='__main__':unittest.main()
