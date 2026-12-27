"""Real LumiaRawBurst and LumiaRawMerger against small Android stand-ins: ownership of images and
memfds, frames that are lost, late, wrong or cancelled, and the merged ARC packet.
No Android ImageReader, HAL, ARC or telephone execution."""
import pathlib, subprocess, tempfile, unittest
ROOT = pathlib.Path(__file__).resolve().parents[2]
SRC = ROOT / 'app/src/main/java/net/sourceforge/opencamera'

STUBS = {
'android/util/Log.java': '''package android.util; public class Log { public static final StringBuffer all=new StringBuffer();
 static int p(String m){all.append(m).append('\\n');return 0;} public static int i(String t,String m){return p(m);} public static int w(String t,String m){return p(m);} }''',
'android/os/SystemClock.java': 'package android.os; public class SystemClock { public static long elapsedRealtime(){return System.nanoTime()/1000000;} }',
'android/os/Looper.java': 'package android.os; public class Looper {}',
'android/os/HandlerThread.java': 'package android.os; public class HandlerThread { public HandlerThread(String n){} public void start(){} public Looper getLooper(){return null;} }',
'android/os/Handler.java': 'package android.os; public class Handler { public Handler(Looper l){} }',
'android/os/Build.java': 'package android.os; public class Build { public static class VERSION{public static int SDK_INT=32;} public static class VERSION_CODES{public static final int O=26;} }',
'android/app/ActivityManager.java': '''package android.app; public class ActivityManager { public static long avail=1L<<30;
 public static class MemoryInfo{public long availMem,threshold;public boolean lowMemory;}
 public void getMemoryInfo(MemoryInfo m){m.availMem=avail;m.threshold=0;} }''',
'android/content/Context.java': 'package android.content; public class Context { public static final String ACTIVITY_SERVICE="a"; public Object getSystemService(String s){return new android.app.ActivityManager();} }',
'android/view/Surface.java': 'package android.view; public class Surface {}',
'androidx/annotation/NonNull.java': 'package androidx.annotation; public @interface NonNull {}',
'android/system/ErrnoException.java': 'package android.system; public class ErrnoException extends Exception {}',
'android/system/Os.java': '''package android.system; import java.io.FileDescriptor; import java.nio.ByteBuffer; import java.util.*;
public class Os { public static final Map<FileDescriptor,ByteBuffer> open=Collections.synchronizedMap(new IdentityHashMap<>());
 public static volatile long copyDelay;
 public static FileDescriptor memfd_create(String n,int f){FileDescriptor d=new FileDescriptor();open.put(d,ByteBuffer.allocate(0));return d;}
 public static void ftruncate(FileDescriptor d,long n) throws ErrnoException {if(copyDelay>0)try{Thread.sleep(copyDelay);}catch(InterruptedException e){}open.put(d,ByteBuffer.allocateDirect((int)n));}
 static ByteBuffer at(FileDescriptor d,long o){ByteBuffer b=open.get(d);if(b==null)throw new IllegalStateException("EBADF");b=b.duplicate();b.position((int)o);return b;}
 public static int pwrite(FileDescriptor d,ByteBuffer s,long o) throws ErrnoException {int n=s.remaining();at(d,o).put(s);return n;}
 public static int pread(FileDescriptor d,ByteBuffer s,long o) throws ErrnoException {ByteBuffer b=at(d,o);int n=s.remaining();b.limit(b.position()+n);s.put(b);return n;}
 public static void close(FileDescriptor d) throws ErrnoException {if(open.remove(d)==null)throw new AssertionError("double close");} }''',
'android/media/Image.java': '''package android.media; import java.nio.ByteBuffer; public class Image { public static int live; public final long ts; final ByteBuffer b; boolean closed; final int stride;
 public Image(long ts,ByteBuffer b,int stride){this.ts=ts;this.b=b;this.stride=stride;synchronized(Image.class){live++;}}
 void ok(){if(closed)throw new IllegalStateException("Image is already closed");}
 public synchronized void close(){if(closed)throw new AssertionError("image closed twice");closed=true;synchronized(Image.class){live--;}}
 public long getTimestamp(){ok();return ts;} public int getWidth(){ok();return 5344;} public int getHeight(){ok();return 3744;}
 public Plane[] getPlanes(){ok();return new Plane[]{new Plane()};}
 public class Plane{public int getPixelStride(){return 2;}public int getRowStride(){return stride;}public ByteBuffer getBuffer(){ok();return b.duplicate();}} }''',
'android/hardware/camera2/CaptureResult.java': '''package android.hardware.camera2; import java.util.*; public class CaptureResult { public static class Key<T>{}
 public static final Key<Long> SENSOR_TIMESTAMP=new Key<>(),SENSOR_EXPOSURE_TIME=new Key<>(); public static final Key<Integer> SENSOR_SENSITIVITY=new Key<>(),FLASH_STATE=new Key<>();
 public static final int FLASH_STATE_FIRED=3; public final Map<Object,Object> m=new HashMap<>(); @SuppressWarnings("unchecked") public <T> T get(Key<T> k){return (T)m.get(k);} }''',
'android/hardware/camera2/TotalCaptureResult.java': 'package android.hardware.camera2; public class TotalCaptureResult extends CaptureResult {}',
'android/hardware/camera2/CaptureFailure.java': 'package android.hardware.camera2; public class CaptureFailure { public int getReason(){return 0;} }',
'android/hardware/camera2/CaptureRequest.java': '''package android.hardware.camera2; public class CaptureRequest { public static class Key<T>{}
 public static final Key<Integer> CONTROL_AE_PRECAPTURE_TRIGGER=new Key<>(),CONTROL_AF_TRIGGER=new Key<>(); public static final Key<Boolean> CONTROL_ENABLE_ZSL=new Key<>();
 public static final int CONTROL_AE_PRECAPTURE_TRIGGER_IDLE=0,CONTROL_AF_TRIGGER_IDLE=0;
 public static class Builder{public void setTag(Object o){} public <T> void set(Key<T> k,T v){} public CaptureRequest build(){return new CaptureRequest();}} }''',
'android/hardware/camera2/CameraCaptureSession.java': '''package android.hardware.camera2; import java.util.*; import android.view.Surface; public class CameraCaptureSession {
 public final List<CaptureCallback> sent=new ArrayList<>(); public int refuseAfter=99;
 public int capture(CaptureRequest r,CaptureCallback c,android.os.Handler h){if(sent.size()>=refuseAfter)throw new IllegalStateException("closed");sent.add(c);return 0;}
 public static class CaptureCallback{ public void onCaptureStarted(CameraCaptureSession s,CaptureRequest r,long t,long f){} public void onCaptureCompleted(CameraCaptureSession s,CaptureRequest r,TotalCaptureResult t){}
 public void onCaptureFailed(CameraCaptureSession s,CaptureRequest r,CaptureFailure f){} public void onCaptureBufferLost(CameraCaptureSession s,CaptureRequest r,Surface u,long f){} public void onCaptureSequenceAborted(CameraCaptureSession s,int q){} } }''',
'net/sourceforge/opencamera/LumiaWindowsArc.java': 'package net.sourceforge.opencamera; class LumiaWindowsArc { static boolean on=true; static boolean flag(String n){return on&&n.equals("persist.debug.lumia.rawmerge");} }',
'net/sourceforge/opencamera/Main.java': r'''package net.sourceforge.opencamera;
import android.app.ActivityManager; import android.content.Context; import android.hardware.camera2.*; import android.media.Image; import android.system.Os; import android.util.Log;
import java.io.FileDescriptor; import java.nio.*; import java.util.*;
public class Main {
 static final int W=5344,H=3744; static final long MS=1_000_000L;
 static ByteBuffer raw(int seed,int pad){int stride=2*W+pad;ByteBuffer b=ByteBuffer.allocateDirect(stride*H).order(ByteOrder.LITTLE_ENDIAN);int q=seed*7919+1;
  for(int y=0;y<H;y++)for(int x=0;x<W;x++){int n=0;for(int i=0;i<4;i++){q=q*1664525+1013904223;n+=(q>>>16)%21-10;}
   int v=300+(((x/2/37)+(y/2/29))%2)*160+n;b.putShort(y*stride+2*x,(short)v);}return b;}
 static ByteBuffer[] data={raw(1,0),raw(2,64),raw(3,0),raw(4,0)};
 static void check(boolean b,String m){if(!b)throw new AssertionError(m+"\n"+Log.all);}
 static CameraCaptureSession session; static Context context=new Context();
 static LumiaRawBurst start(){session=new CameraCaptureSession();LumiaRawBurst b=LumiaRawBurst.arm(context,800,33*MS);if(b!=null)b.capture(session,new CaptureRequest.Builder());return b;}
 static void started(int i,long ts){session.sent.get(i).onCaptureStarted(session,null,ts,i);}
 static void result(int i,long ts,long et,int iso){TotalCaptureResult r=new TotalCaptureResult();r.m.put(CaptureResult.SENSOR_TIMESTAMP,ts);r.m.put(CaptureResult.SENSOR_EXPOSURE_TIME,et);r.m.put(CaptureResult.SENSOR_SENSITIVITY,iso);session.sent.get(i).onCaptureCompleted(session,null,r);}
 static boolean image(int i,long ts){Image m=new Image(ts,data[i+1],i==0?2*W+64:2*W);boolean t=LumiaRawBurst.take(m);if(!t)m.close();return t;}
 static void good(int i){long ts=1000*MS+(i+1)*42*MS;started(i,ts);if(i%2==0){check(image(i,ts),"image");result(i,ts,33*MS,800);}else{result(i,ts,33*MS,800);check(image(i,ts),"image");}}
 static FileDescriptor packet() throws Exception{FileDescriptor f=Os.memfd_create("p",1);Os.ftruncate(f,56+2L*W*H);ByteBuffer h=ByteBuffer.allocate(56);for(int i=0;i<56;i++)h.put((byte)(i+1));h.flip();Os.pwrite(f,h,0);Os.pwrite(f,data[0].duplicate(),56);return f;}
 static double noise(FileDescriptor f){ByteBuffer b=Os.open.get(f).duplicate().order(ByteOrder.LITTLE_ENDIAN);double s=0;int n=0;for(int y=200;y<H-200;y+=5)for(int x=200;x<W-200;x+=3){double d=(b.getShort(56+2*(y*W+x))&0xffff)-(300+(((x/2/37)+(y/2/29))%2)*160);s+=d*d;n++;}return Math.sqrt(s/n);}
 static void clean(String m) throws Exception{for(int i=0;i<100&&(!Os.open.isEmpty()||Image.live!=0);i++)Thread.sleep(20);check(Os.open.isEmpty()&&Image.live==0,m+" leaks fds="+Os.open.size()+" images="+Image.live);check(LumiaRawBurst.claim()==null,m+" still live");Log.all.setLength(0);}
 /** Renders like LumiaWindowsArc.mergeBurst; returns the noise of the RAW that ARC would get, -1 = single. */
 static double render(LumiaRawBurst b) throws Exception{FileDescriptor p=packet(),o=Os.memfd_create("o",1);double r=-1;if(b.merge(p,1000*MS,33*MS,800,o)){r=noise(o);for(int i=0;i<56;i++)check(Os.open.get(o).get(i)==i+1,"header");check(Os.open.get(o).capacity()==56+2*W*H,"size");}Os.close(p);Os.close(o);b.discard();return r;}
 public static void main(String[] a) throws Exception{
  FileDescriptor p0=packet();double single=noise(p0);Os.close(p0);
  // a complete burst, images before and after their results
  check(start()!=null&&session.sent.size()==3,"armed");check(!image(0,1000*MS),"the photo's own RAW is not taken");LumiaRawBurst b=LumiaRawBurst.claim();check(b!=null&&LumiaRawBurst.claim()==null,"one owner");
  for(int i=0;i<3;i++)good(i);double all=render(b);check(all>0&&all<0.56*single,"four frames "+all+" of "+single);clean("complete");
  // one failed, one buffer lost: the rest is merged without waiting for the timeout
  b=start();b=LumiaRawBurst.claim();good(0);session.sent.get(1).onCaptureFailed(session,null,new CaptureFailure());started(2,1126*MS);result(2,1126*MS,33*MS,800);session.sent.get(2).onCaptureBufferLost(session,null,null,0);
  long t=System.nanoTime();LumiaRawBurst.awaitCaptured();check(System.nanoTime()-t<300*MS,"no wait");double two=render(b);check(two>all&&two<0.78*single,"two frames "+two);clean("lost");
  // wrong exposure and a frame from before the still
  b=start();b=LumiaRawBurst.claim();started(0,1042*MS);image(0,1042*MS);result(0,1042*MS,66*MS,800);started(1,900*MS);image(1,900*MS);result(1,900*MS,33*MS,800);session.sent.get(2).onCaptureSequenceAborted(session,1);
  check(render(b)==-1,"refused");clean("refused");
  // result of another frame
  b=start();b=LumiaRawBurst.claim();started(0,1042*MS);image(0,1042*MS);result(0,1043*MS,33*MS,800);for(int i=1;i<3;i++)session.sent.get(i).onCaptureFailed(session,null,new CaptureFailure());check(render(b)==-1,"identity");clean("identity");
  // the next photo comes before this one is rendered: single frame, the first burst is intact
  b=start();b=LumiaRawBurst.claim();CameraCaptureSession first=session;check(start()==null,"one at a time");check(LumiaRawBurst.claim()==null,"second photo gets nothing");session=first;for(int i=0;i<3;i++)good(i);check(render(b)>0,"first photo merged");clean("two photos");
  // never claimed: the next photo replaces it
  start();for(int i=0;i<3;i++)good(i);check(start()!=null,"replaced");LumiaRawBurst.readerClosing();clean("unclaimed");
  // the reader closes in mid-burst while a frame is being copied
  Os.copyDelay=300;b=start();b=LumiaRawBurst.claim();good(0);started(1,1084*MS);image(1,1084*MS);LumiaRawBurst.readerClosing();check(Image.live==0,"no image may outlive the reader");Os.copyDelay=0;
  long late=1126*MS;started(2,late);check(image(2,late),"late frame is swallowed");double part=render(b);check(part>0&&part<0.78*single,"copied frame is kept");clean("closing");
  // discarded while copying
  Os.copyDelay=300;b=start();b=LumiaRawBurst.claim();good(0);b.discard();Os.copyDelay=0;clean("discard");
  // the session is gone after one frame was submitted
  session=new CameraCaptureSession();session.refuseAfter=1;b=LumiaRawBurst.arm(context,800,33*MS);b.capture(session,new CaptureRequest.Builder());LumiaRawBurst.claim();good0Late();check(render(b)==-1,"submit failed");clean("submit");
  // nothing comes back at all: bounded waits
  b=start();b=LumiaRawBurst.claim();t=System.nanoTime();LumiaRawBurst.awaitCaptured();check(render(b)==-1,"silence");check(System.nanoTime()-t<4000*MS,"bounded");clean("silence");
  // not worth it, or no memory
  check(LumiaRawBurst.arm(context,50,5*MS)==null,"good light");ActivityManager.avail=3L*2*W*H;b=LumiaRawBurst.arm(context,800,33*MS);session=new CameraCaptureSession();b.capture(session,new CaptureRequest.Builder());check(session.sent.size()==1,"memory for one");b.discard();
  ActivityManager.avail=2L*2*W*H;check(LumiaRawBurst.arm(context,800,33*MS)==null,"no memory");clean("limits");
  LumiaWindowsArc.on=false;check(LumiaRawBurst.readerImages()==0&&!LumiaRawBurst.enabled(),"off by default");
  System.out.printf("PASS single %.2f two %.2f four %.2f%n",single,two,all);System.exit(0);
 }
 static void good0Late(){started(0,1042*MS);check(image(0,1042*MS),"late");}
}'''}

class RawBurst(unittest.TestCase):
    def test_life_cycle_and_merge(self):
        with tempfile.TemporaryDirectory() as d:
            root = pathlib.Path(d)
            files = [SRC / 'LumiaRawBurst.java', SRC / 'LumiaRawMerger.java']
            for name, text in STUBS.items():
                f = root / name; f.parent.mkdir(parents=True, exist_ok=True); f.write_text(text); files.append(f)
            subprocess.run(['javac', '-nowarn', '-d', d + '/out', *map(str, files)], check=True, capture_output=True, text=True)
            r = subprocess.run(['java', '-cp', d + '/out', 'net.sourceforge.opencamera.Main'], capture_output=True, text=True, timeout=120)
            print(r.stdout)
            self.assertEqual(r.returncode, 0, r.stderr[-3000:])
            self.assertIn('PASS', r.stdout)

if __name__ == '__main__': unittest.main()
