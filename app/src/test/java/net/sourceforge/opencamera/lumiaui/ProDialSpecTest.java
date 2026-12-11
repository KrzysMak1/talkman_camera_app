// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import net.sourceforge.opencamera.R;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class ProDialSpecTest {
    @Test
    public void whiteBalanceRunsFromAutoThroughFourCamGlyphs() {
        ProDialSpec spec = ProDialSpec.WHITE_BALANCE;
        assertLabels(spec, "auto", "\uE753", "\uE706", "\uEA75", "\uEA80");
        assertEquals("\uEA7B", spec.thumbGlyph);
        assertEquals(0, spec.defaultIndex);
        assertTrue(spec.values.get(0).dimmed);
        for (ProDialSpec.Value value : spec.values.subList(1, spec.values.size())) {
            assertTrue(value.cameraGlyph);
        }
    }

    @Test
    public void focusShowsAutoManualAndInfinity() {
        List<ProDialSpec.Value> values = ProDialSpec.FOCUS.values;
        assertEquals(102, values.size());
        assertEquals("auto", values.get(0).label);
        assertEquals("0%", values.get(1).description);
        for (int i = 1; i < values.size() - 1; i++) {
            assertEquals("\uEA7C", values.get(i).label);
            assertTrue(values.get(i).cameraGlyph);
        }
        assertEquals("99%", values.get(100).description);
        assertEquals("\uEA76", values.get(101).label);
    }

    @Test
    public void isoIncludesThe50StopAt59Seconds() {
        assertLabels(ProDialSpec.ISO, "auto", "50", "100", "200", "400", "800", "1600", "3200");
    }

    @Test
    public void shutterRunsFromAutoAndFastestThroughFourSeconds() {
        assertLabels(ProDialSpec.SHUTTER_SPEED, "auto",
                "1/16000", "1/8000", "1/6400", "1/5000", "1/4000", "1/3200", "1/2500",
                "1/2000", "1/1600", "1/1250", "1/1000", "1/800", "1/640", "1/500", "1/400",
                "1/320", "1/250", "1/200", "1/125", "1/100", "1/80", "1/60", "1/50", "1/40",
                "1/30", "1/25", "1/20", "1/15", "1/13", "1/10", "1/8", "1/6", "1/5", "1/4",
                "0.3s", "0.4s", "0.5s", "0.6s", "0.8s", "1s", "1.3s", "1.6s", "2s", "2.5s",
                "3.2s", "4s");
    }

    @Test
    public void evUsesAThirdStopStepAndStartsAtZero() {
        ProDialSpec spec = ProDialSpec.EV;
        assertLabels(spec, "-3.0", "-2.7", "-2.3", "-2.0", "-1.7", "-1.3", "-1.0",
                "-0.7", "-0.3", "0.0", "0.3", "0.7", "1.0", "1.3", "1.7", "2.0", "2.3",
                "2.7", "3.0");
        assertEquals(9, spec.defaultIndex);
        assertTrue(spec.values.get(spec.defaultIndex).dimmed);
    }

    @Test
    public void titlesUseTheLocalizedWindowsInfoResources() {
        assertEquals(R.string.win_NLNokiaCameraWhiteBalanceInfoText, ProDialSpec.WHITE_BALANCE.titleResId);
        assertEquals(R.string.win_NLNokiaCameraFocusInfoText, ProDialSpec.FOCUS.titleResId);
        assertEquals(R.string.win_NLNokiaCameraISOInfoText, ProDialSpec.ISO.titleResId);
        assertEquals(R.string.win_NLNokiaCameraShutterSpeedInfoText, ProDialSpec.SHUTTER_SPEED.titleResId);
        assertEquals(R.string.win_NLNokiaCameraEVInfoText, ProDialSpec.EV.titleResId);
    }

    private void assertLabels(ProDialSpec spec, String... expected) {
        assertArrayEquals(expected, spec.values.stream().map(value -> value.label).toArray(String[]::new));
    }
}
