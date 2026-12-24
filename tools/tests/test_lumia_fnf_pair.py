"""Actual FnF composition gate and source route; neutral pure Java only.

Compile the verbatim production boolean expression in a scalar harness with
frames containing only metadata and a non-null ownership marker. No Android
classes, camera, RAW, descriptor operations, renderer or mock backend.
"""
from hashlib import sha1
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/net/sourceforge/opencamera'
ARC = (JAVA / 'LumiaWindowsArc.java').read_text()
CONTROLLER = (JAVA / 'cameracontroller/CameraController2.java').read_text()
RENDER = ARC.split('private static byte[] renderOne(Context context, byte[] jpeg)',1)[1]
OLD = ('if (flashConfirmed && !nf.failed && nf.fd != null && nf.camera == p.camera '
       '&& nf.width == p.width && nf.height == p.height) {')
NEW = ('if (flashConfirmed && !nf.failed && nf.fd != null && nf.camera == p.camera '
       '&& nf.width == p.width && nf.height == p.height\n'
       '                        && nf.rawNs > 0 && p.rawNs > 0 && nf.rawNs != p.rawNs\n'
       '                        && nf.exposureNs > 0 && p.exposureNs > 0\n'
       '                        && nf.sensitivity > 0 && p.sensitivity > 0) {')

def blob(text):
    b = text.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode() + b).hexdigest()

def ordered(source,*needles):
    end=0
    for needle in needles:
        at=source.find(needle,end)
        assert at>=0, f'missing/out-of-order: {needle}'
        end=at+len(needle)

HARNESS=r'''public final class FnfPairContract {
    static int checks;
    static final class Frame {
        long rawNs, exposureNs;
        int sensitivity, camera, width=5344, height=3744;
        boolean failed;
        Object fd=new Object();
        Frame(long ns,long et,int iso) { rawNs=ns; exposureNs=et; sensitivity=iso; }
    }
    static void check(boolean ok,String message) {
        checks++;
        if(!ok) throw new AssertionError(message);
    }
    static boolean production(boolean flashConfirmed, Frame nf, Frame p) {
        return ACTUAL_PREDICATE;
    }
    public static void main(String[] args) {
        long[] time={Long.MIN_VALUE,-1,0,1,2,1000000000L,Long.MAX_VALUE};
        long[] exposure={Long.MIN_VALUE,-1,0,1,Long.MAX_VALUE};
        int[] iso={Integer.MIN_VALUE,-1,0,1,Integer.MAX_VALUE};
        for(long a:time) for(long b:time)
            for(long x:exposure) for(long y:exposure)
                for(int i:iso) for(int j:iso) {
                    Frame nf=new Frame(a,x,i), p=new Frame(b,y,j);
                    // Independent truth table: a valid pair has two distinct
                    // positive times and all four genuine matched metadata markers.
                    boolean expected=a>0 && b>0 && a!=b && x>0 && y>0 && i>0 && j>0;
                    check(production(true,nf,p)==expected,
                          "FnF exact pair a="+a+" b="+b+" et="+x+"/"+y+" iso="+i+"/"+j);
                }
        for(boolean flash:new boolean[]{false,true})
            for(boolean failed:new boolean[]{false,true})
                for(boolean hasFd:new boolean[]{false,true})
                    for(int refCamera:new int[]{0,1})
                        for(int stillCamera:new int[]{0,1})
                            for(int refW:new int[]{5344,2592})
                                for(int stillW:new int[]{5344,2592})
                                    for(int refH:new int[]{3744,1944})
                                        for(int stillH:new int[]{3744,1944}) {
                                            Frame nf=new Frame(8,10,20),p=new Frame(9,10,20);
                                            nf.camera=refCamera;p.camera=stillCamera;
                                            nf.width=refW;p.width=stillW;
                                            nf.height=refH;p.height=stillH;
                                            nf.failed=failed;if(!hasFd)nf.fd=null;
                                            boolean old=flash&&!failed&&hasFd&&refCamera==stillCamera&&refW==stillW&&refH==stillH;
                                            check(production(flash,nf,p)==old,"preserve existing eligibility");
                                            nf.rawNs=9;p.rawNs=8;
                                            check(production(flash,nf,p)==old,"preserve reverse cadence");
                                            nf.rawNs=p.rawNs;
                                            check(!production(flash,nf,p),"reject same frame");
                                        }
        System.out.println("Actual Java FnF predicate checks PASS: "+checks);
    }
}
'''

class LumiaFnfPair(unittest.TestCase):
    def test_exact_only_production_guard_change(self):
        self.assertEqual(ARC.count(NEW),1)
        # Recognize only the separately reviewed two-line ISO eligibility delta.
        old_iso=('capture_result_has_iso = true;\n'
                 '                capture_result_iso = result.get(CaptureResult.SENSOR_SENSITIVITY);')
        new_iso=('capture_result_iso = result.get(CaptureResult.SENSOR_SENSITIVITY);\n'
                 '                capture_result_has_iso = capture_result_iso > 0;')
        self.assertEqual(CONTROLLER.count(new_iso),1)
        self.assertEqual(CONTROLLER.count(old_iso),0)
    def test_real_metadata_markers_are_exact(self):
        make=ARC.split('private static Packet makePacket(Image image, CaptureResult result, String cameraId, long s, int targetIso)',1)[1].split('public static final String PREF_DYNAMIC_FLASH',1)[0]
        ordered(make,'Packet p = new Packet();','Long exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);',
                'Integer iso = result.get(CaptureResult.SENSOR_SENSITIVITY);',
                'Long ts = result.get(CaptureResult.SENSOR_TIMESTAMP);',
                'exposure <= 0 || iso <= 0','p.fd = rawFile("lumia-arc-raw");',
                '.putInt(plane_bytes).putLong(ts).putInt(0).putInt(ispGainQ8);',
                'p.rawNs = ts;','if (ts == image.getTimestamp()) {',
                'p.exposureNs = exposure;', 'p.sensitivity = iso;')
        self.assertEqual(len(re.findall(r'\.exposureNs\s*=',ARC)),1)
        self.assertEqual(len(re.findall(r'\.sensitivity\s*=',ARC)),1)
        self.assertEqual(len(re.findall(r'\.rawNs\s*=',ARC)),2)
        self.assertIn('if (strictRawMatch\n                && (timestamp == null || timestamp <= 0 || timestamp != image.getTimestamp()))',ARC)
        self.assertIn('if (ns == null || ns <= 0 || ns != image.getTimestamp() || frame <= 0) return false;',ARC)
    def test_both_actual_producers_and_single_fallback_remain(self):
        self.assertIn('beforeStill ? serial + 1 : serial',ARC)
        self.assertIn('boolean matched = !ordered || image.getTimestamp() == fnfResultTimestamp(result);',CONTROLLER)
        self.assertIn('ordered, ordered || windowsFlashSchedule',CONTROLLER)
        ordered(CONTROLLER.split('Lumia: the AIS AEC arms the strobe',1)[1],
                'captureSession.capture(capture, previewCaptureCallback, handler);',
                'captureSession.capture(lumia_fnf_request, lumiaFnfCallback, handler);')
        ordered(RENDER,'packets.remove(s);','nf = noFlash.remove(s);',
                'if (p == null || p.failed || p.fd == null) { close(nf);',
                'boolean flashConfirmed = (!nf.requireFired && !flag("persist.debug.lumia.flash_guard")) || (p.flashFired && !nf.flashFired);',
                'new Packet[]{nf, p}, 2, "FNF", s, start',
                'if (r != null) { close(p); return r; }',
                '} finally {\n                close(nf);','Packet cropped = null;',
                'cropPacket(p, 368, 3008)','arcZoom ? callZoom(src, out, p.zoom, jw, jh) : call(src, out)',
                'if (status != 0) {','return jpeg;','close(p);')
        self.assertIn('c.rawNs = p.rawNs; c.face = LumiaFaceHint.crop(p.face, p.height, top, rows);',ARC)
    def test_actual_production_java_predicate(self):
        # Compile exact expression removed from the real FnF gate unchanged.
        matches = re.findall(r'if \((flashConfirmed && !nf\.failed.*?)[)] \{\n\s*byte\[\] r = runMulti\(context, jpeg, new Packet\[\]\{nf, p\}',RENDER,re.S)
        self.assertEqual(len(matches),1)
        with tempfile.TemporaryDirectory(prefix='lumia-fnf-java-') as d:
            path=Path(d)/'FnfPairContract.java'
            path.write_text(HARNESS.replace('ACTUAL_PREDICATE',matches[0]))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(path)],check=True)
            cp=subprocess.run(['java','-cp',d,'FnfPairContract'],capture_output=True,text=True)
            self.assertEqual(cp.returncode,0,cp.stdout+cp.stderr)
            self.assertIn('Actual Java FnF predicate checks PASS:',cp.stdout)
            print(cp.stdout.strip())

if __name__ == '__main__':
    unittest.main()
