"""Pure neutral Java extraction of offerRawBurst (no Android or renderer runtime).

The stand-ins record packet-maker calls and source-image ownership. The complete
production method runs unchanged in Java; no pixel access, native execution,
camera, file descriptors, IPC or protected algorithms are simulated.
"""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[2]
ARC = (ROOT / 'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE = '8b1388f5b2edc9bd77e73f7dcc40df1d36165cbe'
OLD = '        for (int i = 0; i < images.size(); i++) list.add(makePacket(images.get(i), results.get(i), cameraId, s));'
NEW = '''        boolean valid = images.size() == 3 && results.size() == 3;
        long previousTimestamp = 0;
        for (int i = 0; valid && i < 3; i++) {
            Image image = images.get(i);
            CaptureResult result = results.get(i);
            long timestamp = image != null ? image.getTimestamp() : 0;
            Long metadataTimestamp = result != null ? result.get(CaptureResult.SENSOR_TIMESTAMP) : null;
            valid = timestamp > previousTimestamp && metadataTimestamp != null && timestamp == metadataTimestamp;
            previousTimestamp = timestamp;
        }
        if (valid) {
            for (int i = 0; i < images.size(); i++) list.add(makePacket(images.get(i), results.get(i), cameraId, s));
        } else {
            Log.w(TAG, "HDR_FALLBACK capture=" + s + " invalid RAW bracket identity");
        }'''

def blob(s):
    b = s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode() + b).hexdigest()

def offer_method():
    start = ARC.index('    public static void offerRawBurst(')
    end = ARC.index('\n    private static Packet makePacket(', start)
    return ARC[start:end]

HARNESS = r'''
import java.util.*;

public final class HdrRawIdentityContract {
    static final Object lock = new Object();
    static final Map<Long,List<Packet>> bursts = new HashMap<>();
    static final String TAG = "HDR";
    static long serial = 15;
    static final List<Packet> calls = new ArrayList<>();
    static int checks, failures, logCount, sourceCloses;
    static String first;
    static final class Image {
        final long ts;
        Image(long ts) { this.ts=ts; }
        long getTimestamp() { return ts; }
        void close() { ++sourceCloses; }
    }
    static final class CaptureResult {
        static final Object SENSOR_TIMESTAMP = new Object();
        final Long ts;
        CaptureResult(Long ts) { this.ts=ts; }
        Long get(Object key) {
            if (key != SENSOR_TIMESTAMP) throw new AssertionError("unexpected metadata key");
            return ts;
        }
    }
    static final class Packet {
        final Image image;
        final CaptureResult result;
        final String camera;
        final long capture;
        Packet(Image i, CaptureResult r, String c, long s) {
            image=i; result=r; camera=c; capture=s;
        }
    }
    static final class Log {
        static int w(String tag, String message) { ++logCount; return 0; }
    }
    static Packet makePacket(Image image, CaptureResult result, String cameraId, long s) {
        Packet p = new Packet(image,result,cameraId,s);
        calls.add(p);
        return p;
    }
    ACTUAL_METHOD
    static List<Image> images(long... values) {
        List<Image> a=new ArrayList<>();
        for(long n:values) a.add(new Image(n));
        return a;
    }
    static List<CaptureResult> results(Long... values) {
        List<CaptureResult> a=new ArrayList<>();
        for(Long n:values) a.add(new CaptureResult(n));
        return a;
    }
    static void check(boolean ok,String label) {
        checks++;
        if(!ok) {
            failures++;
            if(first==null) first=label;
        }
    }
    static void run(String name,List<Image> images,List<CaptureResult> results,boolean valid) {
        calls.clear(); bursts.clear(); logCount=0; sourceCloses=0;
        List<Image> inputImages=new ArrayList<>(images);
        List<CaptureResult> inputResults=new ArrayList<>(results);
        try {
            offerRawBurst(images,results,"0");
        } catch(RuntimeException e) {
            check(false,name+" threw "+e);
            return;
        }
        List<Packet> selected=bursts.get(serial);
        check(bursts.size()==1 && selected!=null,name+" publish under existing serial");
        check(calls.size()==(valid?3:0),name+" packet allocations");
        check(selected!=null && selected.size()==(valid?3:0),name+" fallback empty or original 3");
        check(logCount==(valid?0:1),name+" invalid diagnostic only");
        check(sourceCloses==0 && images.equals(inputImages) && results.equals(inputResults),
              name+" caller ownership/list preserved");
        if(valid && calls.size()==3 && selected!=null && selected.size()==3) {
            for(int i=0;i<3;i++) {
                Packet p=selected.get(i);
                check(p==calls.get(i) && p.image==images.get(i) && p.result==results.get(i)
                      && p.capture==serial && p.camera.equals("0"),name+" exact frame/order "+i);
            }
        }
    }
    public static void main(String[] args) {
        run("valid",images(10,20,30),results(10L,20L,30L),true);
        run("minimum/large",images(1,2,Long.MAX_VALUE),results(1L,2L,Long.MAX_VALUE),true);
        run("duplicate",images(10,10,30),results(10L,10L,30L),false);
        run("reverse",images(30,20,10),results(30L,20L,10L),false);
        run("wrong order",images(10,30,20),results(10L,30L,20L),false);
        run("zero",images(0,20,30),results(0L,20L,30L),false);
        run("negative",images(-1,20,30),results(-1L,20L,30L),false);
        for(int i=0;i<3;i++) {
            List<Image> im=images(10,20,30);
            List<CaptureResult> res=results(10L,20L,30L);
            res.set(i,new CaptureResult(im.get(i).ts+1));
            run("mismatch "+i,im,res,false);
            res=results(10L,20L,30L);
            res.set(i,null);
            run("null result "+i,im,res,false);
            res=results(10L,20L,30L);
            res.set(i,new CaptureResult(null));
            run("null timestamp "+i,im,res,false);
            res=results(10L,20L,30L);
            im.set(i,null);
            run("null image "+i,im,res,false);
        }
        // Every pair of list lengths 0..4, including equal but invalid lengths.
        for(int a=0;a<=4;a++) for(int b=0;b<=4;b++) {
            List<Image> im=new ArrayList<>();
            List<CaptureResult> res=new ArrayList<>();
            for(int i=0;i<a;i++) im.add(new Image(i+1));
            for(int i=0;i<b;i++) res.add(new CaptureResult((long)i+1));
            run("length "+a+"/"+b,im,res,a==3&&b==3);
        }
        System.out.println("Actual Java HDR offer checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaHdrRawIdentity(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,'2c4660e420d79415d2d5cbf373b0db3d43eb1f73','a1189ba6aaa209765ce3d6aabdbebb7678934f5f','e260de80f588483736a0a9165d2f73eca47647c0','bcb011794f64ce9f7d85a31fa20ec01d6bd8cf2b','d4d0c389c92f42dd785e4d1fcf0616458bc14f6b','936955963bb516ae63964de9644b15ba473357ad','faf8258ccd74b0605f3c8b8e261c0f86d22ead88','e97253d78d680daa293b885de25f734d1bee4bf0'))  # exact face / face+Artistic / face+Artistic+DNG deltas

    def test_actual_offer_method(self):
        src=HARNESS.replace('ACTUAL_METHOD',offer_method())
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'HdrRawIdentityContract.java'
            p.write_text(src)
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'HdrRawIdentityContract'],text=True,capture_output=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
    def test_original_consumer_fallback_and_lock(self):
        m=offer_method()
        self.assertIn('synchronized (lock) { s = serial; }',m)
        self.assertIn('synchronized (lock) {\n            bursts.put(s, list);\n            lock.notifyAll();\n        }',m)
        consumer=ARC.split('public static byte[] processHdr(',1)[1].split('public static void offerLowLightBurst(',1)[0]
        self.assertIn('if (list == null || list.size() != 3)',consumer)
        self.assertIn('Packet[] ordered = {list.get(1), list.get(0), list.get(2)};',consumer)
        self.assertIn('for (Packet q : list) close(q);',consumer)
        self.assertIn('return null;',consumer)

if __name__ == '__main__':
    unittest.main()
