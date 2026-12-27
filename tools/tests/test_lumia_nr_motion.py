#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compile ordinary positive tests for actual helper and extracted NR gate."""
from pathlib import Path
import subprocess
import tempfile
import unittest
import shutil

ROOT=Path(__file__).resolve().parents[2]
JAVA=ROOT/'app/src/main/java/net/sourceforge/opencamera'

class MotionNrTest(unittest.TestCase):
    def test_actual_normal_nr_gate_and_sensor_helper(self):
        helper=JAVA/'LumiaNrMotion.java'
        controller=(JAVA/'cameracontroller/CameraController2.java').read_text()
        preview=(JAVA/'preview/Preview.java').read_text()
        # Bind to the actual sensor event time, not wall time or UI time.
        self.assertIn('lumiaNrMotion.sample(event.timestamp, event.values[0], event.values[1], event.values[2]);',preview)
        self.assertIn('((CameraController2) camera_controller).setLumiaNrMotion(lumiaNrMotion);',preview)
        reset_line='if( lumiaNrMotion != null ) lumiaNrMotion.reset();'
        self.assertEqual(preview.count(reset_line),2)
        camera_opened=preview[preview.index('    private void cameraOpened() {'):]
        installed=camera_opened.index('        if( camera_controller != null ) {')
        opening_reset=camera_opened.index(reset_line,installed)
        self.assertLess(installed,opening_reset)
        self.assertLess(opening_reset,camera_opened.index('            setCameraDisplayOrientation();'))
        close_camera=preview[preview.index('    private void closeCamera(boolean async,'):]
        self.assertLess(close_camera.index(reset_line),close_camera.index('        removePendingContinuousFocusReset();'))
        self.assertIn('Preview.this.camera_controller = camera_controller;\n                    cameraOpened();',preview)
        self.assertLess(preview.index('this.camera_controller = openCameraCore(cameraId, cameraIdSPhysical);'),preview.index('cameraOpened();',preview.index('this.camera_controller = openCameraCore(cameraId, cameraIdSPhysical);')))
        self.assertIn('if( lumiaNrMotion != null && !app_is_paused && camera_controller != null )',preview)
        self.assertIn('LumiaWindowsArc.flag("persist.debug.lumia.nr_motion_cap")',preview)
        self.assertIn('private volatile LumiaNrMotion lumiaNrMotion;',controller)
        # Compile identical actual production gate with neutral existing states.
        start=controller.index('                            final LumiaNrMotion nrMotion = lumiaNrMotion;')
        # Stop at the actual motion conditional's closing brace. Later independent
        # thermal planning shares this native branch but not the motion fixture.
        opening=controller.index('{',controller.index('if( nrMotion != null',start))
        depth,end=1,opening+1
        while depth:
            depth += (controller[end]=='{') - (controller[end]=='}')
            end += 1
        gate=controller[start:end]
        native=controller[controller.index('else if( burst_for_noise_reduction )'):end]
        thermal=controller.index('if( nrThermalStatus >= 0',end)
        self.assertLess(end,thermal)
        self.assertNotIn('LumiaNrThermal.',gate)
        self.assertIn('if( HDRProcessor.sceneIsLowLight(capture_result_iso, capture_result_exposure_time) )',native)
        self.assertIn('n_burst = noise_reduction_low_light ? N_IMAGES_NR_DARK_LOW_LIGHT : N_IMAGES_NR_DARK;',native)
        self.assertIn('if( nrMotion != null',gate)
        self.assertEqual(controller.count('nrMotion.capFrames('),1)
        with tempfile.TemporaryDirectory() as d:
            d=Path(d); java=d/'GateTest.java'
            java.write_text('''package net.sourceforge.opencamera;
public class GateTest {
 static final int N_IMAGES_NR_DARK_LOW_LIGHT=15, N_IMAGES_NR_DARK=8;
 static int checks;
 static void eq(int wanted,int given){checks++;if(wanted!=given)throw new AssertionError(wanted+" != "+given);}
 static class Build { static String DEVICE="talkman"; }
 static class SystemClock {static long now; static long elapsedRealtimeNanos(){return now;}}
 static class LumiaWindowsArc { static boolean richCaptureActive,fnfActive,arc; static boolean enabled(Object c){return arc;} }
 static class Settings { boolean has_iso; String flash_value="flash_off"; }
 enum BurstType {BURSTTYPE_NORMAL,BURSTTYPE_EXPO,BURSTTYPE_CONTINUOUS}
 enum SessionType {SESSIONTYPE_NORMAL,SESSIONTYPE_HIGH_SPEED}
 LumiaNrMotion lumiaNrMotion;
 boolean noise_reduction_low_light=true,previewIsVideoMode,raw_todo,continuing_fast_burst;
 String cameraIdS="0";
 Object context=new Object();
 Settings camera_settings=new Settings();
 BurstType burst_type=BurstType.BURSTTYPE_NORMAL;
 SessionType sessionType=SessionType.SESSIONTYPE_NORMAL;
 void opened(){'''+camera_opened[opening_reset:opening_reset+len(reset_line)]+'''}
 int count(){int n_burst=noise_reduction_low_light?N_IMAGES_NR_DARK_LOW_LIGHT:N_IMAGES_NR_DARK;
'''+gate+'''return n_burst;}
 static LumiaNrMotion moving(long t){LumiaNrMotion a=new LumiaNrMotion(); a.sample(t,0,0,9.8f);a.sample(t+200000000,1,0,9.8f);a.sample(t+400000000,2,0,9.8f);return a;}
 public static void main(String[] args){
  long t=1000000000L;SystemClock.now=t+400000000;
  GateTest g=new GateTest(); eq(15,g.count());
  g.lumiaNrMotion=new LumiaNrMotion(); eq(15,g.count());
  // Stable normal samples: no claim of tripod, leave legacy plan untouched.
  for(int i=0;i<5;i++)g.lumiaNrMotion.sample(t+100000000L*i,0.01f*i,0,9.8f);
  eq(15,g.count());
  // A single movement sample is evidence below the two-sample confidence gate.
  g.lumiaNrMotion=new LumiaNrMotion();g.lumiaNrMotion.sample(t,0,0,9.8f);g.lumiaNrMotion.sample(t+200000000,1,0,9.8f);eq(15,g.count());
  // One outlier (there and back) is not motion; continued shaking is.
  g.lumiaNrMotion=new LumiaNrMotion();g.lumiaNrMotion.sample(t,0,0,9.8f);g.lumiaNrMotion.sample(t+100000000,0,0,10.5f);g.lumiaNrMotion.sample(t+200000000,0,0,9.8f);eq(15,g.count());
  g.lumiaNrMotion.sample(t+300000000,0,0,10.5f);eq(8,g.count());
  g.lumiaNrMotion=moving(t);eq(8,g.count());
  g.noise_reduction_low_light=false;eq(8,g.count());g.noise_reduction_low_light=true;
  g.raw_todo=true;eq(15,g.count());g.raw_todo=false;
  g.previewIsVideoMode=true;eq(15,g.count());g.previewIsVideoMode=false;
  g.continuing_fast_burst=true;eq(15,g.count());g.continuing_fast_burst=false;
  g.camera_settings.has_iso=true;eq(15,g.count());g.camera_settings.has_iso=false;
  g.camera_settings.flash_value="flash_auto";eq(15,g.count());g.camera_settings.flash_value="flash_off";
  LumiaWindowsArc.richCaptureActive=true;eq(15,g.count());LumiaWindowsArc.richCaptureActive=false;
  LumiaWindowsArc.fnfActive=true;eq(15,g.count());LumiaWindowsArc.fnfActive=false;
  LumiaWindowsArc.arc=true;eq(15,g.count());LumiaWindowsArc.arc=false;
  g.cameraIdS="1";eq(15,g.count());g.cameraIdS="0";
  Build.DEVICE="other";eq(15,g.count());Build.DEVICE="talkman";
  g.burst_type=BurstType.BURSTTYPE_EXPO;eq(15,g.count());g.burst_type=BurstType.BURSTTYPE_NORMAL;
  g.sessionType=SessionType.SESSIONTYPE_HIGH_SPEED;eq(15,g.count());g.sessionType=SessionType.SESSIONTYPE_NORMAL;
  // Actual sensor timestamp freshness at eventual delayed burst dispatch.
  SystemClock.now=t+900000000;eq(15,g.count());
  g.lumiaNrMotion=moving(t);g.lumiaNrMotion.reset();SystemClock.now=t+400000000;eq(15,g.count());
  // Normal later valid new session can qualify again.
  long next=t+2000000000L;g.lumiaNrMotion=moving(next);SystemClock.now=next+400000000;eq(8,g.count());
  // New sample after a natural sensor pause does not reuse past motion.
  g.lumiaNrMotion.sample(next+900000000,0,0,9.8f);SystemClock.now=next+900000000;eq(15,g.count());
  // Confirmed motion must age out even with a continuously fresh sensor.
  g.lumiaNrMotion=moving(next);g.lumiaNrMotion.sample(next+600000000,2,0,9.8f);
  g.lumiaNrMotion.sample(next+800000000,2,0,9.8f);g.lumiaNrMotion.sample(next+1000000000,2,0,9.8f);
  g.lumiaNrMotion.sample(next+1200000000,2,0,9.8f);SystemClock.now=next+1200000000;eq(15,g.count());
  g.lumiaNrMotion=moving(next);SystemClock.now=next+400000000;eq(8,g.count());
  g.lumiaNrMotion=null;eq(15,g.count());
  // Ordinary rapid replacement of a controller, with still-fresh old motion:
  // the exact production cameraOpened reset must clear previous evidence.
  g.lumiaNrMotion=moving(next);SystemClock.now=next+400000000;eq(8,g.count());
  g.opened();SystemClock.now=next+450000000;eq(15,g.count());
  // Fresh observations in the new session can qualify normally.
  g.lumiaNrMotion.sample(next+450000000,0,0,9.8f);
  g.lumiaNrMotion.sample(next+550000000,1,0,9.8f);
  g.lumiaNrMotion.sample(next+650000000,2,0,9.8f);SystemClock.now=next+650000000;eq(8,g.count());
  System.out.println("actual NR gate neutral checks="+checks);
 }
}
''')
            compiler=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
            subprocess.run(compiler+['-source','8','-target','8','-Xlint:-options','-d',str(d),str(helper),str(java)],check=True)
            result=subprocess.run(['java','-cp',str(d),'net.sourceforge.opencamera.GateTest'],check=True,text=True,capture_output=True)
            self.assertIn('actual NR gate neutral checks=30',result.stdout)
            print(result.stdout.strip())

if __name__=='__main__':unittest.main()
