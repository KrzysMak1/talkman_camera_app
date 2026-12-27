// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.imageio.ImageIO;

public final class OpcMetadataProbe {
    private static long cases, copied;
    private static final byte[] XMP_NS="http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII);
    private static final String[] TYPES={"Lumia.LivingImage", "Lumia.LivingImage.Rich",
        "Lumia.LivingImage.Disabled","Lumia.LivingImage.Rich.Disabled","Lumia.Rich"};

    private static byte[] concat(byte[] a,byte[] b) {
        byte[] out=new byte[a.length+b.length];
        System.arraycopy(a,0,out,0,a.length); System.arraycopy(b,0,out,a.length,b.length);
        return out;
    }

    private static byte[] jpeg(int w,int h) throws Exception {
        BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<h;y++) for(int x=0;x<w;x++) {
            int r=(x*13+y*7)&255, g=(x*3+y*17)&255,b=(x*5+y*11)&255;
            image.setRGB(x,y,(r<<16)|(g<<8)|b);
        }
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        if(!ImageIO.write(image,"jpeg",bytes)) throw new AssertionError("JPEG writer unavailable");
        return bytes.toByteArray();
    }

    private static byte[] insert(byte[] jpeg,int at,byte[] payload) {
        byte[] out=new byte[jpeg.length+payload.length+4];
        System.arraycopy(jpeg,0,out,0,at);
        out[at]=(byte)0xff; out[at+1]=(byte)0xe1;
        out[at+2]=(byte)((payload.length+2)>>>8); out[at+3]=(byte)(payload.length+2);
        System.arraycopy(payload,0,out,at+4,payload.length);
        System.arraycopy(jpeg,at,out,at+4+payload.length,jpeg.length-at);
        return out;
    }

    private static int firstSegmentEnd(byte[] j) {
        if((j[2]&255)!=255 || (j[3]&255)!=224) throw new AssertionError("expected JFIF APP0");
        return 4+((j[4]&255)<<8)+(j[5]&255);
    }

    private static byte[] exif() {
        // Exif signature and ordinary little-endian TIFF with a valid empty IFD0.
        return new byte[]{'E','x','i','f',0,0,'I','I',42,0,8,0,0,0,0,0,0,0,0,0};
    }

    private static byte[] xmp(boolean hasType,int padding) {
        String desc="<rdf:Description xmlns:dc=\"http://purl.org/dc/elements/1.1/\" rdf:about=\"\"><dc:description>Neutral</dc:description></rdf:Description>";
        if(hasType) desc+="<rdf:Description xmlns:MicrosoftPhoto=\"http://ns.microsoft.com/photo/1.0/\" rdf:about=\"\"><MicrosoftPhoto:ItemSubType>Lumia.Rich</MicrosoftPhoto:ItemSubType></rdf:Description>";
        String xml="<x:xmpmeta xmlns:x=\"adobe:ns:meta/\"><rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"+
                desc+"</rdf:RDF></x:xmpmeta>"+" ".repeat(padding);
        return concat(XMP_NS,xml.getBytes(StandardCharsets.UTF_8));
    }

    private static void samePixels(byte[] a,byte[] b) throws Exception {
        BufferedImage x=ImageIO.read(new ByteArrayInputStream(a)), y=ImageIO.read(new ByteArrayInputStream(b));
        if(x==null || y==null || x.getWidth()!=y.getWidth() || x.getHeight()!=y.getHeight())
            throw new AssertionError("ordinary JPEG decode dimensions");
        for(int i=0;i<x.getHeight();i++) for(int j=0;j<x.getWidth();j++)
            if(x.getRGB(j,i)!=y.getRGB(j,i)) throw new AssertionError("JPEG decoded pixels differ");
    }

    private static void check(byte[] input,String subtype,boolean unchanged,byte[] tail) throws Exception {
        byte[] original=input.clone();
        byte[] baseline=BaselineLumiaOpcPackage.withSubType(input,subtype);
        byte[] actual=LumiaOpcPackage.withSubType(input,subtype);
        if(!Arrays.equals(baseline,actual) || !Arrays.equals(input,original))
            throw new AssertionError("metadata output or input identity differs");
        if((baseline==input)!=unchanged || (actual==input)!=unchanged)
            throw new AssertionError("original identity contract differs");
        if(tail!=null&&!Arrays.equals(tail,Arrays.copyOfRange(actual,actual.length-tail.length,actual.length)))
            throw new AssertionError("opaque appended tail changed");
        samePixels(input,actual);
        if(!unchanged) {
            if(!subtype.equals(LumiaOpcPackage.subTypeOf(actual))) throw new AssertionError("subtype absent");
            copied+=actual.length; // one former full BAOS output copy per transformed asset
        }
        cases++;
    }

    public static void main(String[] args) throws Exception {
        byte[] tail={0x21,0x33,0x45,0x67,0x78,0x12,0x23}; // opaque JPEG trailing bytes, not a media file
        for(int w:new int[]{16,63,128}) for(int h:new int[]{16,31,64}) {
            byte[] plain=jpeg(w,h);
            byte[] withExif=insert(plain,firstSegmentEnd(plain),exif());
            for(String subtype:TYPES) {
                check(plain,subtype,false,null);
                check(withExif,subtype,false,null);
                check(concat(withExif,tail),subtype,false,tail);
                for(int padding:new int[]{0,512,8192}) {
                    byte[] priorXmp=insert(withExif,firstSegmentEnd(withExif)+4+exif().length,xmp(false,padding));
                    check(priorXmp,subtype,false,null);
                    check(concat(priorXmp,tail),subtype,false,tail);
                    byte[] already=insert(withExif,firstSegmentEnd(withExif)+4+exif().length,xmp(true,padding));
                    check(already,subtype,true,null);
                }
            }
        }
        // Unchanged other public container builder: opaque stored fixture payloads,
        // fixed DOS timestamps, independent of codec or playable video.
        byte[] main=jpeg(32,32), poster=jpeg(16,16), opaque={1,2,3,4};
        byte[] a=BaselineLumiaOpcPackage.build(main,poster,opaque,100,200);
        byte[] b=LumiaOpcPackage.build(main,poster,opaque,100,200);
        if(!Arrays.equals(a,b)) throw new AssertionError("unmodified package output changed");
        System.out.println("ordinary JPEG cases="+cases+" modeled whole-output copy bytes avoided="+copied);
    }
}
