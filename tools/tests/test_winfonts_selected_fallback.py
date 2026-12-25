#!/usr/bin/env python3
"""Neutral host test of the actual WinFonts enum, with fake Android/font availability.

No Android runtime, vendor files or proprietary fonts are read.
"""
import pathlib
import shutil
import subprocess
import tempfile
import unittest

ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / "app/src/main/java/net/sourceforge/opencamera/lumiaui/WinFonts.java"
JAVA = r'''
package net.sourceforge.opencamera.lumiaui;
import java.lang.reflect.Method;
public class Harness {
    // The fallback to the old API intentionally exercises the actual pre-change
    // behavior on a baseline when running this same regression test against it.
    static String glyph(WinFonts font, String text) throws Exception {
        try {
            Method m = WinFonts.class.getMethod("glyph", WinFonts.class, String.class);
            return (String)m.invoke(null, font, text);
        } catch(NoSuchMethodException absent) { return WinFonts.glyph(text); }
    }
    static void eq(String expected, String actual) {
        if(!java.util.Objects.equals(expected, actual))
            throw new AssertionError("expected "+expected+", got "+actual);
    }
    public static void main(String[] args) throws Exception {
        WinAssets.cam = Boolean.parseBoolean(args[0]);
        WinAssets.mdl2 = Boolean.parseBoolean(args[1]);
        String camera = "\ue722";
        String pause = "\ue769";
        eq(WinAssets.cam ? camera : "●", glyph(WinFonts.CAM, camera));
        eq(WinAssets.mdl2 ? pause : "‖", glyph(WinFonts.MDL2, pause));
        eq(WinAssets.cam ? "x"+camera+"y" : "x●y", glyph(WinFonts.CAM, "x"+camera+"y"));
        eq("Auto", glyph(WinFonts.REGULAR, "Auto"));
        eq(null, glyph(WinFonts.CAM, null));
        eq("", glyph(WinFonts.MDL2, ""));
        if(WinFonts.iconFontsAvailable() != (WinAssets.cam && WinAssets.mdl2))
            throw new AssertionError("both-font availability changed");
    }
}
'''
STUBS = {
    "android/content/Context.java": "package android.content; public class Context {}",
    "android/util/Log.java": "package android.util; public class Log { public static int w(String t,String m,Throwable e){return 0;} }",
    "android/graphics/Typeface.java": "package android.graphics; import java.io.File; public class Typeface { public static final int NORMAL=0,BOLD=1; public static final Typeface DEFAULT=new Typeface(); public static Typeface create(String family,int style){return new Typeface();} public static Typeface createFromFile(File file){return new Typeface();} }",
    "net/sourceforge/opencamera/lumiaui/WinAssets.java": "package net.sourceforge.opencamera.lumiaui; import java.io.File; public class WinAssets { static boolean cam,mdl2; public static File font(String name){return new File(name);} public static boolean usable(File f){return (cam&&f.getName().equals(\"CamMDL2.ttf\")) || (mdl2&&f.getName().equals(\"segmdl2.ttf\"));} }",
    "net/sourceforge/opencamera/lumiaui/Harness.java": JAVA,
}

class FontAvailabilityTest(unittest.TestCase):
    def test_selected_font_matrix(self):
        with tempfile.TemporaryDirectory() as work:
            work = pathlib.Path(work)
            sources = []
            for name,text in STUBS.items():
                path = work / name
                path.parent.mkdir(parents=True,exist_ok=True)
                path.write_text(text)
                sources.append(str(path))
            compiler = ["javac"] if shutil.which("javac") else ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run([*compiler, "-encoding", "UTF-8", "-d", str(work), str(SRC), *sources], check=True)
            for cam,mdl2 in ((True,True),(True,False),(False,True),(False,False)):
                with self.subTest(cam=cam,mdl2=mdl2):
                    p=subprocess.run(["java","-cp",str(work),"net.sourceforge.opencamera.lumiaui.Harness",str(cam).lower(),str(mdl2).lower()],capture_output=True,text=True)
                    self.assertEqual(p.returncode,0,p.stderr)

if __name__ == "__main__": unittest.main()
