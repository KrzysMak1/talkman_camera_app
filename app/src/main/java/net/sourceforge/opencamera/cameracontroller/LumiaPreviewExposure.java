// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Immutable same-preview-result exposure display snapshot. Sensor timestamp
 * is only identity evidence; freshness uses callback receipt boot time. */
public final class LumiaPreviewExposure {
    public final int iso;
    public final long exposureNs;
    final long sensorNs;
    private final long receivedNs;
    public final long generation;
    public final boolean scanning;

    private LumiaPreviewExposure(int iso,long exposureNs,long sensorNs,long receivedNs,long generation,boolean scanning) {
        this.iso=iso;this.exposureNs=exposureNs;this.sensorNs=sensorNs;
        this.receivedNs=receivedNs;this.generation=generation;this.scanning=scanning;
    }

    static LumiaPreviewExposure create(int iso,long exposureNs,long sensorNs,long receivedNs,long generation,boolean scanning) {
        if(iso<=0 || exposureNs<=0 || sensorNs<=0 || receivedNs<=0 || generation<=0) return null;
        return new LumiaPreviewExposure(iso,exposureNs,sensorNs,receivedNs,generation,scanning);
    }

    public boolean receivedAfter(long startedNs) {
        return startedNs > 0 && receivedNs >= startedNs;
    }

    public boolean fresh(long nowNs) {
        return nowNs>=receivedNs && nowNs-receivedNs<=750_000_000L;
    }
}
