package org.soutalab.facet.harness;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A control-padded harness value ({@code \\u001ctrue}, {@code \\u001c42},
 * {@code \\u001c2.5}, {@code \\u001c/tmp/dir}) is not the canonical spelling:
 * harness file/switch whitespace is ASCII, so it misses, falls back or
 * keeps its pad like an em-space pad instead of landing through
 * {@code String.trim} (or, for doubles, {@code Double.parseDouble}'s own
 * control trim).
 */
class HarnessConfigControlPaddedContractTest {

    private static final String[] TOUCHED = {
            "facet.validation",
            "facet.vulkan.controlProbeBool",
            "facet.validation.controlProbeCount",
            "facet.validation.controlProbeLong",
            "facet.validation.controlProbeRatio",
            "facet.vulkan.controlProbeDir",
    };

    private final Map<String, String> previous = new HashMap<>();

    @BeforeEach
    void saveClearAndSwitchOn() {
        for (String name : TOUCHED) {
            previous.put(name, System.getProperty(name));
            System.clearProperty(name);
        }
        System.setProperty("facet.validation", "true");
    }

    @AfterEach
    void restore() {
        for (String name : TOUCHED) {
            String value = previous.get(name);
            if (value == null) {
                System.clearProperty(name);
            } else {
                System.setProperty(name, value);
            }
        }
    }

    @Test
    void controlPaddedValuesMiss() {
        System.setProperty("facet.vulkan.controlProbeBool", "\u001ctrue");
        assertFalse(HarnessConfig.bool("controlProbeBool", true));
        System.setProperty("facet.vulkan.controlProbeBool", "true\u001d");
        assertFalse(HarnessConfig.bool("controlProbeBool", true));
        System.setProperty("facet.vulkan.controlProbeBool", "\u2003true");
        assertFalse(HarnessConfig.bool("controlProbeBool", true));

        System.setProperty("facet.validation.controlProbeCount", "\u001c42");
        assertEquals(1, HarnessConfig.integer("controlProbeCount", 1, 2));
        System.setProperty("facet.validation.controlProbeCount", "42\u001f");
        assertEquals(1, HarnessConfig.integer("controlProbeCount", 1, 2));
        System.setProperty("facet.validation.controlProbeCount", "\u200342");
        assertEquals(1, HarnessConfig.integer("controlProbeCount", 1, 2));

        System.setProperty("facet.validation.controlProbeLong", "\u000142");
        assertEquals(1L, HarnessConfig.longValue("controlProbeLong", 1L));
        System.setProperty("facet.validation.controlProbeLong", "\u200342");
        assertEquals(1L, HarnessConfig.longValue("controlProbeLong", 1L));

        System.setProperty("facet.validation.controlProbeRatio", "\u001c2.5");
        assertEquals(1.0D, HarnessConfig.doubleValue("controlProbeRatio", 1.0D));
        System.setProperty("facet.validation.controlProbeRatio", "2.5\u001d");
        assertEquals(1.0D, HarnessConfig.doubleValue("controlProbeRatio", 1.0D));
        System.setProperty("facet.validation.controlProbeRatio", "\u20032.5");
        assertEquals(1.0D, HarnessConfig.doubleValue("controlProbeRatio", 1.0D));

        // A padded path keeps its pad, so it no longer names the canonical
        // directory (it reads as a relative path under the working directory).
        System.setProperty("facet.vulkan.controlProbeDir", "\u001c/tmp/control-probe-dir");
        String padded = HarnessConfig.path("controlProbeDir");
        assertTrue(padded.endsWith("\u001c/tmp/control-probe-dir"));
        assertFalse("/tmp/control-probe-dir".equals(padded));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        System.setProperty("facet.vulkan.controlProbeBool", "true");
        assertTrue(HarnessConfig.bool("controlProbeBool", false));
        System.setProperty("facet.vulkan.controlProbeBool", " TRUE ");
        assertTrue(HarnessConfig.bool("controlProbeBool", false));
        System.setProperty("facet.vulkan.controlProbeBool", "\tfalse\r\n");
        assertFalse(HarnessConfig.bool("controlProbeBool", true));

        System.setProperty("facet.validation.controlProbeCount", "42");
        assertEquals(42, HarnessConfig.integer("controlProbeCount", 1, 2));
        System.setProperty("facet.validation.controlProbeCount", " 42 ");
        assertEquals(42, HarnessConfig.integer("controlProbeCount", 1, 2));
        System.setProperty("facet.validation.controlProbeCount", "junk");
        assertEquals(1, HarnessConfig.integer("controlProbeCount", 1, 2));

        System.setProperty("facet.validation.controlProbeLong", " 42 ");
        assertEquals(42L, HarnessConfig.longValue("controlProbeLong", 1L));

        System.setProperty("facet.validation.controlProbeRatio", "2.5");
        assertEquals(2.5D, HarnessConfig.doubleValue("controlProbeRatio", 1.0D));
        System.setProperty("facet.validation.controlProbeRatio", " 2.5 ");
        assertEquals(2.5D, HarnessConfig.doubleValue("controlProbeRatio", 1.0D));
        System.setProperty("facet.validation.controlProbeRatio", "junk");
        assertEquals(1.0D, HarnessConfig.doubleValue("controlProbeRatio", 1.0D));

        System.setProperty("facet.vulkan.controlProbeDir", "/tmp/control-probe-dir");
        assertEquals("/tmp/control-probe-dir", HarnessConfig.path("controlProbeDir"));
        System.setProperty("facet.vulkan.controlProbeDir", " /tmp/control-probe-dir ");
        assertEquals("/tmp/control-probe-dir", HarnessConfig.path("controlProbeDir"));
    }
}
