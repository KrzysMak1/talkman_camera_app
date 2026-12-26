// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.cameracontroller;

/** Independent strict opt-in manual seed policy, using actual capability,
 * ranges and a fresh same-preview-result pair only. No guessed defaults. */
final class LumiaManualExposureSeed {
    private LumiaManualExposureSeed() {}

    static boolean originatesAuto(boolean requestAeOn, boolean resultAeOn,
                                  boolean requestFlashOff, boolean currentAuto) {
        return requestAeOn && resultAeOn && requestFlashOff && currentAuto;
    }

    static boolean qualifies(boolean manualSensor, boolean aeOff, boolean requestKeys,
                             int minIso, int maxIso, long minExposure, long maxExposure,
                             LumiaPreviewExposure pair, long nowNs) {
        return manualSensor && aeOff && requestKeys && minIso > 0 && maxIso >= minIso &&
                minExposure > 0 && maxExposure >= minExposure && pair != null && pair.fresh(nowNs) &&
                pair.iso >= minIso && pair.iso <= maxIso &&
                pair.exposureNs >= minExposure && pair.exposureNs <= maxExposure;
    }
}
