// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Objects;

/** Read-only snapshot and optional independent JPEG publication.
 * Inspired by Arco's optional original JPEG alongside processed output (Lorenzo
 * Giannoccaro, https://github.com/giannoccarol/cityman-camera); original code. */
final class LumiaArcSourceCompanion {
    static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final String SUFFIX = "_ARC_SOURCE";
    private LumiaArcSourceCompanion() { }

    static String companionName(String original) {
        if (original == null || original.indexOf('/') >= 0 || original.indexOf('\\') >= 0)
            return null;
        int dot = original.lastIndexOf('.');
        if (dot <= 0) return null;
        String extension = original.substring(dot).toLowerCase(Locale.ROOT);
        if (!".jpg".equals(extension) && !".jpeg".equals(extension)) return null;
        String stem = original.substring(0, dot);
        if (stem.toUpperCase(Locale.ROOT).endsWith(SUFFIX)) return null;
        return stem + SUFFIX + extension;
    }

    /** Separate opt-in name. A clean comparison is NOT the original metadata. */
    static String cleanCompanionName(String original) {
        if (original == null) return null;
        int dot = original.lastIndexOf('.');
        if (dot <= 0 || original.substring(0,dot).toUpperCase(Locale.ROOT).endsWith(SUFFIX + "_CLEAN")) return null;
        String exact = companionName(original);
        if (exact == null) return null;
        int extension = exact.lastIndexOf('.');
        return exact.substring(0,extension) + "_CLEAN" + exact.substring(extension);
    }

    /** Exact previously accepted native bytes, never a new encoder or EXIF write. */
    static byte[] readVerified(InputStream source, byte[] expectedDigest) throws IOException {
        byte[] bytes = readVerifiedContents(source,expectedDigest);
        return bytes != null && ordinaryJpeg(bytes) ? bytes : null;
    }

    /** Identity/digest only. Callers must separately enforce their metadata policy. */
    static byte[] readVerifiedContents(InputStream source, byte[] expectedDigest) throws IOException {
        if (source == null) return null;
        try (InputStream in = source) {
            if (expectedDigest == null || expectedDigest.length != 32) return null;
            MessageDigest digest;
            try {
                digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new IOException(e);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[65536];
            for (int n; (n = in.read(buffer)) != -1; ) {
                if (n > MAX_BYTES - out.size()) return null;
                digest.update(buffer, 0, n);
                out.write(buffer, 0, n);
            }
            if (!MessageDigest.isEqual(expectedDigest, digest.digest())) return null;
            return out.toByteArray();
        }
    }

    private static int u(byte[] b, int i) { return b[i] & 255; }
    private static boolean begins(byte[] b, int p, int end, String s) {
        if (end - p < s.length()) return false;
        for (int i=0; i<s.length(); i++) if (u(b,p+i) != s.charAt(i)) return false;
        return true;
    }

    private static int u16(byte[] b,int p,boolean little) {
        return little ? u(b,p)|(u(b,p+1)<<8) : (u(b,p)<<8)|u(b,p+1);
    }
    private static long u32(byte[] b,int p,boolean little) {
        long a=u16(b,p,little),z=u16(b,p+2,little);
        return little ? a|(z<<16) : (a<<16)|z;
    }

    private static boolean mark(boolean[] used,int start,int length) {
        if (start<0 || length<0 || start>used.length || length>used.length-start) return false;
        for (int i=start;i<start+length;i++) if (used[i]) return false;
        for (int i=start;i<start+length;i++) used[i]=true;
        return true;
    }

    private static boolean exact(byte[] b,int at,int len,String value) {
        return len==value.length() && begins(b,at,at+len,value);
    }

    private static boolean dateTime(byte[] b,int at,int len) {
        if (len!=20 || u(b,at+19)!=0) return false;
        for (int i=0;i<19;i++) {
            int c=u(b,at+i);
            if (i==4 || i==7 || i==13 || i==16) { if (c!=':') return false; }
            else if (i==10) { if (c!=' ') return false; }
            else if (c<'0' || c>'9') return false;
        }
        return true;
    }

    private static boolean subSeconds(byte[] b,int at,int len) {
        if (len<2 || len>10 || u(b,at+len-1)!=0) return false;
        for (int i=0;i<len-1;i++) if (u(b,at+i)<'0' || u(b,at+i)>'9') return false;
        return true;
    }

    private static boolean rational(byte[] b,int at,int type,long count,boolean little) {
        if ((type!=5 && type!=10) || count!=1) return false;
        return u32(b,at+4,little)!=0;
    }

    private static final int PRIMARY=0, EXIF=1, INTEROP=2, THUMB=3;

    /** Strict standard-tag/type/shape allowlist, not a denylist. Unknown,
     * opaque, owner/name/comment text and arbitrary manufacturer strings
     * remain ineligible. Only exact known device labels are accepted as text. */
    private static boolean safeTag(byte[] b,int at,int len,int kind,int tag,int type,long count,boolean little) {
        if (kind==PRIMARY || kind==THUMB) {
            switch (tag) {
                case 0x0100: case 0x0101:
                    return count==1 && ((type==3 && u16(b,at,little)>0) || (type==4 && u32(b,at,little)>0));
                case 0x0102:
                    if (type!=3 || (count!=1 && count!=3)) return false;
                    for (int i=0;i<count;i++) if (u16(b,at+2*i,little)!=8) return false;
                    return true;
                case 0x0103: // JPEG or uncompressed, exact ordinary compression field
                    return type==3 && count==1 && (u16(b,at,little)==6 || u16(b,at,little)==1);
                case 0x0106:
                    return type==3 && count==1 && (u16(b,at,little)==2 || u16(b,at,little)==6);
                case 0x0112:
                    return type==3 && count==1 && u16(b,at,little)>=1 && u16(b,at,little)<=8;
                case 0x0115:
                    return type==3 && count==1 && (u16(b,at,little)==1 || u16(b,at,little)==3);
                case 0x011a: case 0x011b:
                    return type==5 && rational(b,at,type,count,little);
                case 0x0128:
                    return type==3 && count==1 && u16(b,at,little)>=1 && u16(b,at,little)<=3;
                case 0x0213:
                    return type==3 && count==1 && (u16(b,at,little)==1 || u16(b,at,little)==2);
                case 0x0132:
                    return type==2 && dateTime(b,at,len);
                case 0x010f:
                    return kind==PRIMARY && type==2 && (exact(b,at,len,"Microsoft\0") ||
                            exact(b,at,len,"Microsoft Mobile\0") || exact(b,at,len,"Nokia\0"));
                case 0x0110:
                    return kind==PRIMARY && type==2 && (exact(b,at,len,"Lumia 950\0") ||
                            exact(b,at,len,"Lumia 950 XL\0") || exact(b,at,len,"Microsoft Lumia 950\0") ||
                            exact(b,at,len,"Microsoft Lumia 950 XL\0"));
                case 0x8769:
                    return kind==PRIMARY && type==4 && count==1;
                case 0x0201: case 0x0202:
                    return kind==THUMB && type==4 && count==1;
                default: return false;
            }
        }
        if (kind==INTEROP) {
            if (tag==1) return type==2 && (exact(b,at,len,"R98\0") || exact(b,at,len,"R03\0") || exact(b,at,len,"THM\0"));
            if (tag==2) return type==7 && exact(b,at,len,"0100");
            return false;
        }
        if (kind!=EXIF) return false;
        switch (tag) {
            case 0x829a: case 0x829d: case 0x9202: case 0x9205: case 0x9206: case 0x920a:
            case 0xa20e: case 0xa20f: case 0xa404:
                return type==5 && rational(b,at,type,count,little);
            case 0x9201: case 0x9203: case 0x9204:
                return type==10 && rational(b,at,type,count,little);
            case 0x8822: case 0x8827: case 0x8830: case 0x9207: case 0x9208: case 0x9209:
            case 0xa210: case 0xa217: case 0xa401: case 0xa402: case 0xa403: case 0xa405:
            case 0xa406: case 0xa407: case 0xa408: case 0xa409: case 0xa40a: case 0xa40c:
                return type==3 && count==1;
            case 0x8831: case 0x8832: case 0x8833:
                return type==4 && count==1;
            case 0xa001:
                return type==3 && count==1 && (u16(b,at,little)==1 || u16(b,at,little)==65535);
            case 0xa002: case 0xa003:
                return count==1 && ((type==3 && u16(b,at,little)>0) || (type==4 && u32(b,at,little)>0));
            case 0x9000:
                return type==7 && (exact(b,at,len,"0220") || exact(b,at,len,"0230") || exact(b,at,len,"0231") || exact(b,at,len,"0232"));
            case 0xa000:
                return type==7 && exact(b,at,len,"0100");
            case 0x9101:
                return type==7 && count==4 && ((u(b,at)==1 && u(b,at+1)==2 && u(b,at+2)==3 && u(b,at+3)==0) ||
                        (u(b,at)==4 && u(b,at+1)==5 && u(b,at+2)==6 && u(b,at+3)==0));
            case 0x9003: case 0x9004:
                return type==2 && dateTime(b,at,len);
            case 0x9290: case 0x9291: case 0x9292:
                return type==2 && subSeconds(b,at,len);
            case 0xa300:
                return type==7 && count==1 && u(b,at)==3;
            case 0xa301:
                return type==7 && count==1 && u(b,at)==1;
            case 0xa005:
                return type==4 && count==1;
            default: return false;
        }
    }

    /** Standard TIFF IFD graph, each accepted field explicitly typed. Every
     * non-padding byte is accounted for; no opaque fields or arbitrary
     * unreferenced payload. A thumbnail is accepted only as a separate strict
     * baseline JPEG without EXIF and other metadata. */
    private static boolean ordinaryExif(byte[] b,int base,int end) {
        if (end-base<8) return false;
        boolean little=begins(b,base,end,"II");
        if (!little && !begins(b,base,end,"MM")) return false;
        if (u16(b,base+2,little)!=42) return false;
        long first=u32(b,base+4,little);
        if (first==0) return false;
        boolean[] used=new boolean[end-base];
        if (!mark(used,0,8)) return false;
        long[] ifds=new long[4]; int[] kinds=new int[4];
        ifds[0]=first; kinds[0]=PRIMARY;
        int size=1;
        int[] widths={0,1,1,2,4,8,1,1,2,4,8};
        for (int n=0; n<size; n++) {
            long offset=ifds[n]; int kind=kinds[n];
            if (offset<8 || offset>end-base-2L) return false;
            int p=base+(int)offset;
            int count=u16(b,p,little);
            long tail=(long)p+2+12L*count;
            if (tail>end-4L || !mark(used,(int)offset,(int)(tail-p+4))) return false;
            long thumbOffset=0,thumbLength=0;
            int previousTag=-1;
            for (p+=2; p<tail; p+=12) {
                int tag=u16(b,p,little),type=u16(b,p+2,little);
                if (tag<=previousTag || type<=0 || type>=widths.length) return false;
                previousTag=tag;
                long values=u32(b,p+4,little),value=u32(b,p+8,little);
                long bytes=values*widths[type];
                if (bytes<=0 || bytes>end-base) return false;
                int at=p+8;
                if (bytes>4) {
                    if (value<8 || value>end-base || bytes>end-base-value || !mark(used,(int)value,(int)bytes)) return false;
                    at=base+(int)value;
                } else {
                    for (int pad=(int)bytes;pad<4;pad++) if (u(b,at+pad)!=0) return false;
                }
                if (!safeTag(b,at,(int)bytes,kind,tag,type,values,little)) return false;
                if (tag==0x8769 || tag==0xa005) {
                    int target=tag==0x8769?EXIF:INTEROP;
                    if (!addIfd(ifds,kinds,size,value,target)) return false;
                    ifds[size]=value; kinds[size++]=target;
                } else if (tag==0x0201) thumbOffset=value;
                else if (tag==0x0202) thumbLength=value;
            }
            long next=u32(b,(int)tail,little);
            if (next!=0) {
                if (kind!=PRIMARY || !addIfd(ifds,kinds,size,next,THUMB)) return false;
                ifds[size]=next; kinds[size++]=THUMB;
            }
            if (kind==THUMB) {
                if (thumbOffset<8 || thumbLength<4 || thumbOffset>end-base || thumbLength>end-base-thumbOffset ||
                        !mark(used,(int)thumbOffset,(int)thumbLength) ||
                        !ordinaryJpeg(b,base+(int)thumbOffset,base+(int)(thumbOffset+thumbLength),false)) return false;
            }
        }
        // Only zero alignment/gap padding is eligible, not unknown payloads.
        for (int i=0;i<used.length;i++) if (!used[i] && u(b,base+i)!=0) return false;
        return true;
    }

    private static boolean addIfd(long[] ifds,int[] kinds,int size,long candidate,int kind) {
        if (size>=ifds.length || candidate<8) return false;
        for (int i=0;i<size;i++) if (ifds[i]==candidate || kinds[i]==kind) return false;
        return true;
    }

    private static boolean ordinaryJfif(byte[] b,int at,int end) {
        // Fixed JFIF header with no embedded JFXX/thumbnail or extra payload.
        return end-at==14 && begins(b,at,end,"JFIF\0") && u(b,at+5)==1 &&
                u(b,at+6)<=2 && u(b,at+7)<=2 && u16(b,at+8,false)>0 &&
                u16(b,at+10,false)>0 && u(b,at+12)==0 && u(b,at+13)==0;
    }

    /** Conservative baseline JPEG envelope. No unknown APP/COM, XMP/IPTC,
     * multiple EXIF blocks or trailing data. Actual EXIF location inspection
     * is separately required by the Android caller before publishing. */
    static boolean ordinaryJpeg(byte[] b) {
        return ordinaryJpeg(b,0,b.length,true);
    }

    private static boolean ordinaryJpeg(byte[] b,int start,int limit,boolean allowExif) {
        if (limit-start < 4 || u(b,start)!=255 || u(b,start+1)!=216) return false;
        int p=start+2, exif=0, baseline=0, jfif=0;
        while (p<limit) {
            if (u(b,p++)!=255) return false;
            while (p<limit && u(b,p)==255) p++;
            if (p>=limit) return false;
            int marker=u(b,p++);
            if (p+2>limit) return false;
            int length=(u(b,p)<<8)|u(b,p+1);
            if (length<2 || length>limit-p) return false;
            int payload=p+2,end=p+length;
            if (marker==0xe0) {
                if (++jfif!=1 || !ordinaryJfif(b,payload,end)) return false;
            } else if (marker==0xe1) {
                if (!allowExif || ++exif!=1 || !begins(b,payload,end,"Exif\0\0") ||
                        !ordinaryExif(b,payload+6,end)) return false;
            } else if ((marker>=0xe0 && marker<=0xef) || marker==0xfe) {
                return false;
            } else if (marker==0xc0) {
                if (++baseline!=1) return false;
            } else if (marker==0xda) {
                if (baseline!=1) return false;
                // A single baseline entropy-coded scan; reject subsequent
                // scans and metadata rather than interpreting their payload.
                for (p=end; p<limit; ) {
                    if (u(b,p++)!=255) continue;
                    while (p<limit && u(b,p)==255) p++;
                    if (p>=limit) return false;
                    int code=u(b,p++);
                    if (code==0 || (code>=0xd0 && code<=0xd7)) continue;
                    return code==0xd9 && p==limit;
                }
                return false;
            } else if (marker!=0xc4 && marker!=0xdb && marker!=0xdd) {
                return false;
            }
            p=end;
        }
        return false;
    }

    /** Optional comparison metadata survey. Output never contains source EXIF bytes.
     * Only the linked primary/Exif/Interop graph is examined, with unique tags,
     * bounded non-overlapping values, known fields, and no GPS or other IFD.
     * Unreferenced data is discarded wholesale, not considered safe metadata.
     * A proven orientation 1..8 is copied as a newly generated numeric tag.
     * -1 is ineligible; 0 means no orientation tag. */
    private static int cleanOrientation(byte[] b,int base,int end) {
        if (end-base<8) return -1;
        boolean little=begins(b,base,end,"II");
        if ((!little && !begins(b,base,end,"MM")) || u16(b,base+2,little)!=42) return -1;
        long first=u32(b,base+4,little);
        boolean[] used=new boolean[end-base];
        if (!mark(used,0,8)) return -1;
        long[] ifds=new long[3]; int[] kinds=new int[3];
        ifds[0]=first; kinds[0]=PRIMARY;
        int size=1,orientation=0;
        int[] widths={0,1,1,2,4,8,1,1,2,4,8};
        for (int n=0;n<size;n++) {
            long offset=ifds[n]; int kind=kinds[n];
            if (offset<8 || offset>end-base-2L) return -1;
            int p=base+(int)offset, count=u16(b,p,little);
            long tail=(long)p+2+12L*count;
            if (tail>end-4L || !mark(used,(int)offset,(int)(tail-p+4))) return -1;
            java.util.HashSet<Integer> tags=new java.util.HashSet<>();
            for (p+=2;p<tail;p+=12) {
                int tag=u16(b,p,little),type=u16(b,p+2,little);
                if (!tags.add(tag) || type<=0 || type>=widths.length) return -1;
                long values=u32(b,p+4,little),value=u32(b,p+8,little),bytes=values*widths[type];
                if (bytes<=0 || bytes>end-base) return -1;
                int at=p+8;
                if (bytes>4) {
                    if (value<8 || value>end-base || bytes>end-base-value || !mark(used,(int)value,(int)bytes)) return -1;
                    at=base+(int)value;
                } else for (int pad=(int)bytes;pad<4;pad++) if (u(b,at+pad)!=0) return -1;
                // The known Software field is discarded, never trusted or copied.
                boolean software=kind==PRIMARY && tag==0x0131 && type==2 && bytes<=256 && u(b,at+(int)bytes-1)==0;
                // Exact additional camera representations from the owner structural
                // survey are discarded as well. This does not broaden ordinaryExif.
                boolean knownCameraField=kind==EXIF && (
                        (type==2 && ((tag==0x9000 && exact(b,at,(int)bytes,"0220\0")) ||
                                (tag==0xa000 && exact(b,at,(int)bytes,"0100\0")) ||
                                (tag==0x9101 && exact(b,at,(int)bytes,"???\0")) ||
                                (tag==0xa301 && exact(b,at,(int)bytes,"\0")))));
                if (!software && !knownCameraField && !safeTag(b,at,(int)bytes,kind,tag,type,values,little)) return -1;
                if (kind==PRIMARY && tag==0x0112) orientation=u16(b,at,little);
                if (tag==0x8769 || tag==0xa005) {
                    int target=tag==0x8769?EXIF:INTEROP;
                    if (!addIfd(ifds,kinds,size,value,target)) return -1;
                    ifds[size]=value; kinds[size++]=target;
                }
            }
            // No linked secondary thumbnail: scope is single ordinary image.
            if (u32(b,(int)tail,little)!=0) return -1;
        }
        return orientation;
    }

    /** Ordinary baseline JPEG comparison with fresh minimal orientation metadata.
     * All original EXIF bytes are removed. JPEG coding/scan bytes remain exact.
     * Unknown APP/COM, XMP, repeated APP1 and trailing data remain ineligible.
     * The Android caller separately rejects location/preferences on the original. */
    static byte[] cleanComparison(byte[] b) {
        if (b==null || b.length<4 || b.length>MAX_BYTES || u(b,0)!=255 || u(b,1)!=216) return null;
        ByteArrayOutputStream out=new ByteArrayOutputStream(b.length);
        out.write(255);out.write(216);
        int p=2,exif=0,baseline=0,jfif=0;
        while (p<b.length) {
            int begin=p;
            if (u(b,p++)!=255) return null;
            while (p<b.length && u(b,p)==255) p++;
            if (p>=b.length) return null;
            int marker=u(b,p++);
            if (p+2>b.length) return null;
            int length=(u(b,p)<<8)|u(b,p+1);
            if (length<2 || length>b.length-p) return null;
            int payload=p+2,end=p+length;
            if (marker==0xe1) {
                if (++exif!=1 || !begins(b,payload,end,"Exif\0\0")) return null;
                int orientation=cleanOrientation(b,payload+6,end);
                if (orientation<0) return null;
                // Fixed, freshly generated TIFF/EXIF, with orientation only.
                if (orientation!=0) {
                    byte[] exifOrientation={(byte)255,(byte)225,0,34,'E','x','i','f',0,0,
                            'M','M',0,42,0,0,0,8,0,1,1,18,0,3,0,0,0,1,0,(byte)orientation,0,0,0,0,0,0};
                    out.write(exifOrientation,0,exifOrientation.length);
                }
            } else if (marker==0xe0) {
                if (++jfif!=1 || !ordinaryJfif(b,payload,end)) return null;
                out.write(b,begin,end-begin);
            } else if (marker==0xc0) {
                if (++baseline!=1) return null;
                out.write(b,begin,end-begin);
            } else if (marker==0xda) {
                if (baseline!=1) return null;
                for (p=end;p<b.length;) {
                    if (u(b,p++)!=255) continue;
                    while (p<b.length && u(b,p)==255) p++;
                    if (p>=b.length) return null;
                    int code=u(b,p++);
                    if (code==0 || (code>=0xd0 && code<=0xd7)) continue;
                    if (code!=0xd9 || p!=b.length) return null;
                    out.write(b,begin,b.length-begin);
                    byte[] cleaned=out.toByteArray();
                    return cleaned.length<=MAX_BYTES && ordinaryJpeg(cleaned) ? cleaned : null;
                }
                return null;
            } else if (marker==0xc4 || marker==0xdb || marker==0xdd) {
                out.write(b,begin,end-begin);
            } else return null;
            p=end;
        }
        return null;
    }

    interface Store<T> {
        T createPending(String name, String relativePath) throws IOException;
        OutputStream open(T row) throws IOException;
        boolean publish(T row) throws IOException;
        void delete(T row) throws IOException;
    }

    /** Called only after primary ARC output is successfully replaced. Owns the
     * separate pending row, never original. No filename or metadata rewriting. */
    static <T> boolean save(Store<T> store, T original, String name, String relativePath, byte[] bytes) throws IOException {
        if (name == null || relativePath == null || relativePath.isEmpty() || bytes == null) return false;
        T row=store.createPending(name,relativePath);
        if (row==null || Objects.equals(original,row)) return false;
        boolean done=false;
        try {
            try (OutputStream out=store.open(row)) {
                if (out==null) throw new IOException("no companion output stream");
                out.write(bytes);
                out.flush();
            }
            done=store.publish(row);
            return done;
        } finally {
            if (!done) store.delete(row);
        }
    }
}
