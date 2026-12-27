// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;
import java.util.List;

/** Dormant baseline JPEG strip planner/assembler. Inspired by Lorenzo
 * Giannoccaro's GPL-3.0 Arco ParallelJpeg (cityman-camera); independent
 * implementation with exact header and entropy MCU qualification.
 * No Android encoder or capture path is wired to this code. */
final class LumiaStripJpeg {
    private static final int MCU=16, MAX_STRIPS=16, MAX_BYTES=32*1024*1024;
    private static final long MAX_PIXELS=40_000_000L;
    private LumiaStripJpeg() { }

    private static boolean geometry(int width,int height) {
        return width>0 && height>0 && width<=65535 && height<=65535 && (long)width*height<=MAX_PIXELS;
    }
    private static int ceilMcu(int n) { return (n+MCU-1)/MCU; }

    /** Ordinary equal MCU-row strips and at most one smaller final strip. */
    static int[] planHeights(int width,int height,int desired) {
        if (!geometry(width,height) || desired<2 || desired>MAX_STRIPS) return null;
        int perRow=ceilMcu(width);
        for (int n=desired;n<=MAX_STRIPS;n++) {
            int rows=ceilMcu((height+n-1)/n)*MCU;
            if ((long)perRow*(rows/MCU)>65535) continue;
            int count=(height+rows-1)/rows;
            if (count<2 || count>MAX_STRIPS) return null;
            int[] heights=new int[count];
            Arrays.fill(heights,rows);
            heights[count-1]=height-(count-1)*rows;
            return heights;
        }
        return null;
    }

    /** Returns a complete new JPEG or null for an unqualified ordinary strip
     * set. Inputs remain unchanged. Caller must retain the original one-shot
     * encoder and only use this after its actual strip producer is qualified. */
    static byte[] join(List<byte[]> strips,int width,int height) {
        if (!geometry(width,height) || strips==null || strips.size()<2 || strips.size()>MAX_STRIPS) return null;
        try {
            Info[] infos=new Info[strips.size()];
            int totalBytes=0,totalHeight=0,rows=0,interval=0;
            for (int i=0;i<infos.length;i++) {
                byte[] b=strips.get(i);
                require(b!=null && b.length<=MAX_BYTES-totalBytes);
                totalBytes+=b.length;
                Info info=parse(b);infos[i]=info;
                require(info.width==width && totalHeight<=height-info.height);
                if (i==0) {
                    rows=info.height;
                    require(rows%MCU==0);
                    long m=(long)ceilMcu(width)*(rows/MCU);
                    require(m>0 && m<=65535);
                    interval=(int)m;
                } else {
                    require(Arrays.equals(infos[0].header,info.header));
                }
                require(i==infos.length-1 ? info.height<=rows : info.height==rows);
                // The normal encoder's actual entropy must contain exactly the
                // expected baseline MCU blocks and only JPEG all-one end padding.
                verifyEntropy(b,info);
                totalHeight+=info.height;
            }
            require(totalHeight==height);
            Info first=infos[0];byte[] b=strips.get(0);
            ByteArrayOutputStream out=new ByteArrayOutputStream(totalBytes+64);
            out.write(b,0,first.heightPos);
            out.write(height>>>8);out.write(height&255);
            out.write(b,first.heightPos+2,first.sosPos-first.heightPos-2);
            out.write(255);out.write(0xdd);out.write(0);out.write(4);
            out.write(interval>>>8);out.write(interval&255);
            out.write(b,first.sosPos,first.dataStart-first.sosPos);
            for (int i=0;i<infos.length;i++) {
                Info info=infos[i];out.write(strips.get(i),info.dataStart,info.dataEnd-info.dataStart);
                if (i+1<infos.length) {out.write(255);out.write(0xd0+(i&7));}
            }
            out.write(255);out.write(0xd9);
            return out.toByteArray();
        } catch (Unqualified e) {
            return null;
        }
    }

    private static final class Unqualified extends Exception { }
    private static void require(boolean yes) throws Unqualified { if (!yes) throw new Unqualified(); }
    private static int u(byte[] b,int at) { return b[at]&255; }
    private static int be16(byte[] b,int at) { return u(b,at)*256+u(b,at+1); }

    private static final class Huffman {
        final int[] count,firstCode=new int[17],firstSymbol=new int[17];
        final byte[] symbols;
        Huffman(int[] count,byte[] symbols) throws Unqualified {
            this.count=count;this.symbols=symbols;
            int code=0,offset=0;
            for (int len=1;len<=16;len++) {
                firstCode[len]=code;firstSymbol[len]=offset;
                // JPEG reserves the all-one code for padding (no complete tree).
                require(code+count[len] < (1<<len));
                offset+=count[len];code=(code+count[len])<<1;
            }
            require(offset==symbols.length && offset>0);
        }
        int read(Bits bits) throws Unqualified {
            int code=0;
            for (int len=1;len<=16;len++) {
                code=(code<<1)|bits.bit();
                int i=code-firstCode[len];
                if (i>=0 && i<count[len]) return symbols[firstSymbol[len]+i]&255;
            }
            throw new Unqualified();
        }
    }

    private static final class Info {
        int width,height,heightPos,sosPos,dataStart,dataEnd;
        byte[] header;
        final int[] qId=new int[3],dcId=new int[3],acId=new int[3];
        final boolean[] quant=new boolean[4];
        final Huffman[][] huff=new Huffman[2][4];
    }

    private static boolean jfif(byte[] b,int p,int end) {
        return end-p==14 && u(b,p)=='J'&&u(b,p+1)=='F'&&u(b,p+2)=='I'&&u(b,p+3)=='F'&&u(b,p+4)==0 &&
                u(b,p+5)==1 && u(b,p+6)<=2 && u(b,p+7)<=2 && be16(b,p+8)>0 && be16(b,p+10)>0 &&
                u(b,p+12)==0 && u(b,p+13)==0;
    }

    private static Info parse(byte[] b) throws Unqualified {
        require(b.length>=4 && u(b,0)==255 && u(b,1)==216);
        Info info=new Info();boolean sof=false,app0=false;
        for (int p=2;p<b.length;) {
            require(p<=b.length-4 && u(b,p)==255);
            int marker=u(b,p+1),len=be16(b,p+2),a=p+4;
            require(len>=2 && len<=b.length-p-2);
            int end=p+2+len;
            switch (marker) {
                case 0xe0:
                    require(!app0 && jfif(b,a,end));app0=true;break;
                case 0xdb:
                    require(a<end);
                    for (int i=a;i<end;) {
                        require(end-i>=65);
                        int id=u(b,i++);require(id<=3 && !info.quant[id]);
                        for (int j=0;j<64;j++) require(u(b,i++)!=0);
                        info.quant[id]=true;
                    }
                    break;
                case 0xc4:
                    require(a<end);
                    for (int i=a;i<end;) {
                        require(end-i>=17);
                        int key=u(b,i++),type=key>>>4,id=key&15;
                        require(type<=1&&id<=3&&info.huff[type][id]==null);
                        int[] counts=new int[17];int sum=0;
                        for (int j=1;j<=16;j++){counts[j]=u(b,i++);sum+=counts[j];}
                        require(sum>0&&sum<=256&&sum<=end-i);
                        byte[] symbols=Arrays.copyOfRange(b,i,i+sum);i+=sum;
                        // Every symbol is from the baseline DC/AC alphabet.
                        boolean[] seen=new boolean[256];
                        for (byte value:symbols) {
                            int x=value&255;require(!seen[x]);seen[x]=true;
                            if (type==0) require(x<=11);
                            else require(x==0 || x==0xf0 || ((x&15)>=1 && (x&15)<=10));
                        }
                        info.huff[type][id]=new Huffman(counts,symbols);
                    }
                    break;
                case 0xc0:
                    require(!sof && len==17 && u(b,a)==8 && u(b,a+5)==3);
                    info.heightPos=a+1;info.height=be16(b,a+1);info.width=be16(b,a+3);
                    require(geometry(info.width,info.height));
                    for (int c=0;c<3;c++) {
                        int i=a+6+c*3;
                        require(u(b,i)==c+1 && u(b,i+1)==(c==0?0x22:0x11));
                        int q=u(b,i+2);require(q<=3);info.qId[c]=q;
                    }
                    sof=true;break;
                case 0xda:
                    require(sof&&len==12&&u(b,a)==3 && u(b,a+7)==0 && u(b,a+8)==63 && u(b,a+9)==0);
                    for (int c=0;c<3;c++) {
                        require(u(b,a+1+c*2)==c+1 && info.quant[info.qId[c]]);
                        int sel=u(b,a+2+c*2),dc=sel>>>4,ac=sel&15;
                        require(dc<=3&&ac<=3&&info.huff[0][dc]!=null&&info.huff[1][ac]!=null);
                        info.dcId[c]=dc;info.acId[c]=ac;
                    }
                    info.sosPos=p;info.dataStart=end;
                    // Byte-for-byte complete header equivalence, except height.
                    // Includes all actual DQT/DHT and SOF/SOS selector layout.
                    info.header=Arrays.copyOf(b,end);
                    info.header[info.heightPos]=0;info.header[info.heightPos+1]=0;
                    for (int i=end;i<b.length;) {
                        if (u(b,i++)!=255) continue;
                        require(i<b.length);int code=u(b,i++);
                        if (code==0) continue;
                        require(code==0xd9&&i==b.length);
                        info.dataEnd=i-2;require(info.dataEnd>info.dataStart);
                        return info;
                    }
                    throw new Unqualified();
                default:
                    // No APP metadata except a fixed JFIF, DRI, progressive,
                    // multiple scans, or unknown markers in this narrow helper.
                    throw new Unqualified();
            }
            p=end;
        }
        throw new Unqualified();
    }

    private static final class Bits {
        final byte[] bytes;final int end;int pos,current,left;
        Bits(byte[] bytes,int start,int end){this.bytes=bytes;this.pos=start;this.end=end;}
        int bit() throws Unqualified {
            if (left==0) {
                require(pos<end);current=u(bytes,pos++);left=8;
                if (current==255) require(pos<end&&u(bytes,pos++)==0);
            }
            return (current>>--left)&1;
        }
        void skip(int n) throws Unqualified {for(int i=0;i<n;i++) bit();}
        void finish() throws Unqualified {
            require(pos==end && (current&((1<<left)-1))==((1<<left)-1));
        }
    }

    private static void block(Bits bits,Huffman dc,Huffman ac) throws Unqualified {
        bits.skip(dc.read(bits));
        for (int k=1;k<64;) {
            int symbol=ac.read(bits);
            if (symbol==0) return;
            if (symbol==0xf0) {k+=16;require(k<=64);continue;}
            int run=symbol>>>4,size=symbol&15;
            require(k+run<64&&size>0&&size<=10);
            k+=run+1;bits.skip(size);
        }
    }

    private static void verifyEntropy(byte[] b,Info info) throws Unqualified {
        Bits bits=new Bits(b,info.dataStart,info.dataEnd);
        int count=ceilMcu(info.width)*ceilMcu(info.height);
        for (int m=0;m<count;m++) {
            for (int c=0;c<3;c++) {
                int blocks=c==0?4:1;
                for (int i=0;i<blocks;i++) block(bits,info.huff[0][info.dcId[c]],info.huff[1][info.acId[c]]);
            }
        }
        bits.finish();
    }
}
