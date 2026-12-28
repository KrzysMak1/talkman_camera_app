#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Ordinary source/host checks; does not execute Android MediaStore."""
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
JAVA=ROOT/'app/src/main/java/net/sourceforge/opencamera'

class CompanionTest(unittest.TestCase):
    def test_actual_scope_and_order(self):
        s=(JAVA/'ImageSaver.java').read_text()
        prepare=s[s.index('private static ArcSourceCopy prepareArcSourceCopy'):s.index('private static void saveArcSourceCopy')]
        adapter=s[s.index('private static void saveArcSourceCopy'):s.index('private static void replacePhoto')]
        replace=s[s.index('private static void replacePhoto'):s.index('private void arcJobFinished')]
        privacy=s[s.index('private static boolean sourceCompanionNoLocation'):s.index('private static ArcSourceCopy prepareArcSourceCopy')]
        selectors=s[s.index('private static boolean arcExactSourceRequested'):s.index('private static boolean sourceCompanionNoLocation')]
        self.assertIn('LumiaWindowsArc.flag("persist.debug.lumia.arc_keep_source")',selectors)
        self.assertIn('"talkman".equals(Build.DEVICE) && !arcExactSourceRequested()',selectors)
        self.assertIn('LumiaWindowsArc.flag("persist.debug.lumia.arc_keep_source_clean")',selectors)
        self.assertIn('(!clean && !arcExactSourceRequested())',prepare)
        self.assertIn('LumiaArcSourceCompanion.cleanCompanionName(c.getString(0))',prepare)
        self.assertIn('LumiaArcSourceCompanion.companionName(c.getString(0))',prepare)
        # Relaxed only for the clean input; the cleaned output is checked strictly.
        self.assertLess(prepare.index('!sourceCompanionNoLocation(source,clean)'),prepare.index('LumiaArcSourceCompanion.cleanComparison(source)'))
        self.assertLess(prepare.index('LumiaArcSourceCompanion.cleanComparison(source)'),prepare.index('!sourceCompanionNoLocation(source,false)'))
        self.assertEqual(prepare.count('sourceCompanionNoLocation('),2)
        self.assertIn('request.store_location || request.store_geo_direction || request.store_ypr',prepare)
        self.assertIn('!file.getName().equals(c.getString(0))',prepare)
        self.assertIn('!ctx.getPackageName().equals(c.getString(4))',prepare)
        self.assertIn('LumiaArcSourceCompanion.readVerified(new java.io.FileInputStream(file),snapshot)',prepare)
        self.assertEqual(privacy.count('discardable && ('),1)
        self.assertEqual(privacy.count('.equals(tag)'),4)
        self.assertIn('TAG_GPS_LATITUDE',privacy);self.assertIn('TAG_GPS_IMG_DIRECTION',privacy)
        self.assertIn('TAG_GPS_DEST_LONGITUDE',privacy);self.assertIn('TAG_XMP',privacy)
        self.assertIn('TAG_MAKER_NOTE',privacy);self.assertIn('TAG_USER_COMMENT',privacy)
        self.assertIn('TAG_IMAGE_DESCRIPTION',privacy);self.assertIn('exif.getLatLong()!=null',privacy)
        self.assertEqual(privacy.split('String[] uncertain = {',1)[1].split('};',1)[0].count('ExifInterface.TAG_GPS_'),32)
        self.assertLess(replace.index('if (rendered==original) return;'),replace.index('prepareArcSourceCopy'))
        self.assertLess(replace.index('prepareArcSourceCopy'),replace.index('publishedFile(ctx,uri)'))
        self.assertLess(replace.index('publishedFile(ctx,uri)'),replace.index('android.system.Os.rename'))
        self.assertLess(replace.index('android.system.Os.rename'),replace.index('saveArcSourceCopy(ctx,uri,source)'))
        self.assertIn('java.util.Arrays.equals(snapshot,digest(tmp))',replace)
        self.assertIn('source!=null && (source.clean ? arcCleanSourceRequested() : arcExactSourceRequested())',replace)
        self.assertIn('MediaStore.Images.Media.IS_PENDING,1',adapter)
        self.assertIn('MediaStore.Images.Media.IS_PENDING,0',adapter)
        self.assertIn('MediaStore.VOLUME_EXTERNAL_PRIMARY',adapter)
        self.assertIn('MediaStore.Images.Media.RELATIVE_PATH,relativePath',adapter)
        self.assertIn('resolver.update(row,values,null,null)==1',adapter)
        self.assertIn('resolver.delete(row,null,null)',adapter)
        self.assertNotIn('addLastImage',adapter);self.assertNotIn('setLastMediaScanned',adapter)
        self.assertNotIn('ExifHandler',adapter);self.assertNotIn('sendBroadcast',adapter)
        background=s[s.index('final boolean background = LumiaWindowsArc.backgroundEnabled()'):s.index('final byte[] pendingArc = background')]
        for gate in ('!request.image_capture_intent','request.process_type==Request.ProcessType.NORMAL','request.jpeg_images.size()==1','request.image_format==Request.ImageFormat.STD','request.remove_device_exif==Request.RemoveDeviceExif.OFF','MainActivity.useScopedStorage()','!main_activity.getStorageUtils().isUsingSAF()','RawPref.RAWPREF_JPEG_ONLY'):
            self.assertIn(gate,background)
        self.assertEqual(s.count('saveArcSourceCopy(ctx,uri,source)'),1)

    def test_clean_comparison_ordinary(self):
        with tempfile.TemporaryDirectory() as d:
            d=Path(d); java=d/'TestCleanComparison.java'
            java.write_text(r'''package net.sourceforge.opencamera;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

public final class TestCleanComparison {
    static void check(boolean value, String test) { if (!value) throw new AssertionError(test); }
    static byte[] ordinaryJPEG() throws Exception {
        BufferedImage im=new BufferedImage(32,24,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<24;y++) for(int x=0;x<32;x++) im.setRGB(x,y,((x*7)<<16)|((y*9)<<8)|((x+y)*3));
        ByteArrayOutputStream out=new ByteArrayOutputStream(); ImageIO.write(im,"JPEG",out); return out.toByteArray();
    }
    static byte[] withExif(byte[] jpeg, boolean le, boolean software, int orientation) throws Exception {
        byte[] comment="Neutral camera\0".getBytes(StandardCharsets.US_ASCII);
        int n=software?2:1, head=8+2+12*n+4;
        ByteBuffer b=ByteBuffer.allocate(head+(software?comment.length:0)).order(le?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN);
        b.put((byte)(le?'I':'M')).put((byte)(le?'I':'M')).putShort((short)42).putInt(8).putShort((short)n);
        // Legitimate ordinary EXIF field ordering; Software precedes orientation on purpose.
        if(software) b.putShort((short)0x0131).putShort((short)2).putInt(comment.length).putInt(head);
        b.putShort((short)0x0112).putShort((short)3).putInt(1).putShort((short)orientation).putShort((short)0).putInt(0);
        if(software)b.put(comment);
        ByteArrayOutputStream out=new ByteArrayOutputStream(); out.write(jpeg,0,2); out.write(255);out.write(225);
        int size=2+6+b.capacity(); out.write(size>>>8);out.write(size&255);out.write(new byte[]{'E','x','i','f',0,0});out.write(b.array());out.write(jpeg,2,jpeg.length-2);return out.toByteArray();
    }
    static byte[] nestedOrdinary(byte[] jpeg) throws Exception {
        // Ordinary linked IFD0 -> EXIF -> Interoperability, standard types.
        ByteBuffer b=ByteBuffer.allocate(98).order(ByteOrder.BIG_ENDIAN);
        b.put((byte)'M').put((byte)'M').putShort((short)42).putInt(8).putShort((short)3);
        b.putShort((short)0x0131).putShort((short)2).putInt(4).put(new byte[]{'A','p','p',0});
        b.putShort((short)0x0112).putShort((short)3).putInt(1).putShort((short)8).putShort((short)0);
        b.putShort((short)0x8769).putShort((short)4).putInt(1).putInt(50).putInt(0);
        b.putShort((short)2);
        b.putShort((short)0x9000).putShort((short)7).putInt(4).put(new byte[]{'0','2','2','0'});
        b.putShort((short)0xa005).putShort((short)4).putInt(1).putInt(80).putInt(0);
        b.putShort((short)1).putShort((short)1).putShort((short)2).putInt(4).put(new byte[]{'R','9','8',0}).putInt(0);
        byte[] t=b.array();
        ByteArrayOutputStream out=new ByteArrayOutputStream();out.write(jpeg,0,2);out.write(255);out.write(225);
        int size=2+6+t.length;out.write(size>>>8);out.write(size&255);out.write(new byte[]{'E','x','i','f',0,0});out.write(t);out.write(jpeg,2,jpeg.length-2);return out.toByteArray();
    }
    static byte[] coded(byte[] jpeg) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream(); out.write(jpeg,0,2); int p=2;
        while(p<jpeg.length) {
            int mark=jpeg[p+1]&255, len=((jpeg[p+2]&255)<<8)|(jpeg[p+3]&255);
            if(mark==0xda){out.write(jpeg,p,jpeg.length-p);return out.toByteArray();}
            if(mark!=0xe1)out.write(jpeg,p,len+2);
            p+=len+2;
        }
        throw new AssertionError("no scan");
    }
    static int orientation(byte[] jpeg) {
        // Candidate builds a fixed big-endian single-tag IFD directly after SOI.
        return ((jpeg[30]&255)<<8)|(jpeg[31]&255);
    }
    public static void main(String[] args) throws Exception {
        byte[] jpeg=ordinaryJPEG();
        check(LumiaArcSourceCompanion.ordinaryJpeg(jpeg),"baseline strict retains real plain JPEG");
        check(LumiaArcSourceCompanion.companionName("photo.jpg").equals("photo_ARC_SOURCE.jpg"),"strict naming unchanged");
        check(LumiaArcSourceCompanion.cleanCompanionName("photo.jpg").equals("photo_ARC_SOURCE_CLEAN.jpg"),"explicit separate clean name");
        for(boolean le:new boolean[]{false,true}) for(int orient:new int[]{1,6,8}) {
            byte[] original=withExif(jpeg,le,true,orient), before=original.clone();
            // No private data: Software string is ordinary neutral test metadata.
            byte[] hash=MessageDigest.getInstance("SHA-256").digest(original);
            check(Arrays.equals(original,LumiaArcSourceCompanion.readVerifiedContents(new ByteArrayInputStream(original),hash)),"verified source bytes");
            check(LumiaArcSourceCompanion.readVerified(new ByteArrayInputStream(original),hash)==null,"strict mode remains strict (ordinary Software metadata)");
            byte[] clean=LumiaArcSourceCompanion.cleanComparison(original);
            check(clean!=null&&LumiaArcSourceCompanion.ordinaryJpeg(clean),"sanitized qualifies strict");
            check(Arrays.equals(original,before),"never mutates source");
            check(Arrays.equals(coded(original),coded(clean)),"encoded image markers and scan unchanged");
            check(orientation(clean)==orient,"minimal safe orientation exact");
            check(!new String(clean,StandardCharsets.ISO_8859_1).contains("Neutral camera"),"Software not retained");
            BufferedImage a=ImageIO.read(new ByteArrayInputStream(original)), b=ImageIO.read(new ByteArrayInputStream(clean));
            check(Arrays.equals(a.getRGB(0,0,32,24,null,0,32),b.getRGB(0,0,32,24,null,0,32)),"decoded pixels exact");
            byte[] strict=withExif(jpeg,le,false,orient), digest=MessageDigest.getInstance("SHA-256").digest(strict);
            check(Arrays.equals(strict,LumiaArcSourceCompanion.readVerified(new ByteArrayInputStream(strict),digest)),"existing exact strict standard EXIF");
        }
        byte[] nested=nestedOrdinary(jpeg), nestedClean=LumiaArcSourceCompanion.cleanComparison(nested);
        check(nestedClean!=null && orientation(nestedClean)==8 && Arrays.equals(coded(nested),coded(nestedClean)),"linked ordinary owner-layout EXIF and interop, same coded image");
        check(Arrays.equals(jpeg,LumiaArcSourceCompanion.cleanComparison(jpeg)),"plain neutral baseline unchanged");
        System.out.println("PASS: 7 neutral real ordinary JPEG variants including linked Exif/Interop, TIFF II/MM, exact scan/pixels/orientation, strict mode unchanged");
    }
}
''')
            compiler=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
            result=subprocess.run(compiler+['-d',str(d),str(JAVA/'LumiaArcSourceCompanion.java'),str(java)],capture_output=True,text=True)
            self.assertEqual(result.returncode,0,result.stderr)
            result=subprocess.run(['java','-cp',str(d),'net.sourceforge.opencamera.TestCleanComparison'],capture_output=True,text=True)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertIn('PASS: 7 neutral real ordinary JPEG variants',result.stdout)

    def test_actual_helper_with_ordinary_jpeg_and_pending_lifecycle(self):
        with tempfile.TemporaryDirectory() as d:
            d=Path(d); java=d/'CompanionPositive.java'
            java.write_text('''package net.sourceforge.opencamera;
import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
class CompanionPositive {
 static int checks;
 static void ok(boolean b){checks++; if(!b)throw new AssertionError("check "+checks);}
 static byte[] neutralJpeg()throws Exception{
  BufferedImage im=new BufferedImage(32,24,BufferedImage.TYPE_INT_RGB);
  for(int y=0;y<24;y++)for(int x=0;x<32;x++)im.setRGB(x,y,((x*7)<<16)|((y*9)<<8)|100);
  ByteArrayOutputStream o=new ByteArrayOutputStream();ok(ImageIO.write(im,"jpeg",o));return o.toByteArray();
 }
 static byte[] exif(byte[] jpeg,boolean gps)throws Exception{
  // Valid standard APP1 EXIF, little-endian primary IFD, ordinary orientation
  // or a GPS IFD carrying the neutral version-number tag only.
  ByteBuffer t=ByteBuffer.allocate(gps?44:26).order(ByteOrder.LITTLE_ENDIAN);
  t.put((byte)'I').put((byte)'I').putShort((short)42).putInt(8).putShort((short)1);
  if(gps)t.putShort((short)0x8825).putShort((short)4).putInt(1).putInt(26);
  else t.putShort((short)0x0112).putShort((short)3).putInt(1).putShort((short)1).putShort((short)0);
  t.putInt(0);
  if(gps)t.putShort((short)1).putShort((short)0).putShort((short)1).putInt(4).put(new byte[]{2,3,0,0}).putInt(0);
  return withExif(jpeg,t.array());
 }
 static byte[] nestedExif(byte[] jpeg,boolean maker)throws Exception{
  ByteBuffer t=ByteBuffer.allocate(maker?44:64).order(ByteOrder.LITTLE_ENDIAN);
  t.put((byte)'I').put((byte)'I').putShort((short)42).putInt(8).putShort((short)1);
  t.putShort((short)0x8769).putShort((short)4).putInt(1).putInt(26).putInt(0);
  t.putShort((short)1);
  if(maker)t.putShort((short)0x927c).putShort((short)7).putInt(4).put(new byte[]{'T','E','S','T'}).putInt(0);
  else t.putShort((short)0x9003).putShort((short)2).putInt(20).putInt(44).putInt(0).put("2026:12:26 17:59:00\\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
  return withExif(jpeg,t.array());
 }
 static byte[] textTag(byte[] jpeg,int tag,String text,boolean nested)throws Exception{
  byte[] value=(text+"\\0").getBytes(java.nio.charset.StandardCharsets.US_ASCII);
  int dataOffset=nested?44:26;
  ByteBuffer t=ByteBuffer.allocate(dataOffset+value.length).order(ByteOrder.LITTLE_ENDIAN);
  t.put((byte)'I').put((byte)'I').putShort((short)42).putInt(8).putShort((short)1);
  if(nested)t.putShort((short)0x8769).putShort((short)4).putInt(1).putInt(26).putInt(0).putShort((short)1);
  t.putShort((short)tag).putShort((short)2).putInt(value.length).putInt(dataOffset).putInt(0).put(value);
  return withExif(jpeg,t.array());
 }
 static byte[] unknownNumericTag(byte[] jpeg)throws Exception{
  ByteBuffer t=ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN);
  t.put((byte)'I').put((byte)'I').putShort((short)42).putInt(8).putShort((short)1);
  t.putShort((short)0xcafe).putShort((short)3).putInt(1).putShort((short)1).putShort((short)0).putInt(0);
  return withExif(jpeg,t.array());
 }
 static byte[] thumbnailExif(byte[] jpeg,byte[] thumb)throws Exception{
  ByteBuffer t=ByteBuffer.allocate(68+thumb.length).order(ByteOrder.LITTLE_ENDIAN);
  t.put((byte)'I').put((byte)'I').putShort((short)42).putInt(8).putShort((short)1);
  t.putShort((short)0x0112).putShort((short)3).putInt(1).putShort((short)1).putShort((short)0).putInt(26);
  t.putShort((short)3).putShort((short)0x0103).putShort((short)3).putInt(1).putShort((short)6).putShort((short)0);
  t.putShort((short)0x0201).putShort((short)4).putInt(1).putInt(68);
  t.putShort((short)0x0202).putShort((short)4).putInt(1).putInt(thumb.length).putInt(0).put(thumb);
  return withExif(jpeg,t.array());
 }
 static byte[] withMarker(byte[] jpeg,int marker,byte[] payload)throws Exception{
  int size=payload.length+2;
  ByteArrayOutputStream b=new ByteArrayOutputStream();b.write(jpeg,0,2);b.write(255);b.write(marker);b.write(size>>8);b.write(size&255);b.write(payload);b.write(jpeg,2,jpeg.length-2);return b.toByteArray();
 }
 static byte[] withExif(byte[] jpeg,byte[] payload)throws Exception{
  int size=payload.length+8;
  ByteArrayOutputStream b=new ByteArrayOutputStream();b.write(jpeg,0,2);b.write(255);b.write(225);b.write(size>>8);b.write(size&255);b.write(new byte[]{'E','x','i','f',0,0});b.write(payload);b.write(jpeg,2,jpeg.length-2);return b.toByteArray();
 }
 static final class Observer implements LumiaArcSourceCompanion.Store<String>{
  final ByteArrayOutputStream contents=new ByteArrayOutputStream();List<String> phases=new ArrayList<>();String name,path;
  public String createPending(String n,String p){name=n;path=p;phases.add("pending");return "second";}
  public OutputStream open(String id){ok(id.equals("second")); phases.add("open");return new FilterOutputStream(contents){@Override public void close()throws IOException{super.close();phases.add("closed");}};}
  public boolean publish(String id){ok(id.equals("second"));ok(phases.get(phases.size()-1).equals("closed"));phases.add("published");return true;}
  public void delete(String id){throw new AssertionError("ordinary successful companion should not delete");}
 }
 public static void main(String[] args)throws Exception{
  byte[] jpeg=neutralJpeg();ok(LumiaArcSourceCompanion.ordinaryJpeg(jpeg));
  byte[] nativeExif=exif(jpeg,false);ok(LumiaArcSourceCompanion.ordinaryJpeg(nativeExif));
  byte[] dateExif=nestedExif(jpeg,false);ok(LumiaArcSourceCompanion.ordinaryJpeg(dateExif));
  ok(ImageIO.read(new ByteArrayInputStream(dateExif)).getHeight()==24);
  byte[] opaqueMaker=nestedExif(jpeg,true);ok(!LumiaArcSourceCompanion.ordinaryJpeg(opaqueMaker));
  ok(ImageIO.read(new ByteArrayInputStream(opaqueMaker)).getWidth()==32);
  // A normal JPEG with an existing valid GPS IFD is intentionally ineligible.
  byte[] existingGps=exif(jpeg,true);ok(!LumiaArcSourceCompanion.ordinaryJpeg(existingGps));
  ok(ImageIO.read(new ByteArrayInputStream(existingGps)).getWidth()==32);
  // Legitimate source metadata, not necessarily location. Only precisely
  // qualified shapes/literals are eligible; unknown/free text must be skipped.
  byte[] knownMake=textTag(jpeg,0x010f,"Microsoft",false);ok(LumiaArcSourceCompanion.ordinaryJpeg(knownMake));
  ok(ImageIO.read(new ByteArrayInputStream(knownMake)).getWidth()==32);
  byte[] artist=textTag(jpeg,0x013b,"Studio",false);ok(!LumiaArcSourceCompanion.ordinaryJpeg(artist));
  ok(ImageIO.read(new ByteArrayInputStream(artist)).getWidth()==32);
  byte[] owner=textTag(jpeg,0xa430,"Studio",true);ok(!LumiaArcSourceCompanion.ordinaryJpeg(owner));
  ok(ImageIO.read(new ByteArrayInputStream(owner)).getHeight()==24);
  byte[] zone=textTag(jpeg,0x9011,"+01:00",true);ok(!LumiaArcSourceCompanion.ordinaryJpeg(zone));
  ok(ImageIO.read(new ByteArrayInputStream(zone)).getHeight()==24);
  byte[] unknown=unknownNumericTag(jpeg);ok(!LumiaArcSourceCompanion.ordinaryJpeg(unknown));
  ok(ImageIO.read(new ByteArrayInputStream(unknown)).getWidth()==32);
  byte[] thumbnail=thumbnailExif(jpeg,jpeg);ok(LumiaArcSourceCompanion.ordinaryJpeg(thumbnail));
  ok(ImageIO.read(new ByteArrayInputStream(thumbnail)).getHeight()==24);
  // Ordinary ICC and Adobe color segments are unqualified by design.
  byte[] profile=java.awt.color.ICC_Profile.getInstance(java.awt.color.ColorSpace.CS_sRGB).getData();
  ByteArrayOutputStream icc=new ByteArrayOutputStream();icc.write(new byte[]{'I','C','C','_','P','R','O','F','I','L','E',0,1,1});icc.write(profile);
  byte[] iccJpeg=withMarker(jpeg,0xe2,icc.toByteArray());ok(!LumiaArcSourceCompanion.ordinaryJpeg(iccJpeg));
  byte[] adobe=withMarker(jpeg,0xee,new byte[]{'A','d','o','b','e',0,100,0,0,0,0,1});ok(!LumiaArcSourceCompanion.ordinaryJpeg(adobe));
  byte[] checksum=MessageDigest.getInstance("SHA-256").digest(nativeExif);
  byte[] copy=LumiaArcSourceCompanion.readVerified(new ByteArrayInputStream(nativeExif),checksum);ok(Arrays.equals(nativeExif,copy));
  ok(ImageIO.read(new ByteArrayInputStream(copy)).getHeight()==24);
  String name=LumiaArcSourceCompanion.companionName("IMG_20261226_175900.jpg");ok(name.equals("IMG_20261226_175900_ARC_SOURCE.jpg"));
  ok(LumiaArcSourceCompanion.companionName("IMG_20261226_175900_ARC_SOURCE.jpg")==null);
  ok(LumiaArcSourceCompanion.companionName("IMG_20261226_175900.JPEG").equals("IMG_20261226_175900_ARC_SOURCE.jpeg"));
  Observer obs=new Observer();ok(LumiaArcSourceCompanion.save(obs,"primary",name,"DCIM/Camera/",copy));
  ok(obs.name.equals(name));ok(obs.path.equals("DCIM/Camera/"));ok(Arrays.equals(copy,obs.contents.toByteArray()));
  ok(obs.phases.equals(Arrays.asList("pending","open","closed","published")));
  Observer skip=new Observer();ok(!LumiaArcSourceCompanion.save(skip,"primary",name,"DCIM/Camera/",null));ok(skip.phases.isEmpty());
  System.out.println("actual companion ordinary checks="+checks);
 }
}
''')
            compiler=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
            subprocess.run(compiler+['-source','8','-target','8','-Xlint:-options','-d',str(d),str(JAVA/'LumiaArcSourceCompanion.java'),str(java)],check=True)
            result=subprocess.run(['java','-cp',str(d),'net.sourceforge.opencamera.CompanionPositive'],text=True,capture_output=True)
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertIn('actual companion ordinary checks=38',result.stdout)
            print(result.stdout.strip())

# Synthetic HAL-shaped header: marker layout only, no real photo or location.
def hal_jpeg(gps=((5,5,1,b'\0\0\0\0\x64\0\0\0'),), orientation=None, tweak=None):
    def ifd(entries,at,next_at=0):
        head=struct.pack('<H',len(entries));data=b'';base=at+2+12*len(entries)+4
        for tag,kind,count,value in sorted(entries):
            if len(value)<=4: field=value.ljust(4,b'\0')
            else: field=struct.pack('<I',base+len(data));data+=value
            head+=struct.pack('<HHI',tag,kind,count)+field
        return head+struct.pack('<I',next_at)+data
    long=lambda v:struct.pack('<I',v)
    exif=[(0x829a,5,1,bytes(8)),(0x9286,7,12,b'ASCII\0\0\0note'),(0xa301,7,1,b'\0')]
    offsets=[0,0,0]
    for _ in range(2):
        first=[(0x0110,2,9,b'Lumia950\0'),(0x0131,2,8,b'neutral\0'),
               (0x8769,4,1,long(offsets[0])),(0x8825,4,1,long(offsets[1]))]
        if orientation: first.append((0x0112,3,1,struct.pack('<H',orientation)))
        zero=ifd(first,8,offsets[2])
        sub=ifd(exif,8+len(zero))
        geo=ifd(list(gps),8+len(zero)+len(sub))
        thumb=ifd([(0x0201,4,1,long(0)),(0x0202,4,1,long(4))],8+len(zero)+len(sub)+len(geo))
        offsets=[8+len(zero),8+len(zero)+len(sub),8+len(zero)+len(sub)+len(geo)]
    tiff=bytearray(b'II*\0'+long(8)+zero+sub+geo+thumb+b'unreferenced')
    if tweak: tweak(tiff,offsets)
    seg=lambda m,d:bytes((255,m))+struct.pack('>H',len(d)+2)+d
    head=b'\xff\xd8'
    tail=seg(0xdb,bytes(65))+seg(0xc0,bytes(9))+seg(0xc4,bytes(20))+seg(0xda,bytes(10))+b'\x11\x22\xff\x00\x33\xff\xd9'
    return head+seg(0xe1,b'Exif\0\0'+bytes(tiff))+tail, head, tail

class CleanHalTest(unittest.TestCase):
    def test_hal_shaped_header(self):
        rational=bytes((1,0,0,0,1,0,0,0))*3
        def loop(t,o): t[o[2]+2+24:o[2]+2+24+4]=struct.pack('<I',8)  # IFD1 next is ignored
        def self_next(t,o):
            n=struct.unpack_from('<H',t,8)[0];struct.pack_into('<I',t,10+12*n,8)
        def outside(t,o): struct.pack_into('<I',t,10+8,60000)  # first IFD0 value offset
        cases={'hal':(hal_jpeg(),True),
               'version':(hal_jpeg(gps=((0,1,4,b'\2\2\0\0'),)),True),
               'altref':(hal_jpeg(gps=((5,1,1,b'\0'),)),True),
               'oriented':(hal_jpeg(orientation=6),True),
               'thumbnext':(hal_jpeg(tweak=loop),True),
               'latitude':(hal_jpeg(gps=((2,5,3,rational),)),False),
               'altitude':(hal_jpeg(gps=((6,5,1,rational[:8]),)),False),
               'time':(hal_jpeg(gps=((7,5,3,rational),)),False),
               'date':(hal_jpeg(gps=((29,2,11,b'2000:01:01\0'),)),False),
               'direction':(hal_jpeg(gps=((17,5,1,rational[:8]),)),False),
               'loop':(hal_jpeg(tweak=self_next),False),
               'bounds':(hal_jpeg(tweak=outside),False),
               'badorientation':(hal_jpeg(orientation=9),False)}
        harness='''package net.sourceforge.opencamera;
import java.nio.file.*;
public final class CleanHal {
 public static void main(String[] a)throws Exception{
  for(String n:a){
   byte[] in=Files.readAllBytes(Paths.get(n)),out=LumiaArcSourceCompanion.cleanComparison(in);
   if(LumiaArcSourceCompanion.ordinaryJpeg(in)) throw new AssertionError("exact mode must stay strict "+n);
   if(out!=null) Files.write(Paths.get(n+".clean"),out);
  }
 }
}
'''
        with tempfile.TemporaryDirectory() as d:
            d=Path(d);(d/'CleanHal.java').write_text(harness)
            for name,((data,_,_),_) in cases.items(): (d/name).write_bytes(data)
            compiler=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
            subprocess.run(compiler+['-d',str(d),str(JAVA/'LumiaArcSourceCompanion.java'),str(d/'CleanHal.java')],check=True)
            subprocess.run(['java','-cp',str(d),'net.sourceforge.opencamera.CleanHal']+[str(d/n) for n in cases],check=True)
            for name,((_,head,tail),accepted) in cases.items():
                out=d/(name+'.clean')
                self.assertEqual(out.exists(),accepted,name)
                if not accepted: continue
                clean=out.read_bytes()
                fresh=b''
                if name=='oriented':
                    fresh=b'\xff\xe1\0\x22Exif\0\0MM\0*\0\0\0\x08\0\x01\x01\x12\0\x03\0\0\0\x01\0\x06'+bytes(6)
                self.assertEqual(clean,head+fresh+tail,name)

if __name__=='__main__':unittest.main()
