// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureResult;
import org.junit.Test;
import static org.junit.Assert.*;

public class LumiaSessionSetupOwnerTest {
    @Test public void successiveOrdinaryConfigurationsHaveDistinctOwners() {
        Object epoch1 = new Object(), epoch2 = new Object();
        Object camera = new Object(), builder = new Object();
        Object preview1 = new Object(), jpeg1 = new Object(), raw1 = new Object();
        Object preview2 = new Object(), jpeg2 = new Object(), raw2 = new Object();
        LumiaSessionSetupOwner first = new LumiaSessionSetupOwner(epoch1,camera,builder,preview1,jpeg1,raw1);
        LumiaSessionSetupOwner second = new LumiaSessionSetupOwner(epoch2,camera,builder,preview2,jpeg2,raw2);
        assertTrue(first.matches(epoch1,camera,builder,preview1,jpeg1,raw1));
        assertTrue(second.matches(epoch2,camera,builder,preview2,jpeg2,raw2));
        assertFalse(first.matches(epoch2,camera,builder,preview2,jpeg2,raw2));
        assertFalse(first.matches(epoch2,camera,builder,preview1,jpeg1,raw1));
    }

    @Test public void existingJpegOnlyConfigurationCanHaveNoRawReader() {
        Object epoch = new Object(), camera = new Object(), builder = new Object();
        Object preview = new Object(), jpeg = new Object();
        LumiaSessionSetupOwner owner = new LumiaSessionSetupOwner(epoch,camera,builder,preview,jpeg,null);
        assertTrue(owner.matches(epoch,camera,builder,preview,jpeg,null));
    }

    @Test public void ordinaryFreshPreviewSettlesBeforeFocusContinuation() {
        int intent = CameraMetadata.CONTROL_CAPTURE_INTENT_PREVIEW;
        int aeMode = CameraMetadata.CONTROL_AE_MODE_ON;
        int flash = CameraMetadata.FLASH_MODE_OFF;
        assertFalse(LumiaSessionSetupOwner.readyPreview(100L,intent,aeMode,flash,
                CaptureResult.CONTROL_AE_STATE_SEARCHING,CaptureResult.CONTROL_AF_STATE_PASSIVE_SCAN,false));
        assertTrue(LumiaSessionSetupOwner.readyPreview(200L,intent,aeMode,flash,
                CaptureResult.CONTROL_AE_STATE_CONVERGED,CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED,true));
        assertTrue(LumiaSessionSetupOwner.readyPreview(300L,intent,aeMode,flash,
                CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED,CaptureResult.CONTROL_AF_STATE_PASSIVE_UNFOCUSED,true));
    }
}
