// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;

public class LumiaFeatureStatusTest {
    @Test
    public void messagesPerKind() {
        assertEquals(LumiaFeatureStatus.PENDING, LumiaFeatureStatus.forImplementation("pending"));
        assertEquals(LumiaFeatureStatus.WINDOWS_UI, LumiaFeatureStatus.forImplementation("windows_ui"));
        assertEquals(LumiaFeatureStatus.NOT_ON_950, LumiaFeatureStatus.forImplementation("not_on_950"));
        assertEquals(LumiaFeatureStatus.HARDWARE_LIMIT, LumiaFeatureStatus.forImplementation("hardware_limit"));
        assertNull(LumiaFeatureStatus.forImplementation("native"));
        assertNull(LumiaFeatureStatus.forImplementation("vendor"));
        assertNull(LumiaFeatureStatus.forImplementation(null));
    }

    private static String implementationOf(String json, String id) {
        Matcher m = Pattern.compile("\"id\": \"" + Pattern.quote(id) + "\"(?:(?!\"id\": \").)*?\"implementation\": \"([a-z_0-9]+)\"",
                Pattern.DOTALL).matcher(json);
        assertTrue("missing " + id, m.find());
        return m.group(1);
    }

    @Test
    public void catalogueReflectsImplementedFeatures() throws Exception {
        String json = new String(Files.readAllBytes(Paths.get("src/main/assets/lumia_features.json")), StandardCharsets.UTF_8);
        for (String id : new String[] {"hdr", "living_motion", "panorama", "slow_motion", "rich_edit"})
            assertEquals(id, "windows_ui", implementationOf(json, id));
        for (String id : new String[] {"bracketing", "bracket_ev", "dual_resolution"})
            assertEquals(id, "not_on_950", implementationOf(json, id));
        for (String id : new String[] {"ois", "rgb_flash"})
            assertEquals(id, "hardware_limit", implementationOf(json, id));
        assertEquals("pending", implementationOf(json, "moment_capture"));
        Matcher kinds = Pattern.compile("\"implementation\": \"([a-z_0-9]+)\"").matcher(json);
        while (kinds.find()) {
            String k = kinds.group(1);
            assertTrue("unknown kind " + k, k.matches("pending|windows_ui|not_on_950|hardware_limit|native|vendor|device|mixed|storage|gallery|reset"));
        }
    }
}
