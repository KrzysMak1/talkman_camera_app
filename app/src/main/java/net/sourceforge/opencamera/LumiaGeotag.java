// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import androidx.exifinterface.media.ExifInterface;

/** Geotag in the form the Windows Lumia Camera writes it (R26).
 *
 *  Measured on 9 Windows photos (21.11.2026, Lumia 950): the GPS IFD holds only
 *  GPSLatitudeRef/GPSLatitude, GPSLongitudeRef/GPSLongitude (degrees/1, minutes/1, seconds/10000),
 *  GPSAltitudeRef = 0 and GPSAltitude = 0/100, plus Microsoft padding. No GPSVersionID, GPSTimeStamp,
 *  GPSDateStamp, GPSProcessingMethod, GPSDOP or GPSMapDatum; the altitude is always 0.
 *  GPS image direction stays a separate user option of the app (Windows has none). */
public final class LumiaGeotag {
    private LumiaGeotag() {}

    /** "d/1,m/1,s/10000" for an absolute angle in degrees, like the Windows EXIF. */
    public static String dms(double value) {
        double a = Math.abs(value);
        int d = (int) Math.floor(a);
        double rem = (a - d) * 60.0;
        int m = (int) Math.floor(rem);
        long s = Math.round((rem - m) * 60.0 * 10000.0);
        if (s >= 600000L) { s -= 600000L; m++; }
        if (m >= 60) { m -= 60; d++; }
        return d + "/1," + m + "/1," + s + "/10000";
    }

    /** Rewrites the GPS tags of a JPEG to the Windows layout; returns false if there is no position. */
    public static boolean windowsStyle(ExifInterface exif) {
        double[] ll = exif.getLatLong();
        if (ll == null) return false;
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE, dms(ll[0]));
        exif.setAttribute(ExifInterface.TAG_GPS_LATITUDE_REF, ll[0] < 0 ? "S" : "N");
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE, dms(ll[1]));
        exif.setAttribute(ExifInterface.TAG_GPS_LONGITUDE_REF, ll[1] < 0 ? "W" : "E");
        exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE, "0/100");
        exif.setAttribute(ExifInterface.TAG_GPS_ALTITUDE_REF, "0");
        for (String t : new String[]{ExifInterface.TAG_GPS_VERSION_ID, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
                ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_DOP, ExifInterface.TAG_GPS_MAP_DATUM,
                ExifInterface.TAG_GPS_SPEED, ExifInterface.TAG_GPS_SPEED_REF, ExifInterface.TAG_GPS_H_POSITIONING_ERROR,
                ExifInterface.TAG_GPS_MEASURE_MODE, ExifInterface.TAG_GPS_SATELLITES, ExifInterface.TAG_GPS_STATUS})
            exif.setAttribute(t, null);
        return true;
    }
}
