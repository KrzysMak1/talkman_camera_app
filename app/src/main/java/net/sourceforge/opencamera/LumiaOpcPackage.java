// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/** Microsoft Lumia Living Image container, laid out byte for byte like the
 *  Windows Lumia Camera files (WP_*_LI.jpg from this phone): the JPEG is followed
 *  by an OPC package (System.IO.Packaging ZIP64) whose offsets are absolute from
 *  the start of the file:
 *    formats/living/living.jpg  stored, data descriptor
 *    formats/living/living.mp4  stored, data descriptor
 *    [Content_Types].xml        deflated, data descriptor
 *  local headers: version 45, flag 8, no extra field, CRC/sizes 0;
 *  data descriptors: PK0708 + CRC + 64-bit sizes;
 *  central directory: version 45/45, sizes and offset 0xffffffff + ZIP64 extra
 *  (usize, csize, offset); then ZIP64 end record, ZIP64 locator and an end
 *  record with every field 0xff..ff. Pure Java (no Android APIs). */
public final class LumiaOpcPackage {
    public static final String CONTENT_TYPES =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
            + "<Default Extension=\"jpg\" ContentType=\"image/jpg\" /><Default Extension=\"mp4\" ContentType=\"video/mp4\" /></Types>";

    private LumiaOpcPackage() {}

    private static final class Entry {
        final byte[] name, data; final boolean deflate; final long crc, usize; long offset; int csize;
        Entry(String n, byte[] raw, boolean deflate) {
            name = n.getBytes(StandardCharsets.UTF_8);
            this.deflate = deflate;
            CRC32 c = new CRC32(); c.update(raw); crc = c.getValue(); usize = raw.length;
            if (deflate) {
                Deflater d = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
                d.setInput(raw); d.finish();
                ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[4096];
                while (!d.finished()) { int k = d.deflate(b); o.write(b, 0, k); }
                d.end(); data = o.toByteArray();
            } else data = raw;
            csize = data.length;
        }
    }

    private static ByteBuffer le(int n) { return ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); }

    /** prefix (the photo JPEG) + package; dosTime/dosDate as in the ZIP headers. */
    public static byte[] build(byte[] prefix, byte[] livingJpg, byte[] livingMp4, int dosTime, int dosDate) {
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry("formats/living/living.jpg", livingJpg, false));
        entries.add(new Entry("formats/living/living.mp4", livingMp4, false));
        entries.add(new Entry("[Content_Types].xml", CONTENT_TYPES.getBytes(StandardCharsets.UTF_8), true));
        ByteArrayOutputStream out = new ByteArrayOutputStream(prefix.length + livingJpg.length + livingMp4.length + 4096);
        out.write(prefix, 0, prefix.length);
        for (Entry e : entries) {
            e.offset = out.size();
            ByteBuffer h = le(30);
            h.putInt(0x04034b50).putShort((short) 45).putShort((short) 8).putShort((short) (e.deflate ? 8 : 0))
                    .putShort((short) dosTime).putShort((short) dosDate).putInt(0).putInt(0).putInt(0)
                    .putShort((short) e.name.length).putShort((short) 0);
            out.write(h.array(), 0, 30); out.write(e.name, 0, e.name.length);
            out.write(e.data, 0, e.data.length);
            ByteBuffer dd = le(24);
            dd.putInt(0x08074b50).putInt((int) e.crc).putLong(e.csize).putLong(e.usize);
            out.write(dd.array(), 0, 24);
        }
        long cdStart = out.size();
        for (Entry e : entries) {
            ByteBuffer c = le(46);
            c.putInt(0x02014b50).putShort((short) 45).putShort((short) 45).putShort((short) 8).putShort((short) (e.deflate ? 8 : 0))
                    .putShort((short) dosTime).putShort((short) dosDate).putInt((int) e.crc).putInt(-1).putInt(-1)
                    .putShort((short) e.name.length).putShort((short) 28).putShort((short) 0).putShort((short) 0)
                    .putShort((short) 0).putInt(0).putInt(-1);
            out.write(c.array(), 0, 46); out.write(e.name, 0, e.name.length);
            ByteBuffer x = le(28);
            x.putShort((short) 1).putShort((short) 24).putLong(e.usize).putLong(e.csize).putLong(e.offset);
            out.write(x.array(), 0, 28);
        }
        long cdSize = out.size() - cdStart, z64 = out.size();
        ByteBuffer r = le(56);
        r.putInt(0x06064b50).putLong(44).putShort((short) 45).putShort((short) 45).putInt(0).putInt(0)
                .putLong(entries.size()).putLong(entries.size()).putLong(cdSize).putLong(cdStart);
        out.write(r.array(), 0, 56);
        ByteBuffer l = le(20);
        l.putInt(0x07064b50).putInt(0).putLong(z64).putInt(1);
        out.write(l.array(), 0, 20);
        ByteBuffer e = le(22);
        e.putInt(0x06054b50).putShort((short) -1).putShort((short) -1).putShort((short) -1).putShort((short) -1)
                .putInt(-1).putInt(-1).putShort((short) 0);
        out.write(e.array(), 0, 22);
        return out.toByteArray();
    }

    /** MS-DOS time/date fields of the ZIP headers. */
    public static int dosTime(java.util.Calendar c) {
        return (c.get(java.util.Calendar.HOUR_OF_DAY) << 11) | (c.get(java.util.Calendar.MINUTE) << 5) | (c.get(java.util.Calendar.SECOND) / 2);
    }
    public static int dosDate(java.util.Calendar c) {
        return ((c.get(java.util.Calendar.YEAR) - 1980) << 9) | ((c.get(java.util.Calendar.MONTH) + 1) << 5) | c.get(java.util.Calendar.DAY_OF_MONTH);
    }

    /** Lumia XMP: MicrosoftPhoto:ItemSubType inserted as an APP1 XMP segment after
     *  the Exif APP1 (or merged into an existing XMP packet). */
    public static byte[] withSubType(byte[] jpeg, String subType) {
        String desc = "<rdf:Description xmlns:MicrosoftPhoto=\"http://ns.microsoft.com/photo/1.0/\" rdf:about=\"\">"
                + "<MicrosoftPhoto:ItemSubType>" + subType + "</MicrosoftPhoto:ItemSubType></rdf:Description>";
        byte[] ns = "http://ns.adobe.com/xap/1.0/\0".getBytes(StandardCharsets.US_ASCII);
        if (jpeg.length < 4 || (jpeg[0] & 0xff) != 0xff || (jpeg[1] & 0xff) != 0xd8) return jpeg;
        int i = 2, insertAt = 2;
        while (i + 4 <= jpeg.length && (jpeg[i] & 0xff) == 0xff) {
            int m = jpeg[i + 1] & 0xff;
            if (m == 0xda || m == 0xd9) break;
            int len = ((jpeg[i + 2] & 0xff) << 8) | (jpeg[i + 3] & 0xff);
            if (m == 0xe1 && len >= 2 + ns.length && startsWith(jpeg, i + 4, ns)) {
                String x = new String(jpeg, i + 4 + ns.length, len - 2 - ns.length, StandardCharsets.UTF_8);
                int k = x.indexOf("</rdf:RDF>");
                if (k < 0 || x.contains("MicrosoftPhoto:ItemSubType")) return jpeg;
                byte[] merged = (x.substring(0, k) + desc + x.substring(k)).getBytes(StandardCharsets.UTF_8);
                return replaceSegment(jpeg, i, len, 0xe1, concat(ns, merged));
            }
            if (m == 0xe0 || m == 0xe1) insertAt = i + 2 + len;
            i += 2 + len;
        }
        String packet = "<?xpacket begin=\"﻿\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>\n<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">"
                + "<rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">" + desc + "</rdf:RDF></x:xmpmeta>\n<?xpacket end='w'?>";
        byte[] payload = concat(ns, packet.getBytes(StandardCharsets.UTF_8));
        // For ordinary APP1 output, the exact length is already known.
        // Keep the existing stream path for geometry/size outside this scope.
        long outputLength = (long) jpeg.length + payload.length + 4;
        if (insertAt >= 0 && insertAt <= jpeg.length && payload.length <= 65533
                && outputLength <= Integer.MAX_VALUE)
            return assembleSegment(jpeg, insertAt, insertAt, 0xe1, payload, (int) outputLength);
        ByteArrayOutputStream o = new ByteArrayOutputStream(jpeg.length + payload.length + 4);
        o.write(jpeg, 0, insertAt);
        o.write(0xff); o.write(0xe1); o.write((payload.length + 2) >> 8); o.write((payload.length + 2) & 0xff);
        o.write(payload, 0, payload.length);
        o.write(jpeg, insertAt, jpeg.length - insertAt);
        return o.toByteArray();
    }

    private static boolean startsWith(byte[] a, int off, byte[] p) {
        if (off + p.length > a.length) return false;
        for (int k = 0; k < p.length; k++) if (a[off + k] != p[k]) return false;
        return true;
    }
    private static byte[] concat(byte[] a, byte[] b) {
        byte[] r = new byte[a.length + b.length]; System.arraycopy(a, 0, r, 0, a.length); System.arraycopy(b, 0, r, a.length, b.length); return r;
    }
    private static byte[] replaceSegment(byte[] jpeg, int at, int oldLen, int marker, byte[] payload) {
        // Keep the original stream fallback, including its legacy capacity
        // arithmetic, whenever the ordinary replacement bounds are not known.
        long restOffset = (long) at + 2 + oldLen;
        long legacyCapacity = (long) jpeg.length + payload.length;
        long outputLength = (long) at + 4 + payload.length + jpeg.length - restOffset;
        if (at >= 0 && oldLen >= 2 && restOffset <= jpeg.length && payload.length <= 65533
                && legacyCapacity <= Integer.MAX_VALUE && outputLength <= Integer.MAX_VALUE)
            return assembleSegment(jpeg, at, (int) restOffset, marker, payload, (int) outputLength);
        ByteArrayOutputStream o = new ByteArrayOutputStream(jpeg.length + payload.length);
        o.write(jpeg, 0, at);
        o.write(0xff); o.write(marker); o.write((payload.length + 2) >> 8); o.write((payload.length + 2) & 0xff);
        o.write(payload, 0, payload.length);
        int rest = at + 2 + oldLen;
        o.write(jpeg, rest, jpeg.length - rest);
        return o.toByteArray();
    }

    private static byte[] assembleSegment(byte[] jpeg, int at, int rest, int marker,
                                          byte[] payload, int outputLength) {
        byte[] out = new byte[outputLength];
        System.arraycopy(jpeg, 0, out, 0, at);
        out[at] = (byte) 0xff;
        out[at + 1] = (byte) marker;
        int segmentLength = payload.length + 2;
        out[at + 2] = (byte) (segmentLength >> 8);
        out[at + 3] = (byte) segmentLength;
        System.arraycopy(payload, 0, out, at + 4, payload.length);
        System.arraycopy(jpeg, rest, out, at + 4 + payload.length, jpeg.length - rest);
        return out;
    }

    /** Location of one stored (or deflated) part inside a Living Image file. */
    public static final class Part {
        public final String name; public final long offset, length; public final boolean deflated; public final long usize;
        Part(String n, long o, long l, boolean d, long u) { name = n; offset = o; length = l; deflated = d; usize = u; }
    }

    /** Reads the package directory from the file tail (Windows or Aparat files; offsets absolute).
     *  `tail` = the last tail.length bytes of a file of fileLength bytes; `reader` reads arbitrary ranges. */
    public interface RangeReader { byte[] read(long offset, int length) throws java.io.IOException; }

    public static java.util.Map<String, Part> parts(long fileLength, RangeReader reader) throws java.io.IOException {
        java.util.Map<String, Part> out = new java.util.LinkedHashMap<>();
        if (fileLength < 22 + 20 + 56) return out;
        ByteBuffer eocd = ByteBuffer.wrap(reader.read(fileLength - 22, 22)).order(ByteOrder.LITTLE_ENDIAN);
        if (eocd.getInt(0) != 0x06054b50) return out;
        long cdOffset = eocd.getInt(16) & 0xffffffffL, cdSize = eocd.getInt(12) & 0xffffffffL;
        int count = eocd.getShort(10) & 0xffff;
        if (cdOffset == 0xffffffffL || count == 0xffff) {
            ByteBuffer loc = ByteBuffer.wrap(reader.read(fileLength - 22 - 20, 20)).order(ByteOrder.LITTLE_ENDIAN);
            if (loc.getInt(0) != 0x07064b50) return out;
            long z = loc.getLong(8);
            ByteBuffer r = ByteBuffer.wrap(reader.read(z, 56)).order(ByteOrder.LITTLE_ENDIAN);
            if (r.getInt(0) != 0x06064b50) return out;
            count = (int) r.getLong(32); cdSize = r.getLong(40); cdOffset = r.getLong(48);
        }
        if (cdSize <= 0 || cdSize > (1 << 20) || count > 64) return out;
        ByteBuffer cd = ByteBuffer.wrap(reader.read(cdOffset, (int) cdSize)).order(ByteOrder.LITTLE_ENDIAN);
        int p = 0;
        for (int k = 0; k < count && p + 46 <= cd.limit(); k++) {
            if (cd.getInt(p) != 0x02014b50) break;
            int method = cd.getShort(p + 10) & 0xffff;
            long csize = cd.getInt(p + 20) & 0xffffffffL, usize = cd.getInt(p + 24) & 0xffffffffL;
            int nl = cd.getShort(p + 28) & 0xffff, el = cd.getShort(p + 30) & 0xffff, cl = cd.getShort(p + 32) & 0xffff;
            long local = cd.getInt(p + 42) & 0xffffffffL;
            byte[] nb = new byte[nl]; for (int i = 0; i < nl; i++) nb[i] = cd.get(p + 46 + i);
            int e = p + 46 + nl, eEnd = e + el;
            while (e + 4 <= eEnd) {
                int id = cd.getShort(e) & 0xffff, sz = cd.getShort(e + 2) & 0xffff, q = e + 4;
                if (id == 1) {
                    if (usize == 0xffffffffL && q + 8 <= e + 4 + sz) { usize = cd.getLong(q); q += 8; }
                    if (csize == 0xffffffffL && q + 8 <= e + 4 + sz) { csize = cd.getLong(q); q += 8; }
                    if (local == 0xffffffffL && q + 8 <= e + 4 + sz) { local = cd.getLong(q); }
                }
                e += 4 + sz;
            }
            ByteBuffer lh = ByteBuffer.wrap(reader.read(local, 30)).order(ByteOrder.LITTLE_ENDIAN);
            if (lh.getInt(0) == 0x04034b50) {
                long data = local + 30 + (lh.getShort(26) & 0xffff) + (lh.getShort(28) & 0xffff);
                String name = new String(nb, StandardCharsets.UTF_8);
                out.put(name, new Part(name, data, csize, method == 8, usize));
            }
            p += 46 + nl + el + cl;
        }
        return out;
    }

    /** MicrosoftPhoto:ItemSubType from the XMP near the start of a JPEG (element or attribute form), or null. */
    public static String subTypeOf(byte[] head) {
        if (head == null) return null;
        String x = new String(head, StandardCharsets.ISO_8859_1);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("MicrosoftPhoto:ItemSubType(?:>|=\"\\s*)([A-Za-z0-9.]+)").matcher(x);
        return m.find() ? m.group(1) : null;
    }

    /** True when the file already carries a Living Image package. */
    public static boolean isLivingImage(byte[] file) {
        int n = file.length;
        return n > 22 && file[n - 22] == 'P' && file[n - 21] == 'K' && file[n - 20] == 5 && file[n - 19] == 6;
    }
}
