package org.soutalab.facet.harness;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Master-switch grammar: {@code -Dfacet.validation} resolves {@code 1}/
 * {@code true} on and {@code 0}/{@code false} off, surrounding ASCII
 * whitespace ignored, like the {@code DebugProps} grammar the rest of the
 * tree's switches resolve through. {@code Boolean.getBoolean} read
 * {@code =1} and a padded {@code " true "} as off, so a leg arming the
 * whole harness that way ran with every instrument dark and no sign the
 * master switch never woke. A control or Unicode pad is not switch
 * whitespace and stays off.
 */
class HarnessConfigMasterSwitchGrammarContractTest {

    private String previous;

    @BeforeEach
    void saveAndClear() {
        previous = System.getProperty("facet.validation");
        System.clearProperty("facet.validation");
    }

    @AfterEach
    void restore() {
        if (previous == null) {
            System.clearProperty("facet.validation");
        } else {
            System.setProperty("facet.validation", previous);
        }
    }

    private static void master(String value) {
        if (value == null) {
            System.clearProperty("facet.validation");
        } else {
            System.setProperty("facet.validation", value);
        }
    }

    @Test
    void oneAndAsciiPaddedSpellingsArmTheHarness() {
        master("1");
        assertTrue(HarnessConfig.enabled());
        master(" 1 ");
        assertTrue(HarnessConfig.enabled());
        master("\t1\r\n");
        assertTrue(HarnessConfig.enabled());
        master("true");
        assertTrue(HarnessConfig.enabled());
        master(" TRUE ");
        assertTrue(HarnessConfig.enabled());
        master("\t\n\u000b\ftrue\r");
        assertTrue(HarnessConfig.enabled());
    }

    @Test
    void absentZeroFalseAndUnrecognisedStayOff() {
        master(null);
        assertFalse(HarnessConfig.enabled());
        master("0");
        assertFalse(HarnessConfig.enabled());
        master(" 0 ");
        assertFalse(HarnessConfig.enabled());
        master("false");
        assertFalse(HarnessConfig.enabled());
        master("\tfalse\r\n");
        assertFalse(HarnessConfig.enabled());
        master("garbage");
        assertFalse(HarnessConfig.enabled());
        master("yes");
        assertFalse(HarnessConfig.enabled());
        master("2");
        assertFalse(HarnessConfig.enabled());
        master("01");
        assertFalse(HarnessConfig.enabled());
        master("");
        assertFalse(HarnessConfig.enabled());
    }

    @Test
    void aControlOrUnicodePadStaysOff() {
        master("\u001c1");
        assertFalse(HarnessConfig.enabled());
        master("1\u001d");
        assertFalse(HarnessConfig.enabled());
        master("\u20031");
        assertFalse(HarnessConfig.enabled());
        master("1\u00a0");
        assertFalse(HarnessConfig.enabled());
        master("\u001ctrue");
        assertFalse(HarnessConfig.enabled());
        master("fal\u017fe");
        assertFalse(HarnessConfig.enabled());
    }
}
