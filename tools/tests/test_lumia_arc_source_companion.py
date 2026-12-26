#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Ordinary source/host checks; does not execute Android MediaStore."""
from pathlib import Path
import shutil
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
        self.assertIn('!LumiaWindowsArc.flag("persist.debug.lumia.arc_keep_source")',prepare)
        self.assertIn('request.store_location || request.store_geo_direction || request.store_ypr',prepare)
        self.assertIn('!file.getName().equals(c.getString(0))',prepare)
        self.assertIn('!ctx.getPackageName().equals(c.getString(4))',prepare)
        self.assertIn('LumiaArcSourceCompanion.readVerified(new java.io.FileInputStream(file),snapshot)',prepare)
        self.assertIn('!sourceCompanionNoLocation(source)',prepare)
        self.assertIn('TAG_GPS_LATITUDE',privacy);self.assertIn('TAG_GPS_IMG_DIRECTION',privacy)
        self.assertIn('TAG_GPS_DEST_LONGITUDE',privacy);self.assertIn('TAG_XMP',privacy)
        self.assertIn('TAG_MAKER_NOTE',privacy);self.assertIn('TAG_USER_COMMENT',privacy)
        self.assertIn('TAG_IMAGE_DESCRIPTION',privacy);self.assertIn('exif.getLatLong()!=null',privacy)
        self.assertEqual(privacy.count('ExifInterface.TAG_GPS_'),32)
        self.assertLess(replace.index('if (rendered==original) return;'),replace.index('prepareArcSourceCopy'))
        self.assertLess(replace.index('prepareArcSourceCopy'),replace.index('publishedFile(ctx,uri)'))
        self.assertLess(replace.index('publishedFile(ctx,uri)'),replace.index('android.system.Os.rename'))
        self.assertLess(replace.index('android.system.Os.rename'),replace.index('saveArcSourceCopy(ctx,uri,source)'))
        self.assertIn('java.util.Arrays.equals(snapshot,digest(tmp))',replace)
        self.assertIn('source!=null && LumiaWindowsArc.flag("persist.debug.lumia.arc_keep_source")',replace)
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

if __name__=='__main__':unittest.main()
