"""Neutral Java extraction of current app's face call guard, not face geometry/renderer."""
from pathlib import Path
from hashlib import sha1
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
ARC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE='8b1388f5b2edc9bd77e73f7dcc40df1d36165cbe'
HDR='a3963f3b907c761499565cfbc3c66e0661cc919a'
OLD='            if (arcFaceAvailable) p.face = faceOf(result, camera, w, h, ts);'
NEW='            if (arcFaceAvailable && ts > 0 && ts == image.getTimestamp()) p.face = faceOf(result, camera, w, h, ts);'

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

def actual_line():
    return next(x for x in ARC.splitlines() if 'p.face = faceOf(result, camera, w, h, ts);' in x)

HARNESS=r'''
public final class FaceRawIdentityContract {
    static boolean arcFaceAvailable;
    static int calls, checks, failures;
    static String first;
    static final class Image {
        final long stamp; Image(long v) { stamp=v; }
        long getTimestamp() { return stamp; }
    }
    static final class CaptureResult {}
    static final class Packet { Object face; }
    static final Object returnedFace = new Object();
    static Object faceOf(CaptureResult result,int camera,int w,int h,long ns) {
        ++calls;
        return returnedFace;
    }
    static Object offer(boolean available,long imageNs,Long ts) {
        arcFaceAvailable=available;
        Image image=new Image(imageNs);
        CaptureResult result=new CaptureResult();
        int camera=0,w=5344,h=3744;
        Packet p=new Packet();
        ACTUAL_LINE
        return p.face;
    }
    static void check(boolean ok,String name) {
        ++checks;
        if(!ok) { ++failures; if(first==null) first=name; }
    }
    public static void main(String[] args) {
        long[] times={Long.MIN_VALUE,-100,-1,0,1,100,Long.MAX_VALUE};
        for(boolean enabled:new boolean[]{false,true})
            for(long image:times) for(long result:times) {
                // Result timestamp non-null is an existing precondition.
                calls=0;
                Object actual=offer(enabled,image,result);
                boolean expected=enabled && image>0 && image==result;
                String caseName="enabled="+enabled+" image="+image+" result="+result;
                check(calls==(expected?1:0),caseName+" face call count");
                check(actual==(expected?returnedFace:null),caseName+" original returned face identity");
            }
        System.out.println("Actual Java face offer guard checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaFaceRawIdentity(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,HDR,'c44dd3ba1d57355c27a9c1b82443b8081f8f6c70','92498733e79345a43478dfc4c4a7479de8fd67fa','91a80f2307b14041d8db325ee45a8c4a28da268a','b190b587ef7e708f45f38621b38662573621ec07','bbb6e3a789718b3b6ff43a60c41ab21e96028637','78daa824136bb8d6d05d857733522958289279e2','383c8430b9179a40031ebdde09eca322262f73ad'))  # exact HDR+Artistic / HDR+Artistic+DNG composition
    def test_actual_face_call(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'FaceRawIdentityContract.java'
            p.write_text(HARNESS.replace('ACTUAL_LINE',actual_line()))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'FaceRawIdentityContract'],text=True,capture_output=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
    def test_current_owner_face_history_and_geometry_still_present(self):
        self.assertIn('LumiaFaceHint.unzoom(faces, width, height, zoomRatioOf(result)), width, height)',ARC)
        self.assertIn(': faceHints[camera].near(ns);',ARC)
        self.assertIn('source=" + (own ? "raw-frame" : "preview (NOT 1:1)")',ARC)
        self.assertIn('faceHints["1".equals(cameraId) ? 1 : 0].record(ns,',ARC)
        self.assertIn('arcFaceAvailable && ref.face != null && !sendFace(socket, ref)',ARC)
        self.assertIn('if (ts == image.getTimestamp()) {',ARC)

if __name__=='__main__':
    unittest.main()
