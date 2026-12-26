#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Compile actual dormant strip assembler and real neutral ImageIO JPEGs."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
ROOT=Path(__file__).resolve().parents[2]
JAVA=ROOT/'app/src/main/java/net/sourceforge/opencamera'

class StripJpegTest(unittest.TestCase):
    def test_actual_real_jpeg_strips_and_decode(self):
        with tempfile.TemporaryDirectory() as d:
            d=Path(d); java=d/'StripPositive.java'
            java.write_text('''package net.sourceforge.opencamera;
import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.*;
import javax.imageio.stream.ImageOutputStream;
import java.util.*;
class StripPositive {
 static int checks,images,pixels;static long compared;
 static void ok(boolean b){checks++;if(!b)throw new AssertionError("check "+checks);}
 static BufferedImage neutral(int w,int h,boolean colour){
  BufferedImage im=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
  for(int y=0;y<h;y++)for(int x=0;x<w;x++){
   int l=(x*5+y*3+((x/9+y/7)&1)*71)%230+10;
   int r=colour?Math.min(255,l+(x/16%2)*18):l;
   int g=l;int b=colour?Math.max(0,l-(y/16%2)*18):l;
   im.setRGB(x,y,(r<<16)|(g<<8)|b);
  }return im;
 }
 static byte[] encode(BufferedImage image,float quality)throws Exception{
  Iterator<ImageWriter> it=ImageIO.getImageWritersByFormatName("jpeg");ImageWriter writer=it.next();
  ByteArrayOutputStream bytes=new ByteArrayOutputStream();
  try(ImageOutputStream stream=ImageIO.createImageOutputStream(bytes)){
   writer.setOutput(stream);ImageWriteParam params=writer.getDefaultWriteParam();
   params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);params.setCompressionQuality(quality);
   params.setProgressiveMode(ImageWriteParam.MODE_DISABLED);
   writer.write(null,new IIOImage(image,null,null),params);stream.flush();
  }finally{writer.dispose();}
  images++;return bytes.toByteArray();
 }
 static BufferedImage decode(byte[] jpeg)throws Exception{return ImageIO.read(new ByteArrayInputStream(jpeg));}
 static List<byte[]> strips(BufferedImage im,int[] rows,float q)throws Exception{
  List<byte[]> parts=new ArrayList<>();int y=0;
  for(int n:rows){parts.add(encode(im.getSubimage(0,y,im.getWidth(),n),q));y+=n;}
  ok(y==im.getHeight());return parts;
 }
 static void markerChecks(byte[] jpg,int w,int h,int rows,int count){
  int p=2,foundDRI=0,foundSOF=0,foundSOS=0,rst=0;
  while(p<jpg.length){int marker=jpg[p+1]&255, len=((jpg[p+2]&255)<<8)|(jpg[p+3]&255);
   if(marker==0xdd){ok(len==4);ok((((jpg[p+4]&255)<<8)|(jpg[p+5]&255))==((w+15)/16)*(rows/16));foundDRI++;}
   if(marker==0xc0){ok((((jpg[p+5]&255)<<8)|(jpg[p+6]&255))==h);ok((((jpg[p+7]&255)<<8)|(jpg[p+8]&255))==w);foundSOF++;}
   p+=len+2;if(marker==0xda){foundSOS++;break;}}
  ok(foundSOF==1&&foundSOS==1&&foundDRI==1);
  while(p<jpg.length){if((jpg[p++]&255)!=255)continue;int m=jpg[p++]&255;if(m==0)continue;if(m==0xd9){ok(p==jpg.length);break;}ok(m==0xd0+(rst&7));rst++;}
  ok(rst==count-1);
 }
 static void compare(int w,int h,int desired,boolean colour)throws Exception{compare(w,h,desired,colour,0.86f);}
 static void compare(int w,int h,int desired,boolean colour,float quality)throws Exception{
  BufferedImage im=neutral(w,h,colour);int[] rows=LumiaStripJpeg.planHeights(w,h,desired);ok(rows!=null);
  List<byte[]> parts=strips(im,rows,quality);List<byte[]> saved=new ArrayList<>();for(byte[] b:parts)saved.add(b.clone());
  byte[] joined=LumiaStripJpeg.join(parts,w,h);ok(joined!=null);
  for(int i=0;i<parts.size();i++)ok(Arrays.equals(parts.get(i),saved.get(i)));
  markerChecks(joined,w,h,rows[0],parts.size());
  BufferedImage actual=decode(joined),full=decode(encode(im,quality));
  ok(actual.getWidth()==w&&actual.getHeight()==h&&full.getWidth()==w&&full.getHeight()==h);
  int diff=0,maxDelta=0;
  for(int y=0;y<h;y++)for(int x=0;x<w;x++){
   int a=actual.getRGB(x,y),b=full.getRGB(x,y);if(a!=b)diff++;
   for(int sh:new int[]{0,8,16})maxDelta=Math.max(maxDelta,Math.abs((a>>sh&255)-(b>>sh&255)));
   compared++;
  }
  System.out.println("decoded "+w+"x"+h+" colour="+colour+" q="+quality+" strips="+rows.length+" differing="+diff+" max-channel-delta="+maxDelta);
  ok(diff==0);
  pixels+=w*h;
 }
 public static void main(String[] args)throws Exception{
  ok(Arrays.equals(LumiaStripJpeg.planHeights(5344,3744,4),new int[]{944,944,944,912}));
  ok(Arrays.equals(LumiaStripJpeg.planHeights(8192,4800,2),new int[]{1600,1600,1600}));
  compare(64,64,2,false);compare(78,70,3,false);compare(79,71,3,false);
  compare(32,176,11,false);compare(128,96,4,true);compare(78,70,3,true);compare(142,130,4,true,0.95f);
  // Both ordinary independently encoded valid JPEGs, different quant tables.
  BufferedImage im=neutral(64,64,true);List<byte[]> different=new ArrayList<>();
  different.add(encode(im.getSubimage(0,0,64,32),0.50f));different.add(encode(im.getSubimage(0,32,64,32),0.90f));
  ok(decode(different.get(0)).getHeight()==32&&decode(different.get(1)).getHeight()==32);
  ok(LumiaStripJpeg.join(different,64,64)==null);
  // Ordinary valid strip images whose heights cannot form complete MCU rows.
  List<byte[]> unaligned=strips(im,new int[]{30,34},0.86f);
  ok(decode(unaligned.get(0)).getHeight()==30);ok(LumiaStripJpeg.join(unaligned,64,64)==null);
  System.out.println("actual strip ordinary checks="+checks+" genuine-encoded-jpegs="+images+" compared-pixels="+compared);
 }
}
''')
            compiler=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
            subprocess.run(compiler+['-source','8','-target','8','-Xlint:-options','-d',str(d),str(JAVA/'LumiaStripJpeg.java'),str(java)],check=True)
            result=subprocess.run(['java','-cp',str(d),'net.sourceforge.opencamera.StripPositive'],capture_output=True,text=True)
            print(result.stdout.strip())
            self.assertEqual(result.returncode,0,result.stderr)
            self.assertIn('actual strip ordinary checks=',result.stdout)

    def test_independent_libjpeg_producer_and_decode(self):
        try:
            from PIL import Image, features
        except ImportError:
            self.skipTest('Pillow/libjpeg optional independent producer not installed')
        import io
        with tempfile.TemporaryDirectory() as d:
            d=Path(d); java=d/'JoinFiles.java'
            java.write_text('''package net.sourceforge.opencamera;
import java.nio.file.*;import java.util.*;
class JoinFiles {
 public static void main(String[] args)throws Exception{
   int w=Integer.parseInt(args[0]),h=Integer.parseInt(args[1]);
   List<byte[]> parts=new ArrayList<>();for(int i=3;i<args.length;i++)parts.add(Files.readAllBytes(Paths.get(args[i])));
   byte[] out=LumiaStripJpeg.join(parts,w,h);
   if(out==null){System.out.println("unqualified ordinary set");return;}
   Files.write(Paths.get(args[2]),out);System.out.println("complete "+out.length);
 }
}
''')
            compiler=[shutil.which('javac')] if shutil.which('javac') else ['java','-m','jdk.compiler/com.sun.tools.javac.Main']
            subprocess.run(compiler+['-source','8','-target','8','-Xlint:-options','-d',str(d),str(JAVA/'LumiaStripJpeg.java'),str(java)],check=True)
            count=0; pixels=0
            def encode(im,quality=86,optimize=False):
                out=io.BytesIO();im.save(out,format='JPEG',quality=quality,subsampling=2,optimize=optimize,progressive=False)
                return out.getvalue()
            def run(parts,w,h,label,expected):
                nonlocal count
                paths=[]
                for i,b in enumerate(parts):
                    path=d/(label+str(i)+'.jpg');path.write_bytes(b);paths.append(path)
                out=d/(label+'-joined.jpg')
                p=subprocess.run(['java','-cp',str(d),'net.sourceforge.opencamera.JoinFiles',str(w),str(h),str(out),*(str(x) for x in paths)],capture_output=True,text=True,check=True)
                self.assertEqual(expected,out.exists(),p.stdout)
                for path,original in zip(paths,parts):self.assertEqual(path.read_bytes(),original)
                count+=len(parts)
                return out
            for i,(w,h,rows,colour,q) in enumerate([(96,72,[32,32,8],False,86),(79,71,[32,32,7],True,86),(128,96,[48,48],True,86),(32,176,[16]*11,True,86),(142,130,[48,48,34],True,95)]):
                im=Image.new('RGB',(w,h))
                im.putdata([((min(255,l+(x//16%2)*18) if colour else l),l,(max(0,l-(y//16%2)*18) if colour else l))
                            for y in range(h) for x in range(w) for l in [(x*5+y*3+((x//9+y//7)&1)*71)%230+10]])
                parts=[];y=0
                for n in rows:parts.append(encode(im.crop((0,y,w,y+n)),q));y+=n
                self.assertEqual(y,h)
                joined=run(parts,w,h,'ordinary'+str(i),True)
                with Image.open(joined) as actual, Image.open(io.BytesIO(encode(im,q))) as reference:
                    self.assertEqual(actual.size,reference.size)
                    self.assertEqual(actual.tobytes(),reference.tobytes())
                pixels+=w*h;count+=1
            # Genuine optimized JPEGs: identical quantization quality but
            # different encoder-derived Huffman tables must not be combined.
            im=Image.new('RGB',(64,64));im.putdata([((x*4+y*7)%256,(x*x+y*11)%256,(y*y+x*17)%256) for y in range(64) for x in range(64)])
            parts=[encode(im.crop((0,0,64,32)),optimize=True),encode(im.crop((0,32,64,64)),optimize=True)]
            def tables(b,marker):
                p=2;out=[]
                while p<len(b):
                    m=b[p+1];n=int.from_bytes(b[p+2:p+4],'big')
                    if m==0xda:break
                    if m==marker:out.append(b[p:p+2+n])
                    p+=2+n
                return out
            self.assertEqual(tables(parts[0],0xdb),tables(parts[1],0xdb))
            self.assertNotEqual(tables(parts[0],0xc4),tables(parts[1],0xc4))
            for b in parts:
                with Image.open(io.BytesIO(b)) as image:self.assertEqual(image.size,(64,32))
            run(parts,64,64,'optimized',False)
            print('independent Pillow/libjpeg',features.version_codec('jpg'), 'genuine encoded JPEGs=',count,'exact decoded pixels=',pixels)

if __name__=='__main__':unittest.main()
