package org.soutalab.facet.harness;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The legacy command-line layer of {@link HarnessConfig}: with the master switch on, a key set as
 * {@code -Dfacet.vulkan.<key>} (or, second, {@code -Dfacet.validation.<key>}) is honoured below the
 * harness file and above the defaults; with the switch off it is ignored entirely, so a player's run
 * cannot wake a harness instrument through a stray launcher argument.
 * <p>
 * The probe keys are chosen to not exist in any harness file the test working directory might carry, so
 * the file layer reads as absent throughout.
 */
class HarnessConfigLegacyPropertyTest {

    private static final String[] TOUCHED = {
            "facet.validation",
            "facet.vulkan.legacyProbeBool",
            "facet.validation.legacyProbeBool",
            "facet.vulkan.legacyProbeText",
            "facet.validation.legacyProbeText",
            "facet.validation.legacyProbeCount",
            "facet.validation.legacyProbeLong",
            "facet.validation.legacyProbeRatio",
            "facet.vulkan.legacyProbeDir",
    };

    private final Map<String, String> previous = new HashMap<>();

    @BeforeEach
    void saveAndClear() {
        for (String name : TOUCHED) {
            previous.put(name, System.getProperty(name));
            System.clearProperty(name);
        }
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

    private static void switchOn() {
        System.setProperty("facet.validation", "true");
    }

    @Test
    void vulkanSpellingIsHonouredWhenTheSwitchIsOn() {
        switchOn();
        System.setProperty("facet.vulkan.legacyProbeBool", "false");
        assertFalse(HarnessConfig.bool("legacyProbeBool", true));

        System.setProperty("facet.vulkan.legacyProbeBool", "true");
        assertTrue(HarnessConfig.bool("legacyProbeBool", false));
    }

    @Test
    void validationSpellingIsHonouredWhenTheSwitchIsOn() {
        switchOn();
        System.setProperty("facet.validation.legacyProbeCount", "7");
        assertEquals(7, HarnessConfig.integer("legacyProbeCount", 1, 2));
    }

    @Test
    void vulkanSpellingWinsOverTheValidationSpelling() {
        switchOn();
        System.setProperty("facet.validation.legacyProbeText", "from-validation");
        System.setProperty("facet.vulkan.legacyProbeText", "from-vulkan");
        assertEquals("from-vulkan", HarnessConfig.string("legacyProbeText", "harness", "shipping"));
    }

    @Test
    void longAndDoubleComeFromTheLegacySpellings() {
        switchOn();
        System.setProperty("facet.validation.legacyProbeLong", "1234567890123");
        System.setProperty("facet.validation.legacyProbeRatio", "2.5");
        assertEquals(1234567890123L, HarnessConfig.longValue("legacyProbeLong", 1L));
        assertEquals(2.5D, HarnessConfig.doubleValue("legacyProbeRatio", 1.0D));
    }

    @Test
    void pathIsHonouredFromTheVulkanSpellingWhenTheSwitchIsOn() {
        switchOn();
        System.setProperty("facet.vulkan.legacyProbeDir", "/tmp/legacy-probe-dir");
        assertEquals("/tmp/legacy-probe-dir", HarnessConfig.path("legacyProbeDir"));
    }

    @Test
    void legacySpellingsAreIgnoredWhenTheSwitchIsOff() {
        // No facet.validation=true: the run is a player's run as far as this class is concerned.
        System.setProperty("facet.vulkan.legacyProbeBool", "true");
        System.setProperty("facet.validation.legacyProbeCount", "7");
        System.setProperty("facet.validation.legacyProbeText", "from-validation");
        System.setProperty("facet.vulkan.legacyProbeDir", "/tmp/legacy-probe-dir");

        assertFalse(HarnessConfig.bool("legacyProbeBool", true));
        assertEquals(2, HarnessConfig.integer("legacyProbeCount", 1, 2));
        assertEquals("shipping", HarnessConfig.string("legacyProbeText", "harness", "shipping"));
        assertNull(HarnessConfig.path("legacyProbeDir"));
    }
}
