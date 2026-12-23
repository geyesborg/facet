package org.soutalab.facet.harness;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Harness-boolean switch grammar: a value naming a harness boolean - a
 * {@code facet-harness.properties} entry or, with the master switch on, a
 * legacy {@code -Dfacet.vulkan.<key>} / {@code -Dfacet.validation.<key>}
 * spelling - resolves {@code 1}/{@code true} on and {@code 0}/{@code false}
 * off, surrounding ASCII whitespace ignored, like the {@code DebugProps}
 * grammar the rest of the tree's switches resolve through.
 * {@code Boolean.parseBoolean} read {@code "1"} as off, so a leg arming a
 * harness instrument with {@code =1} got silence with no sign the
 * instrument never woke. An unrecognised value still forces off over the
 * harness default (the shape {@code HarnessConfigControlPaddedContractTest}
 * pins), and a control or Unicode pad is not switch whitespace.
 * <p>
 * The probe key is chosen to not exist in any harness file the test working
 * directory might carry, so the file layer reads as absent throughout.
 */
class HarnessConfigOneGrammarContractTest {

    private static final String[] TOUCHED = {
            "facet.validation",
            "facet.vulkan.oneProbeBool",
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

    private static void probe(String value) {
        System.setProperty("facet.vulkan.oneProbeBool", value);
    }

    @Test
    void oneAndAsciiPaddedOneArmTheBoolean() {
        probe("1");
        assertTrue(HarnessConfig.bool("oneProbeBool", false));
        probe(" 1 ");
        assertTrue(HarnessConfig.bool("oneProbeBool", false));
        probe("\t1\r\n");
        assertTrue(HarnessConfig.bool("oneProbeBool", false));
        probe("true");
        assertTrue(HarnessConfig.bool("oneProbeBool", false));
        probe(" TRUE ");
        assertTrue(HarnessConfig.bool("oneProbeBool", false));
    }

    @Test
    void zeroFalseAndUnrecognisedForceOffOverTheHarnessDefault() {
        probe("0");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe(" 0 ");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("false");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("\tfalse\r\n");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("garbage");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("yes");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("2");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("01");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
    }

    @Test
    void aControlOrUnicodePadStaysUnrecognised() {
        probe("\u001c1");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("1\u001d");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("\u20031");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("1\u00a0");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("\u001ctrue");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
        probe("fal\u017fe");
        assertFalse(HarnessConfig.bool("oneProbeBool", true));
    }
}
