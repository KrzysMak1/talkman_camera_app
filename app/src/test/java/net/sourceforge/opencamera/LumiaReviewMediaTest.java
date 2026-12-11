// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class LumiaReviewMediaTest {
    @Test
    public void usesTheProviderTypeWhenKnown() {
        assertEquals("image/jpeg", LumiaReviewMedia.resolveMime("IMAGE/JPEG", null));
        assertEquals("video/mp4", LumiaReviewMedia.resolveMime("video/mp4", "renamed.jpg"));
        assertEquals("video/3gpp", LumiaReviewMedia.resolveMime("video/3gpp", null));
    }

    @Test
    public void canIdentifyDocumentsWithGenericTypes() {
        assertEquals("image/jpeg", LumiaReviewMedia.resolveMime(null, "IMG_123.JPG"));
        assertEquals("video/mp4", LumiaReviewMedia.resolveMime("application/octet-stream", "VID_123.MP4"));
        assertEquals("image/png", LumiaReviewMedia.resolveMime("", "picture.png"));
    }

    @Test
    public void leavesRawAndUnknownFormatsForTheExternalGallery() {
        assertNull(LumiaReviewMedia.resolveMime("image/x-adobe-dng", "renamed.jpg"));
        assertNull(LumiaReviewMedia.resolveMime(null, "IMG_123.DNG"));
        assertNull(LumiaReviewMedia.resolveMime(null, "jpg"));
        assertNull(LumiaReviewMedia.resolveMime(null, null));
    }
}
