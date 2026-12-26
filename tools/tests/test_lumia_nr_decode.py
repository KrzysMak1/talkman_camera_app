# SPDX-License-Identifier: GPL-3.0-or-later
import concurrent.futures, hashlib, io, pathlib, subprocess, tempfile, unittest
from PIL import Image
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=ROOT/'app/src/main/java/net/sourceforge/opencamera'
class TestDecode(unittest.TestCase):
    def test_actual_scope(self):
        src=(SRC/'ImageSaver.java').read_text()
        start=src.index('final boolean use_smp = !(')
        end=src.index(';',start)
        expr=src[start:end+1]
        java="""package net.sourceforge.opencamera;
class Probe {
 static class Build { static String DEVICE; }
 static class LumiaWindowsArc { static boolean enabled; static boolean flag(String name){
   if(!name.equals("persist.debug.lumia.nr_sequential_decode"))throw new AssertionError();
   return enabled;
 }}
 static class Request {
   enum ImageFormat{STD,PNG}
   java.util.List<Integer> jpeg_images=new java.util.ArrayList<>();
   boolean using_camera2,using_camera_extensions,is_front_facing,image_capture_intent;
   ImageFormat image_format;
 }
 static boolean useSmp(Request request) {
""" + expr + """
   return use_smp;
 }
 public static void main(String[] args) {
   int cases=0;
   for(int f=0;f<64;f++) for(int count=1;count<=15;count++){
     Request q=new Request(); for(int i=0;i<count;i++) q.jpeg_images.add(i);
     Build.DEVICE=(f&1)!=0?"talkman":"other";
     q.using_camera2=(f&2)!=0;
     q.using_camera_extensions=(f&4)!=0;
     q.is_front_facing=(f&8)!=0;
     q.image_capture_intent=(f&16)!=0;
     LumiaWindowsArc.enabled=(f&32)!=0;
     for(Request.ImageFormat format:Request.ImageFormat.values()){
       q.image_format=format;
       boolean expected=!(f==35 && count>=2 && format==Request.ImageFormat.STD);
       if(useSmp(q)!=expected)throw new AssertionError();
       cases++;
     }
   }
   System.out.println("actual decode option scope cases="+cases);
 }
}"""
        with tempfile.TemporaryDirectory() as tmp:
            tmp=pathlib.Path(tmp);(tmp/'Probe.java').write_text(java)
            subprocess.run(['java','-m','jdk.compiler/com.sun.tools.javac.Main','-source','8','-target','8','-Xlint:-options','-d',str(tmp),str(tmp/'Probe.java')],check=True)
            subprocess.run(['java','-cp',str(tmp),'net.sourceforge.opencamera.Probe'],check=True)
    def test_neutral_host_jpeg_decode_order(self):
        # Independent host observation only; Android's actual decoder is the separate
        # instrumented test. The JPEG sources and frame order are identical.
        frames=[]
        for i in range(9):
            image=Image.new("RGB",(321,241),(20+i*20,70+i*5,130-i*10))
            with io.BytesIO() as data:
                image.save(data,format="JPEG",quality=95)
                frames.append(data.getvalue())
        before=[hashlib.sha256(frame).digest() for frame in frames]
        def decode(frame):
            with Image.open(io.BytesIO(frame)) as image:
                return image.size,hashlib.sha256(image.convert("RGB").tobytes()).digest()
        sequential=[decode(frame) for frame in frames]
        parallel=[]
        for start in range(0,len(frames),4):
            with concurrent.futures.ThreadPoolExecutor(max_workers=4) as executor:
                parallel.extend(executor.map(decode,frames[start:start+4]))
        self.assertEqual(sequential,parallel)
        self.assertEqual(len({entry[1] for entry in sequential}),len(frames))
        self.assertEqual(before,[hashlib.sha256(frame).digest() for frame in frames])
    def test_actual_branch_and_native_test_source(self):
        src=(SRC/'ImageSaver.java').read_text()
        self.assertEqual(src.count('persist.debug.lumia.nr_sequential_decode'),1)
        segment=src.split('if( request.process_type == Request.ProcessType.AVERAGE )',1)[1].split('else if( request.process_type == Request.ProcessType.WINDOWS_LLF )',1)[0]
        self.assertIn('final int n_smp_images = 4;',segment)
        self.assertIn('ImageUtils.loadBitmap(request.jpeg_images.get(0), false, inSampleSize)',segment)
        self.assertIn('ImageUtils.loadBitmap(request.jpeg_images.get(1), false, inSampleSize)',segment)
        self.assertIn('ImageUtils.loadBitmap(request.jpeg_images.get(i), false, inSampleSize)',segment)
        self.assertIn('bitmap0.recycle();',segment)
        self.assertIn('avg_data.destroy();',segment)
        self.assertIn('List<Bitmap> bitmaps = null;',segment)
        self.assertIn('if( bitmaps != null )',segment)
        self.assertLess(segment.index('ImageUtils.loadBitmap(request.jpeg_images.get(0)'),
                        segment.index('ImageUtils.loadBitmap(request.jpeg_images.get(1)'))
        self.assertLess(segment.index('ImageUtils.loadBitmap(request.jpeg_images.get(i)'),
                        segment.index('hdrProcessor.updateAvg(avg_data, width, height, new_bitmap,'))
        self.assertIn('hdrProcessor.updateAvg(avg_data, width, height, new_bitmap, avg_factor, request.iso, request.exposure_time, request.zoom_factor);',segment)
        native=(ROOT/'app/src/androidTest/java/net/sourceforge/opencamera/LumiaNrDecodeInstrumentedTest.java').read_text()
        self.assertIn('ImageUtils.loadBitmaps',native)
        self.assertIn('ImageUtils.loadBitmap',native)
        self.assertIn('assertArrayEquals',native)
if __name__=='__main__':unittest.main()
