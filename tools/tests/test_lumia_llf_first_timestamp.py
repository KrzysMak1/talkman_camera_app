"""Actual extracted optional LLF producer control flow; no renderer or RAW pixels."""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
ARC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaWindowsArc.java').read_text()
BASE='52022cd765ffba2d8d7797f64b51ec0bf26dccb2'
OLD='''        java.util.List<Packet> packets = new java.util.ArrayList<>(2);
        long previousTimestamp = -1;'''
NEW='''        java.util.List<Packet> packets = new java.util.ArrayList<>(2);
        long previousTimestamp = 0;'''

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

def actual_method():
    start=ARC.index('    public static void offerLowLightBurst(')
    end=ARC.index('\n    static byte[] processLowLight(',start)
    return ARC[start:end]

HARNESS=r'''
import java.util.*;

public final class LLFFirstTimestampContract {
    static final Object lock=new Object();
    static final Map<Long,List<Packet>> bursts=new HashMap<>();
    static long serial;
    static List<RawImage> expected;
    static final BracketFrame[] PLAN={new BracketFrame(270),new BracketFrame(800)};
    static int checks, failures, make, close, sourceClose;
    static boolean moveSerial;
    static String first;
    static final class Image {
        final long ts;
        Image(long ts){this.ts=ts;}
        long getTimestamp(){return ts;}
        void close(){sourceClose++;}
    }
    static final class CaptureResult {
        static final Object SENSOR_TIMESTAMP=new Object();
        final Long ts;
        CaptureResult(Long ts){this.ts=ts;}
        Long get(Object key){check(key==SENSOR_TIMESTAMP,"timestamp key"); return ts;}
    }
    static final class RawImage {
        final Image image;
        final CaptureResult captureResult;
        final String cameraId="0";
        RawImage(long ts,Long result,boolean metadata){
            image=new Image(ts);
            captureResult=metadata?new CaptureResult(result):null;
        }
        Image getImage(){return image;}
        void close(){sourceClose++;}
    }
    static final class Packet {
        final Image image;
        Packet(Image i){image=i;}
    }
    static final class BracketFrame {
        final int iso;
        BracketFrame(int i){iso=i;}
    }
    static Packet makePacket(Image image,CaptureResult result,String cameraId,long cap,int iso) {
        RawImage raw=expected.get(make);
        check(raw.image==image && raw.captureResult==result && cameraId==raw.cameraId
                && cap==20 && iso==PLAN[make].iso,"maker inputs and packet order preserved");
        make++;
        if(moveSerial && make==1) serial++;
        return new Packet(image);
    }
    static void close(Packet p){check(p!=null,"existing packet cleanup");close++;}
    ACTUAL_METHOD
    static void check(boolean ok,String name){checks++;if(!ok){failures++;if(first==null)first=name;}}
    static void run(String name,RawImage a,RawImage b,boolean changed,int expectedMake,int expectedClose,boolean valid) {
        serial=20; bursts.clear();make=close=sourceClose=0; moveSerial=changed;
        expected=Arrays.asList(a,b);
        offerLowLightBurst(expected,PLAN);
        check(make==expectedMake && close==expectedClose,name+" make/close count");
        check(sourceClose==0,name+" caller retains RAW wrappers");
        if(changed) check(serial==21 && bursts.isEmpty(),name+" serial changed cleanup");
        else {
            List<Packet> result=bursts.get(20L);
            check(result!=null && bursts.size()==1,name+" original publication");
            if(result!=null){
                check(result.size()==(valid?2:0),name+" original valid/empty sentinel");
                if(valid && result.size()==2)
                    check(result.get(0).image==a.image && result.get(1).image==b.image,name+" preserved frame order");
            }
        }
    }
    static RawImage pair(long ts,Long r){return new RawImage(ts,r,true);}
    public static void main(String[] args) {
        long[] times={Long.MIN_VALUE,-1,0,1,2,7,Long.MAX_VALUE};
        Long[] meta={null,Long.MIN_VALUE,-1L,0L,1L,2L,7L,Long.MAX_VALUE};
        for(long a:times) for(Long ar:meta) for(long b:times) for(Long br:meta) {
            boolean firstValid=ar!=null && ar==a && a>0;
            boolean secondValid=firstValid && br!=null && br==b && b>a;
            run("timestamps "+a+"/"+ar+" then "+b+"/"+br,pair(a,ar),pair(b,br),false,
                secondValid?2:firstValid?1:0, firstValid&&!secondValid?1:0,secondValid);
        }
        run("missing first result",new RawImage(1,1L,false),pair(2,2L),false,0,0,false);
        run("missing second result",pair(1,1L),new RawImage(2,2L,false),false,1,1,false);
        run("serial advanced with complete pair",pair(1,1L),pair(2,2L),true,2,2,true);
        run("serial advanced with invalid second",pair(1,1L),pair(2,3L),true,1,1,false);
        System.out.println("Actual Java LLF first timestamp checks: "+checks+", failures="+failures);
        if(failures!=0) throw new AssertionError(first);
    }
}
'''

class LumiaLLFFirstTimestamp(unittest.TestCase):
    def test_exact_only_production_change(self):
        self.assertEqual(ARC.count(NEW),1)
        self.assertIn(blob(ARC.replace(NEW,OLD,1)),(BASE,'db7aab51f5141c0fd6a6571d94d8d2d27d809636','69fb7effe185a9f57ea464dc26dfe5a40f85cb61','72fec657ee412b83d426b9344212c77a3044d0d5','9e4fc56bc9316871f61ab387575ecdf75fbf6762'))  # exact crop ownership delta

    def test_actual_offer_low_light_burst(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/'LLFFirstTimestampContract.java'
            p.write_text(HARNESS.replace('ACTUAL_METHOD',actual_method()))
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
            cp=subprocess.run(['java','-cp',d,'LLFFirstTimestampContract'],capture_output=True,text=True)
            print(cp.stdout.strip())
            self.assertEqual(cp.returncode,0,cp.stderr+cp.stdout)
if __name__=='__main__':
    unittest.main()
