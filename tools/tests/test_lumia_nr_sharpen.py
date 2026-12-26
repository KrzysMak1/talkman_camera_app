# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
class TestSharpen(unittest.TestCase):
    def test_actual_branch(self):
        renderer=(SRC/'JavaImageFunctionsHDR.java').read_text()
        start=renderer.index('if (lumaSharpen) {')
        stop=renderer.index('fr = Math.max(0.0f, Math.min(255.0f, fr));',start)
        branch=renderer[start:stop]
        java="""package net.sourceforge.opencamera;
public class Probe {
  static int checks=0;
  static void check(boolean b){checks++;if(!b)throw new AssertionError();}
  static float[] sharpen(float fr,float fg,float fb,float shift_fr,float shift_fg,float shift_fb,boolean lumaSharpen){
""" + branch + """
  return new float[]{fr,fg,fb};}
  static boolean near(float a,float b){return Math.abs(a-b)<0.0001f;}
  public static void main(String[] args) {
    float[] stock=sharpen(100,120,140,12,-8,3,false);
    check(stock[0]==112 && stock[1]==112 && stock[2]==143);
    float[] flat=sharpen(100,120,140,0,0,0,true);
    check(flat[0]==100 && flat[1]==120 && flat[2]==140);
    float[] chroma=sharpen(100,120,140,58.7f,-29.9f,0,true);
    check(chroma[0]==100 && chroma[1]==120 && chroma[2]==140);
    int cases=0;
    for(int r=0;r<=255;r+=17) for(int g=0;g<=255;g+=17) for(int b=0;b<=255;b+=17)
      for(int shift=-80;shift<=80;shift+=10){
        float[] q=sharpen(r,g,b,shift,shift,shift,true);
        check(q[0]>=0&&q[0]<=255&&q[1]>=0&&q[1]<=255&&q[2]>=0&&q[2]<=255);
        check(near(q[0]-q[1],r-g)&&near(q[1]-q[2],g-b));
        check(Math.abs(q[0]-r)<=16.0001f);
        if(shift==0)check(q[0]==r&&q[1]==g&&q[2]==b);
        cases++;
      }
    float[] pos=sharpen(100,120,140,20,20,20,true);
    float[] neg=sharpen(100,120,140,-20,-20,-20,true);
    check(pos[0]>100 && neg[0]<100);
    float[] clipped=sharpen(250,20,30,50,50,50,true);
    check(clipped[0]==255&&clipped[1]==25&&clipped[2]==35);
    System.out.println("actual sharpen branch cases="+cases+" checks="+checks);
  }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp); (tmp/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java'),str(SRC/'LumiaNrSharpen.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.Probe'],check=True)
    def test_actual_binding(self):
        image=(SRC/'ImageSaver.java').read_text();hdr=(SRC/'HDRProcessor.java').read_text()
        renderer=(SRC/'JavaImageFunctionsHDR.java').read_text()
        self.assertEqual(image.count('persist.debug.lumia.nr_luma_sharpen'),1)
        self.assertIn('if( request.process_type == Request.ProcessType.AVERAGE )',image)
        self.assertIn('request.exposure_time, nrHighlightCap, nrLumaSharpen)',image)
        self.assertIn('request.using_camera2 &&',image)
        self.assertIn('!request.using_camera_extensions && !request.is_front_facing',image)
        self.assertIn('!request.image_capture_intent && request.image_format == Request.ImageFormat.STD',image)
        self.assertIn('return avgBrighten(avg_data, width, height, iso, exposure_time, highlightCap, false);',hdr)
        self.assertIn('median_filter_strength, black_level, lumaSharpen)',hdr)
        self.assertIn('this.lumaSharpen = lumaSharpen;',renderer)
        self.assertIn('if (lumaSharpen) {',renderer)
if __name__=='__main__':unittest.main()
