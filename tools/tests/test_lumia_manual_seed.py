# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib,subprocess,tempfile,unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
class TestSeed(unittest.TestCase):
    def test_exact_capability_range(self):
        java="""package net.sourceforge.opencamera.cameracontroller;
public class Probe {
  static int checks=0;
  static void check(boolean b){checks++;if(!b)throw new AssertionError();}
  public static void main(String[] args) {
    for(int bits=0;bits<8;bits++) for(int iso:new int[]{50,100,800,3200})
      for(long exp:new long[]{1000,10000000,1000000000}){
         LumiaPreviewExposure p=LumiaPreviewExposure.create(iso,exp,10,100,1,false);
         boolean expected=bits==7&&iso>=100&&iso<=800&&exp>=1000&&exp<=10000000;
         check(LumiaManualExposureSeed.qualifies((bits&1)!=0,(bits&2)!=0,(bits&4)!=0,
                 100,800,1000,10000000,p,100)==expected);
      }
    for(int bits=0;bits<16;bits++)
        check(LumiaManualExposureSeed.originatesAuto((bits&1)!=0,(bits&2)!=0,(bits&4)!=0,(bits&8)!=0)==(bits==15));
    LumiaPreviewExposure p=LumiaPreviewExposure.create(200,10000000,10,100,1,false);
    check(LumiaManualExposureSeed.qualifies(true,true,true,100,800,1000,10000000,p,750000100L));
    check(!LumiaManualExposureSeed.qualifies(true,true,true,100,800,1000,10000000,p,750000101L));
    check(!LumiaManualExposureSeed.qualifies(true,true,true,100,800,1000,10000000,null,100));
    System.out.println("manual seed checks="+checks);
  }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp);(tmp/'Probe.java').write_text(java)
            source=SRC/'cameracontroller'
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java'),str(source/'LumiaPreviewExposure.java'),str(source/'LumiaManualExposureSeed.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.cameracontroller.Probe'],check=True)
    def test_actual_ui_binding(self):
        c=(SRC/'cameracontroller/CameraController2.java').read_text()
        ui=(SRC/'ui/MainUI.java').read_text()
        self.assertEqual(c.count('persist.debug.lumia.manual_preview_seed'),1)
        self.assertIn('coherentExposureOverlay = coherentExposureDisplay || manualExposureSeed',c)
        self.assertIn('isCoherentPreviewExposureEnabled() || isManualExposureSeedEnabled()',c)
        s=c.split('public LumiaPreviewExposure getManualExposureSeed(',1)[1]
        for x in ('REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR','CONTROL_AE_MODE_OFF','SENSOR_INFO_SENSITIVITY_RANGE','SENSOR_INFO_EXPOSURE_TIME_RANGE','CaptureRequest.CONTROL_AE_MODE','CaptureRequest.SENSOR_SENSITIVITY','CaptureRequest.SENSOR_EXPOSURE_TIME','CaptureRequest.SENSOR_FRAME_DURATION','CaptureRequest.FLASH_MODE','LumiaManualExposureSeed.qualifies'):
            self.assertIn(x,s)
        block=ui.split('public void setupExposureUI()',1)[1]
        for x in ('!preview.isVideo()', 'old_iso.equals(CameraController.ISO_DEFAULT)', 'option.equals(manual_iso_value)', 'isManualExposureSeedEnabled()', 'getManualExposureSeed(', 'if (seed == null || preview.getCameraController() != controller || preview.isVideo()', 'R.string.lumia_manual_seed_unavailable', 'String.valueOf(seed.iso)', 'seed.exposureNs'):
            self.assertIn(x,block)
        self.assertLess(block.index('getManualExposureSeed('),block.index('editor.putString(PreferenceKeys.ISOPreferenceKey, option);'))
        self.assertIn('editor.putLong(PreferenceKeys.ExposureTimePreferenceKey, seed.exposureNs)',block)
        self.assertIn('pair.generation == coherentPreviewGeneration && pair.fresh(nowNs)',c)
        self.assertIn('isManualExposureSeedCurrent(seed, SystemClock.elapsedRealtimeNanos())',block)
        self.assertIn('request.get(CaptureRequest.CONTROL_AE_MODE)',c)
        self.assertIn('result.get(CaptureResult.CONTROL_AE_MODE)',c)
        self.assertIn('Integer.valueOf(CameraMetadata.CONTROL_AE_MODE_ON).equals(\n                                                        result.get(CaptureResult.CONTROL_AE_MODE))',c)
        self.assertIn('Integer.valueOf(CameraMetadata.CONTROL_AE_MODE_ON).equals(',c)
        self.assertIn('request.get(CaptureRequest.FLASH_MODE)',c)
        self.assertIn('Integer.valueOf(CameraMetadata.FLASH_MODE_OFF).equals(',c)
        self.assertIn('LumiaManualExposureSeed.originatesAuto(',c)
        self.assertIn('manualSeedPreviewExposure = coherentPreviewExposure;',c)
        self.assertIn('LumiaPreviewExposure pair = manualSeedPreviewExposure;',c)
        self.assertIn('if (!isManualExposureSeedEnabled() || camera_settings.has_iso ||',c)
        self.assertIn('return pair != null && isManualExposureSeedEnabled() && !camera_settings.has_iso &&',c)
        self.assertIn('lastCoherentPreviewFrame = result.getFrameNumber();\n                        manualSeedPreviewExposure = null;',c)
        settings=(SRC/'cameracontroller/Camera2Settings.java').read_text()
        actual=settings.split('if( has_iso ) {',1)[1]
        for key in ('CONTROL_AE_MODE','SENSOR_SENSITIVITY','SENSOR_EXPOSURE_TIME','SENSOR_FRAME_DURATION','FLASH_MODE'):
            self.assertIn('builder.set(CaptureRequest.'+key,actual)
        auto_flash_off=settings.split('case "flash_off":',1)[1].split('break;',1)[0]
        self.assertIn('builder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)',auto_flash_off)
        self.assertIn('builder.set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_OFF)',auto_flash_off)
        preview=(SRC/'preview/Preview.java').read_text()
        switch=preview.split('public void switchVideo(boolean during_startup, boolean change_user_pref) {',1)[1]
        self.assertIn('if( is_video != old_is_video )',switch)
        self.assertIn('this.reopenCamera();',switch)
if __name__=='__main__':unittest.main()
