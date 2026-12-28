"""Actual extracted RAW queue clear, neutral owned Image and lock.
No Android ImageReader/capture/telephone execution."""
import pathlib, subprocess, tempfile, unittest
ROOT=pathlib.Path(__file__).resolve().parents[2]
SRC=(ROOT/'app/src/main/java/net/sourceforge/opencamera/cameracontroller/CameraController2.java').read_text()
CLS=SRC[SRC.index('private class OnRawImageAvailableListener'):SRC.index('private class OnRawImageAvailableListener')+30000]
start=CLS.index('        void clear() {')
end=CLS.index('\n        private void processImage()',start)
METHOD=CLS[start:end]
HARNESS=r'''
import java.util.*;
import java.util.concurrent.*;
class RawQueueCloseContract {
 static final class MyDebug { static final boolean LOG=false; }
 static final class Log { static void d(String a,String b){} }
 static final String TAG="neutral";
 static final class Image { int closes; void close(){if(++closes>1)throw new AssertionError("double close");} }
 static final class CaptureResult {}
 final Object background_camera_lock = new Object();
 final Queue<CaptureResult> capture_results=new LinkedList<>();
 final Queue<Image> images=new LinkedList<>();
 final boolean zslStandard;
 static int checks;
 RawQueueCloseContract(boolean z){zslStandard=z;}
 static void check(boolean b,String m){checks++;if(!b)throw new AssertionError(m);}
 METHOD
 void cases() throws Exception {
   clear(); check(images.isEmpty()&&capture_results.isEmpty(),"empty");
   Image a=new Image(),b=new Image(),sent=new Image(),discarded=new Image();
   synchronized(background_camera_lock){
     images.add(sent);check(images.remove()==sent,"transfer");
     images.add(discarded);images.remove().close();
     images.add(a);images.add(b);capture_results.add(new CaptureResult());
   }
   clear();check(a.closes==1&&b.closes==1,"queued images not closed: zsl="+zslStandard);
   check(sent.closes==0&&discarded.closes==1,"ownership");check(images.isEmpty()&&capture_results.isEmpty(),"empty after");
   clear();check(a.closes==1&&b.closes==1,"no double close");
   Image race=new Image();
   CountDownLatch started=new CountDownLatch(1);
   Thread t;
   synchronized(background_camera_lock){
      t=new Thread(()->{started.countDown();clear();});t.start();
      check(started.await(5,TimeUnit.SECONDS),"thread starts");images.add(race);
      check(race.closes==0,"producer holds lock");
   }
   t.join(5000);check(!t.isAlive()&&race.closes==1&&images.isEmpty(),"serialized producer and clear");
 }
 public static void main(String[] args)throws Exception{
    new RawQueueCloseContract(false).cases();new RawQueueCloseContract(true).cases();
    System.out.println("Actual Java RAW queue close checks="+checks);
 }
}
'''
class TestRawQueueClose(unittest.TestCase):
 def test_ownership_sites(self):
  raw=CLS[:CLS.index('        private void processImage()')+15000]
  # Ordinary path and the exact-owner path, which adds under the same lock.
  self.assertEqual(raw.count('images.add(image)'),2)
  self.assertIn('images.add(image);\n                }\n                processImage();',raw)
  self.assertIn('image = images.remove();',raw)
  self.assertIn('images.remove().close();',raw)
  self.assertIn('synchronized( background_camera_lock )',METHOD)
  self.assertIn('capture_results.clear();',METHOD)
 def test_actual_queue_clear(self):
  with tempfile.TemporaryDirectory() as d:
   p=pathlib.Path(d)/'RawQueueCloseContract.java'
   p.write_text(HARNESS.replace(' METHOD',METHOD))
   subprocess.run(['java','--module','jdk.compiler/com.sun.tools.javac.Main','-d',d,str(p)],check=True)
   subprocess.run(['java','-cp',d,'RawQueueCloseContract'],check=True)
if __name__=='__main__': unittest.main()
