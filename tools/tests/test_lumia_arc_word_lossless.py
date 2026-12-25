"""Cross-check actual App Java pack and selected native W8 decoder bit layout.

No ARC worker, firmware, native renderer, camera or proprietary payload is
executed; this is ordinary scalar Java/C compatibility verification only.
The two decoder macros below are the identical public definitions in
Device19 protocol f047b6fc7e42002d689a280a9c773d65b7a6463f and
Device24 protocol f309e0e34cfa2ec848cf85e07a18807a856dd2f0.
"""
from pathlib import Path
from hashlib import sha1
import unittest
import subprocess
import tempfile

ROOT=Path(__file__).resolve().parents[2]
HELPER=ROOT/'app/src/main/java/net/sourceforge/opencamera/LumiaArcWord.java'
BASE='5ff290412c35a086c2e3781f6141c303e656613c'
OLD='''    public static int pack(int iso, int sixths, int awbMode) {
        boolean awb ='''
NEW='''    public static int pack(int iso, int sixths, int awbMode) {
        // With the EV marker, bits 12..15 >= 2 would be decoded as AWB, not ISO.
        if (iso >= 0x2000 && iso <= 0xffff)
            return iso;
        boolean awb ='''

JAVA=r'''
import java.io.*;
import net.sourceforge.opencamera.LumiaArcWord;

public class W8Vectors {
    public static void main(String[] args) throws Exception {
        DataOutputStream out=new DataOutputStream(new BufferedOutputStream(System.out));
        int[] ev={-500,-127,-6,0,6,127,500};
        int[] awb={-1,0,1,2,4,14,15};
        for(int iso=1;iso<=0xffff;iso++)
            for(int e:ev) for(int a:awb) {
                out.writeInt(iso);
                out.writeInt(e);
                out.writeInt(a);
                out.writeInt(LumiaArcWord.pack(iso,e,a));
            }
        out.flush();
    }
}
'''

C=r'''
#include <stdint.h>
#include <stdio.h>
#include <inttypes.h>

#define TALKMAN_ARC_W8_AWB(w) ((((w)>>24)==0xE5u&&(((w)>>12)&0xfu)>=2u)?(int)(((w)>>12)&0xfu)-1:-1)
#define TALKMAN_ARC_W8_ISO(w) (TALKMAN_ARC_W8_AWB(w)>=0?(w)&0x0fffu:(w)&0xffffu)

static uint32_t be32(const uint8_t *b) {
    return ((uint32_t)b[0]<<24)|((uint32_t)b[1]<<16)|((uint32_t)b[2]<<8)|b[3];
}
int main(void) {
    uint8_t b[16];
    uint64_t checked=0,passed=0,failures=0;
    while(fread(b,1,sizeof b,stdin)==sizeof b) {
        uint32_t iso=be32(b),actual=be32(b+12);
        int ev=(int32_t)be32(b+4), awb=(int32_t)be32(b+8);
        int e=ev < -127 ? -127 : ev > 127 ? 127 : ev;
        int valid_awb=iso<4096 && awb>=1 && awb<=14;
        int expect_marker=iso<8192 && (e!=0 || valid_awb);
        uint32_t expected=iso;
        if(expect_marker) {
            expected|=0xe5000000u|(((uint32_t)e&0xffu)<<16);
            if(valid_awb) expected|=((uint32_t)awb+1u)<<12;
        }
        int preset=TALKMAN_ARC_W8_AWB(actual);
        uint32_t decoded_iso=TALKMAN_ARC_W8_ISO(actual);
        int decoded_ev=(actual>>24)==0xe5u ? (int8_t)(actual>>16) : 0;
        int ok=actual==expected && decoded_iso==iso &&
            preset==(valid_awb?awb:-1) &&
            decoded_ev==(expect_marker?e:0);
        checked++;
        if(ok) passed++;
        else {
            if(failures==0)
                fprintf(stderr,"first mismatch ISO=%u EV=%d AWB=%d actual=%08x expected=%08x decoded_iso=%u preset=%d EV=%d\n",
                        iso,ev,awb,actual,expected,decoded_iso,preset,decoded_ev);
            failures++;
        }
    }
    printf("Actual Java pack / C decoder vectors: %" PRIu64 ", passed=%" PRIu64 ", failures=%" PRIu64 "\n",checked,passed,failures);
    if(ferror(stdin)||checked!=65535ULL*7*7||failures) return 1;
    return 0;
}
'''

def blob(s):
    b=s.encode('utf-8')
    return sha1(f'blob {len(b)}\0'.encode()+b).hexdigest()

class LumiaArcWordLossless(unittest.TestCase):
    def test_exact_only_production_change(self):
        src=HELPER.read_text()
        self.assertEqual(src.count(NEW),1)
        self.assertEqual(blob(src.replace(NEW,OLD,1)),BASE)

    def test_actual_java_pack_with_actual_native_decoder_macros(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            j=root/'W8Vectors.java'
            c=root/'decode.c'
            out=root/'decode'
            j.write_text(JAVA); c.write_text(C)
            subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(HELPER),str(j)],check=True)
            subprocess.run(['cc','-std=c11','-O2','-Wall','-Wextra','-Werror',str(c),'-o',str(out)],check=True)
            with subprocess.Popen(['java','-cp',d,'W8Vectors'],stdout=subprocess.PIPE) as producer:
                consumer=subprocess.run([str(out)],stdin=producer.stdout,capture_output=True,text=True)
                producer.stdout.close()
                self.assertEqual(producer.wait(),0)
                print(consumer.stdout.strip())
                self.assertEqual(consumer.returncode,0,consumer.stderr+consumer.stdout)
if __name__=='__main__':
    unittest.main()
