// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.util.List;
import java.util.function.Consumer;

/** Ownership of ordinary RAW save requests at actual queue admission and batch dispatch. */
final class RawSaveOwnership {
    private RawSaveOwnership() { }

    /** A real admitted request belongs to the saver; a rejected request never left its caller. */
    static boolean admit(boolean admitted, Runnable releaseUnadmitted) {
        if (!admitted) releaseUnadmitted.run();
        return admitted;
    }

    /** The attempted request owns its own cleanup. Only the never-submitted suffix is local. */
    static <T> void releaseUnsubmitted(List<T> values, int firstUnsubmitted, Consumer<T> release) {
        for (int i = firstUnsubmitted; i < values.size(); i++) release.accept(values.get(i));
    }
}
