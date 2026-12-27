# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
class TestChroma(unittest.TestCase):
    def test_actual_branch(self):
        renderer=(SRC/'JavaImageFunctionsHDR.java').read_text()
        start=renderer.index('if (qualifyAdditive) {')
        stop=renderer.index('this_fb = this_fb + weight * diff_b;', start)+len('this_fb = this_fb + weight * diff_b;')
        branch=renderer[start:stop]
        java="""package net.sourceforge.opencamera;
public class Probe {
  static int checks=0;
  static void check(boolean b){checks++;if(!b)throw new AssertionError();}
  static float[] mix(float fr,float fg,float fb,float this_fr,float this_fg,float this_fb,boolean additiveChroma){
    float old_value=fg, this_value=this_fg;
    float targetLuma=LumiaNrChroma.luminance(fr,fg,fb);
    boolean qualifyAdditive=additiveChroma && LumiaNrChroma.valid(fr,fg,fb);
""" + branch + """
  return new float[]{this_fr,this_fg,this_fb};}
  static boolean near(float a,float b){return Math.abs(a-b)<0.00015f;}
  public static void main(String[] args) {
    // All neutral neighbors align to center grey, including black.
    float[] black=mix(100,100,100,0,0,0,true);
    check(near(black[0],100)&&near(black[1],100)&&near(black[2],100));
    float[] identity=mix(100,120,140,100,120,140,true);
    check(near(identity[0],100)&&near(identity[1],120)&&near(identity[2],140));
    // Stock branch still has the original green ratio and Wiener equation.
    float[] stock=mix(100,100,100,40,1,20,false);
    float tr=4000f,tg=100f,tb=2000f;
    float dr=100-tr,dg=100-tg,db=100-tb;
    float L=dr*dr+dg*dg+db*db, w=L/(L+32f);
    check(near(stock[0],tr+w*dr)&&near(stock[1],tg+w*dg)&&near(stock[2],tb+w*db));
    int cases=0;
    for(int r=0;r<=255;r+=51)for(int g=0;g<=255;g+=51)for(int b=0;b<=255;b+=51)
      for(int nr=0;nr<=255;nr+=51)for(int ng=0;ng<=255;ng+=51)for(int nb=0;nb<=255;nb+=51){
        float[] q=mix(r,g,b,nr,ng,nb,true);
        check(q[0]>=-0.00015f&&q[0]<=255.00015f&&q[1]>=-0.00015f&&q[1]<=255.00015f&&q[2]>=-0.00015f&&q[2]<=255.00015f);
        check(near(LumiaNrChroma.luminance(q[0],q[1],q[2]),LumiaNrChroma.luminance(r,g,b)));
        cases++;
      }
    float sumR=0,sumG=0,sumB=0;
    for(int i=0;i<25;i++){
        float[] q=mix(100,80,40,(i*51)%256,(i*13)%256,(i*29)%256,true);
        sumR+=q[0];sumG+=q[1];sumB+=q[2];
    }
    check(near(LumiaNrChroma.luminance(sumR/25,sumG/25,sumB/25),LumiaNrChroma.luminance(100,80,40)));
    float[] dark=mix(100,80,40,200,1,10,true);
    check(near(LumiaNrChroma.luminance(dark[0],dark[1],dark[2]),LumiaNrChroma.luminance(100,80,40)));
    System.out.println("actual chroma+Wiener branch cases="+cases+" checks="+checks);
  }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp); (tmp/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java'),str(SRC/'LumiaNrChroma.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.Probe'],check=True)
    def test_actual_binding(self):
        image=(SRC/'ImageSaver.java').read_text();hdr=(SRC/'HDRProcessor.java').read_text()
        renderer=(SRC/'JavaImageFunctionsHDR.java').read_text()
        self.assertEqual(image.count('persist.debug.lumia.nr_chroma_additive'),1)
        self.assertIn('if( request.process_type == Request.ProcessType.AVERAGE )',image)
        self.assertIn('request.exposure_time, nrHighlightCap, nrLumaSharpen, nrAdditiveChroma)',image)
        self.assertIn('return avgBrighten(avg_data, width, height, iso, exposure_time, highlightCap, lumaSharpen, false);',hdr)
        self.assertIn('median_filter_strength, black_level, lumaSharpen, additiveChroma)',hdr)
        self.assertIn('this.additiveChroma = additiveChroma;',renderer)
        self.assertIn('if (qualifyAdditive) {',renderer)
        self.assertIn('float targetLuma = additiveChroma ? LumiaNrChroma.luminance(fr, fg, fb) : 0.0f;',renderer)
if __name__=='__main__':unittest.main()
