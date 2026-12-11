// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import static org.junit.Assert.assertEquals;

import java.util.HashMap;
import java.util.Map;

import org.junit.Test;

public class ProDialBindingTest {
    private static Map<String, String> m(String... kv) {
        Map<String, String> r = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) r.put(kv[i], kv[i + 1]);
        return r;
    }

    @Test
    public void isoUsesCatalogueValues() {
        assertEquals(m("iso", "auto"), ProDialBinding.options(ProDialSpec.ISO, 0));
        assertEquals(m("iso", "ISO400"), ProDialBinding.options(ProDialSpec.ISO, 4)); // auto, 50, 100, 200, 400
        assertEquals(4, ProDialBinding.index(ProDialSpec.ISO, m("iso", "ISO400")));
        assertEquals(0, ProDialBinding.index(ProDialSpec.ISO, m()));
    }

    @Test
    public void shutterInMilliseconds() {
        int i125 = ProDialSpec.SHUTTER_SPEED.values.indexOf(find(ProDialSpec.SHUTTER_SPEED, "1/125"));
        assertEquals(m("shutter", "8"), ProDialBinding.options(ProDialSpec.SHUTTER_SPEED, i125));
        int i4 = ProDialSpec.SHUTTER_SPEED.values.size() - 1;
        assertEquals(m("shutter", "4000"), ProDialBinding.options(ProDialSpec.SHUTTER_SPEED, i4));
        assertEquals(i125, ProDialBinding.index(ProDialSpec.SHUTTER_SPEED, m("shutter", "8")));
        assertEquals(m("shutter", "0"), ProDialBinding.options(ProDialSpec.SHUTTER_SPEED, 0));
    }

    @Test
    public void evInSixths() {
        assertEquals(m("ev", "0"), ProDialBinding.options(ProDialSpec.EV, 9));
        assertEquals(m("ev", "-18"), ProDialBinding.options(ProDialSpec.EV, 0));
        assertEquals(m("ev", "2"), ProDialBinding.options(ProDialSpec.EV, 10)); // +0.3 EV = 1/3 = 2 sixths
        assertEquals(10, ProDialBinding.index(ProDialSpec.EV, m("ev", "2")));
        assertEquals(9, ProDialBinding.index(ProDialSpec.EV, m()));
    }

    @Test
    public void whiteBalanceOrder() {
        assertEquals(m("wb", "cloudy-daylight"), ProDialBinding.options(ProDialSpec.WHITE_BALANCE, 1));
        assertEquals(4, ProDialBinding.index(ProDialSpec.WHITE_BALANCE, m("wb", "incandescent")));
        assertEquals(0, ProDialBinding.index(ProDialSpec.WHITE_BALANCE, m("wb", "kelvin")));
    }

    @Test
    public void focusModesAndPosition() {
        assertEquals(m("focus", "auto"), ProDialBinding.options(ProDialSpec.FOCUS, 0));
        assertEquals(m("focus", "manual", "focus_position", "30"), ProDialBinding.options(ProDialSpec.FOCUS, 31));
        assertEquals(m("focus", "infinity"), ProDialBinding.options(ProDialSpec.FOCUS, 101));
        assertEquals(31, ProDialBinding.index(ProDialSpec.FOCUS, m("focus", "manual", "focus_position", "30")));
        assertEquals(101, ProDialBinding.index(ProDialSpec.FOCUS, m("focus", "infinity")));
    }

    private static ProDialSpec.Value find(ProDialSpec spec, String label) {
        for (ProDialSpec.Value v : spec.values) if (v.label.equals(label)) return v;
        throw new AssertionError(label);
    }
}
