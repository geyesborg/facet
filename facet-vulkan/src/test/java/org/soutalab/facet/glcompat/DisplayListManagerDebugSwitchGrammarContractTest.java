package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code angelica.debugDisplayLists} /
 * {@code angelica.logDisplayListCompilation} switches resolve through the
 * tree's switch grammar: {@code =1} and a padded {@code " true "} arm them
 * as asked instead of raw {@code Boolean.getBoolean} silently reading them
 * as off. Drives the pure production seam; unset/unrecognised values and
 * control/Unicode pads stay off.
 */
class DisplayListManagerDebugSwitchGrammarContractTest {

    @Test
    void acceptsOneAndAsciiPaddedTrue() {
        assertTrue(DisplayListManager.debugSwitch("1"));
        assertTrue(DisplayListManager.debugSwitch(" true "));
        assertTrue(DisplayListManager.debugSwitch("\tTRUE\r\n"));
        assertTrue(DisplayListManager.debugSwitch("true"));
        assertTrue(DisplayListManager.debugSwitch("TrUe"));
    }

    @Test
    void offSpellingsAndUnrecognisedStayOff() {
        assertFalse(DisplayListManager.debugSwitch(null));
        assertFalse(DisplayListManager.debugSwitch(""));
        assertFalse(DisplayListManager.debugSwitch("0"));
        assertFalse(DisplayListManager.debugSwitch(" false "));
        assertFalse(DisplayListManager.debugSwitch("false"));
        assertFalse(DisplayListManager.debugSwitch("garbage"));
        assertFalse(DisplayListManager.debugSwitch("\u2003true"));
        assertFalse(DisplayListManager.debugSwitch("true\u001c"));
    }
}
