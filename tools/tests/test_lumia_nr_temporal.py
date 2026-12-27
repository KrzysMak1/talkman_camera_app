# SPDX-License-Identifier: GPL-3.0-or-later
import pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
class TestTemporal(unittest.TestCase):
    def test_actual_branch(self):
        renderer=(SRC/'JavaImageFunctionsHDR.java').read_text()
        start=renderer.index('if( L > wiener_C_cutoff ||')
        stop=renderer.index('pixel_avg_fb = (avg_factor*pixel_avg_fb + pixel_new_fb)/avg_factorp1;',start)
        stop+=len('pixel_avg_fb = (avg_factor*pixel_avg_fb + pixel_new_fb)/avg_factorp1;')
        branch=renderer[start:stop]+'\n}'
        java="""package net.sourceforge.opencamera;
public class Probe {
  static int checks=0;
  static void check(boolean b){checks++;if(!b)throw new AssertionError();}
  static float merge(float L,float wiener_C,float wiener_C_cutoff,float avg_factor,boolean temporalTaper){
    float avg_factorp1=avg_factor+1f;
    float pixel_avg_fr=100,pixel_avg_fg=100,pixel_avg_fb=100;
    float pixel_new_fr=180,pixel_new_fg=180,pixel_new_fb=180;
""" + branch + """
    return pixel_avg_fr;
  }
  static float stock(float L,float C,float cutoff,float f) {
    if(L>cutoff)return 100;
    float w=L/(L+C);
    return (f*100f+(w*100f+(1f-w)*180f))/(f+1f);
  }
  public static void main(String[] args) {
    int cases=0;
    for(float C:new float[]{100,1000,8000})for(float ratio:new float[]{1,8})for(int count=1;count<=14;count++){
      float cutoff=C*ratio;
      float prev=Float.POSITIVE_INFINITY;
      for(int i=0;i<=1001;i++) {
        float L=cutoff*i/1000f;
        float old=merge(L,C,cutoff,count,false);
        float next=merge(L,C,cutoff,count,true);
        check(Float.floatToIntBits(old)==Float.floatToIntBits(stock(L,C,cutoff,count)));
        check(next>=99.99998f && next<=old+0.00002f);
        if(i<=500)check(Float.floatToIntBits(next)==Float.floatToIntBits(old));
        if(i>=1000)check(next==100f);
        check(next<=prev+0.00002f);
        prev=next;cases++;
      }
    }
    check(merge(100,100,100,1,true)==100);
    check(merge(100,100,100,1,false)>100);
    System.out.println("actual temporal blend cases="+cases+" checks="+checks);
  }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp); (tmp/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java'),str(SRC/'LumiaNrTemporal.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.Probe'],check=True)
    def test_actual_binding(self):
        image=(SRC/'ImageSaver.java').read_text();hdr=(SRC/'HDRProcessor.java').read_text();renderer=(SRC/'JavaImageFunctionsHDR.java').read_text()
        self.assertEqual(image.count('persist.debug.lumia.nr_temporal_taper'),1)
        self.assertIn('if( request.process_type == Request.ProcessType.AVERAGE )',image)
        self.assertIn('request.exposure_time, request.zoom_factor, nrTemporalTaper)',image)
        self.assertIn('return processAvg(bitmap_avg, bitmap_new, avg_factor, iso, exposure_time, zoom_factor, false);',hdr)
        self.assertIn('processAvgCore(null, bitmap_avg, bitmap_new, width, height, avg_factor, iso, exposure_time, zoom_factor, time_s, temporalTaper)',hdr)
        self.assertIn('processAvgCore(avg_data, null, bitmap_new, width, height, avg_factor, iso, exposure_time, zoom_factor, time_s, avg_data.temporalTaper)',hdr)
        self.assertIn('hdrProcessor.updateAvg(avg_data, width, height, new_bitmap, avg_factor, request.iso, request.exposure_time, request.zoom_factor);',image)
        self.assertIn('final boolean temporalTaper;',hdr)
        self.assertIn('return new AvgData(pixels_rgbf_out, bitmap_avg_align, bitmap_avg, temporalTaper);',hdr)
        self.assertIn('wiener_C, wiener_C_cutoff, temporalTaper, seedFromOriginal)',hdr)
        self.assertIn('this.temporalTaper = temporalTaper;',renderer)
        self.assertIn('if (temporalTaper && L > 0.5f*wiener_C_cutoff)',renderer)
if __name__=='__main__':unittest.main()
