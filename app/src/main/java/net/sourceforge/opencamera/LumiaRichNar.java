// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Rich Capture archive (R14) in the format of the Windows Lumia Camera: WP_..._Rich.nar next to the photo,
 *  a ZIP with stored (uncompressed) entries NaturalHDR.jpg, ArtisticHDR.jpg, EV0.jpg and content.xml:
 *  <content><version>1.2</version><application>BARC</application><usecase>MultiFrame_HDR</usecase>
 *  <image properties="Natural|Artistic|Original">...</image></content> (16 Windows archives, 21.11.2026).
 *  The Windows editor offers these renderings of one HDR capture.
 *
 *  Android 11 scoped storage does not allow a .nar file in DCIM, so the archive is kept in the app's
 *  own storage (Android/data/.../files/rich/<photo name>.nar); the Living Image viewer offers the versions. */
public final class LumiaRichNar {
    private LumiaRichNar() {}

    /** XMP MicrosoftPhoto:ItemSubType of a Windows photo that has a .nar archive (linked by file name, no XMP link). */
    public static final String SUBTYPE = "Lumia.Rich";

    private static final Map<byte[], byte[]> pending = Collections.synchronizedMap(new IdentityHashMap<>());

    /** Builds the archive. artistic may be null (only Natural and Original then). */
    public static byte[] build(byte[] natural, byte[] artistic, byte[] original) throws IOException {
        LinkedHashMap<String, byte[]> parts = new LinkedHashMap<>();
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<content>\n    <version>1.2</version>\n"
                + "    <application>BARC</application>\n    <usecase>MultiFrame_HDR</usecase>\n");
        if (natural != null) { parts.put("NaturalHDR.jpg", natural); xml.append("    <image properties=\"Natural\">NaturalHDR.jpg</image>\n"); }
        if (artistic != null) { parts.put("ArtisticHDR.jpg", artistic); xml.append("    <image properties=\"Artistic\">ArtisticHDR.jpg</image>\n"); }
        if (original != null) { parts.put("EV0.jpg", original); xml.append("    <image properties=\"Original\">EV0.jpg</image>\n"); }
        xml.append("</content>\n");
        parts.put("content.xml", xml.toString().getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            for (Map.Entry<String, byte[]> e : parts.entrySet()) {
                ZipEntry ze = new ZipEntry(e.getKey());
                ze.setMethod(ZipEntry.STORED);
                ze.setSize(e.getValue().length);
                CRC32 c = new CRC32(); c.update(e.getValue()); ze.setCrc(c.getValue());
                z.putNextEntry(ze); z.write(e.getValue()); z.closeEntry();
            }
        }
        return bo.toByteArray();
    }

    /** Versions in an archive: name -> JPEG, in the order Natural, Artistic, Original. */
    public static LinkedHashMap<String, byte[]> read(byte[] nar) throws IOException {
        LinkedHashMap<String, byte[]> m = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new java.io.ByteArrayInputStream(nar))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[1 << 16]; int n;
                while ((n = z.read(b)) > 0) o.write(b, 0, n);
                m.put(e.getName(), o.toByteArray());
            }
        }
        LinkedHashMap<String, byte[]> ordered = new LinkedHashMap<>();
        for (String k : new String[]{"NaturalHDR.jpg", "ArtisticHDR.jpg", "EV0.jpg"}) if (m.containsKey(k)) ordered.put(k, m.get(k));
        return ordered;
    }

    /** Remembers the archive for the HDR JPEG that is about to be saved (ImageSaver HDR path). */
    public static void attach(byte[] hdrJpeg, byte[] nar) { if (hdrJpeg != null && nar != null) pending.put(hdrJpeg, nar); }

    public static byte[] take(byte[] jpeg) { return jpeg == null ? null : pending.remove(jpeg); }

    public static File fileFor(android.content.Context c, String photoName) {
        if (photoName == null) return null;
        File dir = new File(c.getExternalFilesDir(null), "rich");
        int dot = photoName.lastIndexOf('.');
        return new File(dir, (dot > 0 ? photoName.substring(0, dot) : photoName) + ".nar");
    }

    /** Writes the archive next to (logically) the saved photo; failures only log. */
    public static void save(android.content.Context c, String photoName, byte[] nar) {
        File f = fileFor(c, photoName);
        if (f == null || nar == null) return;
        try {
            //noinspection ResultOfMethodCallIgnored
            f.getParentFile().mkdirs();
            java.nio.file.Files.write(f.toPath(), nar);
            android.util.Log.i("LumiaRichNar", "RICH_NAR_SAVED " + f.getName() + " bytes=" + nar.length);
        } catch (Exception e) {
            android.util.Log.w("LumiaRichNar", "RICH_NAR_FAILED " + e);
        }
    }
}
