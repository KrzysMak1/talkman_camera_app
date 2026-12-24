"""Source and actual extracted scalar Java cache/bracket contracts.

No Android stubs, app execution, camera, images or service. Substitute only
external metadata/manual/range reads with neutral scalars and compile the
actual source branch and existing ISO selection arithmetic together.
"""
from hashlib import sha1
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
CONTROLLER = (ROOT / 'app/src/main/java/net/sourceforge/opencamera/cameracontroller/CameraController2.java').read_text()
CACHE = CONTROLLER.split('private void updateCachedCaptureResult(CaptureResult result) {',1)[1]
ISO = CACHE.split('if( modified_from_camera_settings ) {',2)[1]
BRACKET = CONTROLLER.split('private void takePictureBurstBracketing() {',1)[1].split('private void takePictureBurst()',1)[0]
OLD = ('capture_result_has_iso = true;\n'
       '                capture_result_iso = result.get(CaptureResult.SENSOR_SENSITIVITY);')
NEW = ('capture_result_iso = result.get(CaptureResult.SENSOR_SENSITIVITY);\n'
       '                capture_result_has_iso = capture_result_iso > 0;')
BASE = '2866214a92d3ba4ed72e599bf02045df477e6dcb'


def blob(source):
    b = source.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode() + b).hexdigest()


def ordered(source,*needles):
    end=0
    for needle in needles:
        at=source.find(needle,end)
        assert at>=0, f'missing/out-of-order: {needle}'
        end=at+len(needle)


def scalar_source(source):
    # Only comments are discarded. The cache's actual conditions/assignments
    # and bracket's actual selection/clamp remain, external reads substituted.
    source=re.sub(r'/\*.*?\*/','',source,flags=re.S)
    return re.sub(r'//[^\n]*','',source)


HARNESS = r'''public final class BracketIsoContract {
    static int checks, failures;
    static String first;
    static final class State {
        boolean capture_result_has_iso;
        int capture_result_iso;
        State(boolean has,int raw) { capture_result_has_iso=has; capture_result_iso=raw; }
        void update(boolean modified_from_camera_settings, Integer sample) {
            ACTUAL_CACHE
        }
        int bracket(boolean manual,int manualIso,int lower,int upper) {
            ACTUAL_SELECT
            return iso;
        }
    }
    static void check(boolean ok,String label) {
        checks++;
        if(!ok) { failures++; if(first==null) first=label; }
    }
    public static void main(String[] args) {
        Integer[] samples={null,Integer.MIN_VALUE,-10,-1,0,1,90,100,800,3200,Integer.MAX_VALUE};
        int[][] ranges={{1,1},{100,3200},{50,400},{1000,3200},{1,Integer.MAX_VALUE},{Integer.MAX_VALUE,Integer.MAX_VALUE}};
        for(boolean priorHas:new boolean[]{false,true})
            for(int priorRaw:new int[]{Integer.MIN_VALUE,-1,0,1,100,800,Integer.MAX_VALUE})
                for(boolean frozen:new boolean[]{false,true})
                    for(Integer sample:samples) {
                        State s=new State(priorHas,priorRaw);
                        s.update(frozen,sample);
                        // Independent state oracle; preserve exact raw received and
                        // explicit prior freeze (including deliberately unavailable).
                        boolean eligible=frozen ? priorHas : sample!=null && sample>0;
                        int raw=frozen || sample==null ? priorRaw : sample;
                        check(s.capture_result_has_iso==eligible,
                              "cache eligibility prior="+priorHas+" frozen="+frozen+" sample="+sample);
                        check(s.capture_result_iso==raw,"raw cache passthrough/absence/freeze");
                        for(boolean manual:new boolean[]{false,true})
                            for(int configured:new int[]{1,90,200,800,3200,Integer.MAX_VALUE})
                                for(int[] r:ranges) {
                                    long desired=manual ? configured : eligible ? raw : 800;
                                    // Oracle uses piecewise comparison, not production Math calls.
                                    int expected=desired<r[0] ? r[0] : desired>r[1] ? r[1] : (int)desired;
                                    check(s.bracket(manual,configured,r[0],r[1])==expected,
                                          "bracket manual="+manual+" sample="+sample+" expected="+expected);
                                }
                    }
        State s=new State(false,0);
        s.update(false,640); check(s.capture_result_has_iso&&s.bracket(false,200,100,3200)==640,"valid preview");
        s.update(false,0); check(!s.capture_result_has_iso&&s.capture_result_iso==0&&s.bracket(false,200,100,3200)==800,"zero after valid must use existing fallback");
        check(s.bracket(true,200,100,3200)==200,"manual remains priority");
        s.update(false,null); check(!s.capture_result_has_iso&&s.capture_result_iso==0,"missing after invalid no resurrection");
        s.update(true,2000); check(!s.capture_result_has_iso&&s.capture_result_iso==0,"modified burst does not replace unavailable baseline");
        s.update(false,1000); check(s.capture_result_has_iso&&s.bracket(false,200,100,3200)==1000,"valid preview restored");
        s.update(true,-1); check(s.capture_result_has_iso&&s.bracket(false,200,100,3200)==1000,"modified burst does not overwrite prior valid preview");
        s.update(false,null); check(!s.capture_result_has_iso&&s.capture_result_iso==1000&&s.bracket(false,200,100,3200)==800,"absent metadata clears eligibility, not raw diagnostic");
        System.out.println("Actual Java bracket ISO scalar checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''


class LumiaBracketIso(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(CONTROLLER.count(NEW),1)
        self.assertEqual(CONTROLLER.count(OLD),0)

    def test_existing_freeze_absence_and_exposure_policy(self):
        ordered(CACHE,'if( modified_from_camera_settings ) {',
                "// don't update capture results!",
                'else if( result.get(CaptureResult.SENSOR_SENSITIVITY) != null ) {',
                'capture_result_iso = result.get(CaptureResult.SENSOR_SENSITIVITY);',
                'else {\n                capture_result_has_iso = false;',
                'if( modified_from_camera_settings ) {',
                'else if( result.get(CaptureResult.SENSOR_EXPOSURE_TIME) != null ) {',
                'capture_result_exposure_time = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);',
                'if( camera_settings.has_iso && camera_settings.exposure_time > Math.min(max_preview_exposure_time_c, 1000000000L/12) )',
                'capture_result_exposure_time = camera_settings.exposure_time;',
                'if( capture_result_exposure_time <= 0 ) {',
                'capture_result_has_exposure_time = false;')
        self.assertIn('public int captureResultIso() {\n        return capture_result_iso;',CONTROLLER)
        self.assertIn('public boolean captureResultHasIso() {\n        return capture_result_has_iso;',CONTROLLER)
        self.assertIn('modified_from_camera_settings = true;',BRACKET)
        completed=CONTROLLER.split('private void handleCaptureCompleted(CameraCaptureSession session, CaptureResult result)',1)[1]
        ordered(completed,'test_capture_results++;','modified_from_camera_settings = false;')
        self.assertIn('previewCaptureCallback.updateCachedCaptureResult(result);',CONTROLLER)
        self.assertIn('updateCachedCaptureResult(result);\n            handleFaceDetection(result);',CONTROLLER)

    def test_existing_actual_request_and_fallback_unchanged(self):
        ordered(BRACKET,'stillBuilder.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF);',
                'Range<Integer> iso_range = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE);',
                'if( iso_range == null ) {','int iso = 800;',
                'if( camera_settings.has_iso )','iso = camera_settings.iso;',
                'else if( capture_result_has_iso )','iso = capture_result_iso;',
                'iso = Math.max(iso, iso_range.getLower());','iso = Math.min(iso, iso_range.getUpper());',
                'stillBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, iso );',
                'if( lumia_plan != null ) lumiaPlanFrame(stillBuilder, lumia_plan[1], iso_range);',
                'if( lumia_plan != null ) lumiaPlanFrame(stillBuilder, lumia_plan[0], iso_range);',
                'if( lumia_plan != null ) lumiaPlanFrame(stillBuilder, lumia_plan[2], iso_range);')
        plan=CONTROLLER.split('private void lumiaPlanFrame(',1)[1].split('private void takePictureBurstBracketing()',1)[0]
        self.assertIn('b.set(CaptureRequest.SENSOR_SENSITIVITY, Math.max(iso_range.getLower(), Math.min(iso_range.getUpper(), f.iso)));',plan)
        noise=CONTROLLER.split('else if( burst_for_noise_reduction ) {',1)[1]
        ordered(noise,'n_burst = 4;', 'if( capture_result_has_iso && capture_result_has_exposure_time ) {',
                'HDRProcessor.sceneIsLowLight(capture_result_iso, capture_result_exposure_time)')
        self.assertIn('lumia_ambient_iso <= 0',CONTROLLER)
        self.assertIn('lumia_ambient_exposure > 0 && lumia_ambient_iso > 0',CONTROLLER)

    def test_actual_extracted_java_cache_and_bracket(self):
        source='if( modified_from_camera_settings ) {'+ISO
        cache=scalar_source(source).replace('result.get(CaptureResult.SENSOR_SENSITIVITY)','sample')
        self.assertNotIn('CaptureResult',cache)
        select='int iso = 800;'+BRACKET.split('int iso = 800;',1)[1].split('stillBuilder.set(CaptureRequest.SENSOR_SENSITIVITY, iso );',1)[0]
        select=scalar_source(select).replace('camera_settings.has_iso','manual').replace('camera_settings.iso','manualIso').replace('iso_range.getLower()','lower').replace('iso_range.getUpper()','upper')
        with tempfile.TemporaryDirectory(prefix='lumia-bracket-iso-') as d:
            path=Path(d)/'BracketIsoContract.java'
            path.write_text(HARNESS.replace('ACTUAL_CACHE',cache).replace('ACTUAL_SELECT',select))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(path)],check=True)
            cp=subprocess.run(['java','-cp',d,'BracketIsoContract'],capture_output=True,text=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stdout+cp.stderr)
            self.assertIn('failures=0',cp.stdout)

if __name__ == '__main__':
    unittest.main()
