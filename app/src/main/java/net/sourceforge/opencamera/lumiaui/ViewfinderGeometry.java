// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

final class ViewfinderGeometry {
    // CaptureButton.xaml: minimized ContentGrid.Width=64, displayed at half scale in 0015.
    static final float MODE_FACE = CaptureButtonState.CONTENT_SIZE / 2f;
    // ViewfinderButton.xaml: ContentGrid.Width=36 and RootGrid.Width=48.
    static final float VIEWFINDER_FACE = 36;
    static final int VIEWFINDER_TARGET = 48;
    // wp_ss_20261120_0015: opaque grey frame inside the 144 px square roll preview.
    static final float THUMBNAIL_BORDER = 1;
    // wp_ss_20261124_0016/0017: C(968,2144), 144 px circle, pause ink 22 × 44 px.
    static final int PAUSE_X = 62;
    static final int PAUSE_BOTTOM = 56;
    static final float PAUSE_GLYPH = 15;

    private ViewfinderGeometry() {}

    static float coverScale(int width, int height, int previewWidth, int previewHeight) {
        if (width <= 0 || height <= 0 || previewWidth <= 0 || previewHeight <= 0) {
            return 1f;
        }
        return Math.max(1f, Math.max((float) width / previewWidth, (float) height / previewHeight));
    }

    static float scaleFromCenter(float position, int size, float scale) {
        float center = size / 2f;
        return center + (position - center) * scale;
    }
}
