# SPDX-License-Identifier: GPL-3.0-or-later
from pathlib import Path
import hashlib
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/"app/src/main/java/net/sourceforge/opencamera/LumiaOpcPackage.java"

INSERT_GUARD = '''        // For ordinary APP1 output, the exact length is already known.
        // Keep the existing stream path for geometry/size outside this scope.
        long outputLength = (long) jpeg.length + payload.length + 4;
        if (insertAt >= 0 && insertAt <= jpeg.length && payload.length <= 65533
                && outputLength <= Integer.MAX_VALUE)
            return assembleSegment(jpeg, insertAt, insertAt, 0xe1, payload, (int) outputLength);
'''

REPLACE_GUARD = '''        // Keep the original stream fallback, including its legacy capacity
        // arithmetic, whenever the ordinary replacement bounds are not known.
        long restOffset = (long) at + 2 + oldLen;
        long legacyCapacity = (long) jpeg.length + payload.length;
        long outputLength = (long) at + 4 + payload.length + jpeg.length - restOffset;
        if (at >= 0 && oldLen >= 2 && restOffset <= jpeg.length && payload.length <= 65533
                && legacyCapacity <= Integer.MAX_VALUE && outputLength <= Integer.MAX_VALUE)
            return assembleSegment(jpeg, at, (int) restOffset, marker, payload, (int) outputLength);
'''

HELPER = '''    private static byte[] assembleSegment(byte[] jpeg, int at, int rest, int marker,
                                          byte[] payload, int outputLength) {
        byte[] out = new byte[outputLength];
        System.arraycopy(jpeg, 0, out, 0, at);
        out[at] = (byte) 0xff;
        out[at + 1] = (byte) marker;
        int segmentLength = payload.length + 2;
        out[at + 2] = (byte) (segmentLength >> 8);
        out[at + 3] = (byte) segmentLength;
        System.arraycopy(payload, 0, out, at + 4, payload.length);
        System.arraycopy(jpeg, rest, out, at + 4 + payload.length, jpeg.length - rest);
        return out;
    }

'''

def blob(s):
    data=s.encode()
    return hashlib.sha1(f"blob {len(data)}\0".encode()+data).hexdigest()

class MetadataTest(unittest.TestCase):
    def test_exact_assembly_and_ordinary_jpegs(self):
        candidate=SRC.read_text()
        baseline=candidate
        for new in (INSERT_GUARD,REPLACE_GUARD,HELPER):
            self.assertEqual(baseline.count(new),1)
            baseline=baseline.replace(new,"")
        self.assertEqual(blob(baseline),"0340020b4abd5e743121f277f6a3bf50d878d742")
        # Whole original class reconstructed exactly, then renamed for side-by-side
        # tests of public methods. No Android classes or actual user images.
        old=baseline.replace("public final class LumiaOpcPackage","public final class BaselineLumiaOpcPackage").replace("private LumiaOpcPackage()","private BaselineLumiaOpcPackage()")
        with tempfile.TemporaryDirectory() as td:
            out=Path(td)
            files={"LumiaOpcPackage.java":candidate,"BaselineLumiaOpcPackage.java":old,
                   "OpcMetadataProbe.java":Path(__file__).with_name("OpcMetadataProbe.java").read_text()}
            for name,data in files.items(): (out/name).write_text(data)
            subprocess.run(["java","--module","jdk.compiler/com.sun.tools.javac.Main","-d",str(out),
                            *[str(out/name) for name in files]],check=True)
            subprocess.run(["java","-Djava.awt.headless=true","-cp",str(out),
                            "net.sourceforge.opencamera.OpcMetadataProbe"],check=True)

if __name__=="__main__":
    unittest.main()
