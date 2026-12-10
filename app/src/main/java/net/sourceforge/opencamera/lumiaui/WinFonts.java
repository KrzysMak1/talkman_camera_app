package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Typeface;

public enum WinFonts {
    REGULAR("segoeui.ttf"),
    LIGHT("segoeuil.ttf"),
    SEMILIGHT("segoeuisl.ttf"),
    SEMIBOLD("seguisb.ttf"),
    BOLD("segoeuib.ttf"),
    BLACK("seguibl.ttf"),
    MDL2("segmdl2.ttf"),
    CAM("CamMDL2.ttf");

    private final String filename;
    private Typeface typeface;

    WinFonts(String filename) {
        this.filename = filename;
    }

    public synchronized Typeface get(Context context) {
        if (typeface == null) {
            typeface = Typeface.createFromAsset(context.getAssets(), "fonts/" + filename);
        }
        return typeface;
    }
}
