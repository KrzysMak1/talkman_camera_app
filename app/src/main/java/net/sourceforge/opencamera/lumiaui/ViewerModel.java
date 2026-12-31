// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** State rules of the Windows Photos style viewer, kept free of Android types for host tests. */
public final class ViewerModel {
    public enum Kind { PHOTO, LIVING, VIDEO }

    /** Entries of the "..." menu, in the order shown. */
    public enum Action {
        SLIDESHOW, PRINT, SHOW_STILL, SHOW_LIVING, SET_AS,
        PLAY_MOTION, PICK_FRAME, SAVE_MOTION, SAVE_VERSION, OPEN_GALLERY, INFO
    }

    /** Entries of the video edit sheet (wp_ss_20261124_0066). */
    public enum Edit { SAVE_FRAMES, TRIM }

    private ViewerModel() {}

    /** Menu of the current item. Windows entries come first and "file info" stays last (wp_ss_20261124_0064);
     *  the port's own functions sit between them. Rich Capture versions are added by the caller before
     *  {@link Action#SAVE_VERSION}. */
    public static List<Action> menu(Kind kind, boolean still, boolean versionShown, int photos, boolean canPrint) {
        List<Action> menu = new ArrayList<>();
        if (kind != Kind.VIDEO) {
            if (photos > 1) menu.add(Action.SLIDESHOW);
            if (canPrint) menu.add(Action.PRINT);
            if (kind == Kind.LIVING) menu.add(still ? Action.SHOW_LIVING : Action.SHOW_STILL);
            menu.add(Action.SET_AS);
        }
        if (kind == Kind.LIVING) {
            menu.add(Action.PLAY_MOTION);
            menu.add(Action.PICK_FRAME);
            menu.add(Action.SAVE_MOTION);
        }
        if (versionShown) menu.add(Action.SAVE_VERSION);
        menu.add(Action.OPEN_GALLERY);
        menu.add(Action.INFO);
        return menu;
    }

    public static List<Edit> videoEdits(boolean mp4) {
        List<Edit> edits = new ArrayList<>();
        edits.add(Edit.SAVE_FRAMES);
        if (mp4) edits.add(Edit.TRIM);
        return edits;
    }

    /** A Living Image plays on its own unless the file or the user says it is a still. */
    public static boolean still(Boolean userChoice, boolean disabledInFile) {
        return userChoice != null ? userChoice : disabledInFile;
    }

    /** What the delete dialog offers; a RAW file is only ever removed by its own choice. */
    public enum DeleteChoice { PHOTO, PHOTO_AND_RAW }

    public static List<DeleteChoice> deleteChoices(boolean rawExists) {
        return rawExists ? Arrays.asList(DeleteChoice.PHOTO, DeleteChoice.PHOTO_AND_RAW)
                : Collections.singletonList(DeleteChoice.PHOTO);
    }

    /** File names a DNG of the same shot can have, or an empty array without a photo name. */
    public static String[] rawNames(String photoName) {
        int dot = photoName == null ? -1 : photoName.lastIndexOf('.');
        if (dot <= 0) return new String[0];
        String base = photoName.substring(0, dot);
        return new String[] {base + ".dng", base + ".DNG"};
    }

    /** "00:05" as on the Windows transport bar; hours only when needed. */
    public static String time(long milliseconds) {
        long seconds = Math.max(0, milliseconds) / 1000;
        long hours = seconds / 3600;
        return hours == 0 ? String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d:%02d", hours, seconds / 60 % 60, seconds % 60);
    }

    /** Position to show after removing {@code index} from a list which now has {@code size} items:
     *  the next older one, else the previous one, else -1. */
    public static int indexAfterDelete(int index, int size) {
        return size <= 0 ? -1 : Math.max(0, Math.min(index, size - 1));
    }

    /** Next photo of the slide show, wrapping around; videos are skipped. -1 when there is no other photo. */
    public static int nextSlide(int current, boolean[] photo) {
        for (int step = 1; step < photo.length; step++) {
            int index = (current + step) % photo.length;
            if (photo[index]) return index;
        }
        return -1;
    }

    /** Offset of a zoomed image edge: centred while smaller than the view, otherwise no gap at either side. */
    public static float clampOffset(float offset, float content, float view) {
        if (content <= view) return (view - content) / 2f;
        return Math.max(view - content, Math.min(0f, offset));
    }

    public static float clampZoom(float zoom, float maximum) {
        return Math.max(1f, Math.min(zoom, maximum));
    }

    /** True while a zoomed image can still move in the swipe direction (negative: finger moving right). */
    public static boolean canPan(float offset, float content, float view, int direction) {
        if (content <= view + 0.5f) return false;
        return direction < 0 ? offset < -0.5f : offset > view - content + 0.5f;
    }
}
