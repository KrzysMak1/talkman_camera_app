// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;

/** Actual delivered RAW leases, keyed by identity; caller owns the controller lock. */
public final class LumiaRawLeaseRegistry {
    private final IdentityHashMap<Object, Object> leases = new IdentityHashMap<>();

    public void add(Object lease, Object reader) {
        if (lease != null) leases.put(lease, reader);
    }

    public void remove(Object lease) { leases.remove(lease); }

    public boolean hasReader(Object reader) {
        for (Object held : leases.values()) if (held == reader) return true;
        return false;
    }

    /** Existing explicit reader close owns the boundary; no lease is closed here. */
    public void forgetReader(Object reader) {
        Iterator<Map.Entry<Object, Object>> iterator = leases.entrySet().iterator();
        while (iterator.hasNext()) if (iterator.next().getValue() == reader) iterator.remove();
    }
}
