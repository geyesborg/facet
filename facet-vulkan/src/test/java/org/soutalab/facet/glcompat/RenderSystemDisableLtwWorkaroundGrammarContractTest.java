package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code angelica.disableLtwWorkaround} switch resolves through the
 * tree's switch grammar: {@code =1} and a padded {@code " true "} disable
 * the LTW workaround as asked instead of raw {@code Boolean.getBoolean}
 * silently reading them as off and letting version-string detection turn
 * it back on. Drives the pure production seam; unset/unrecognised values
 * and control/Unicode pads stay off (detection runs as before).
 */
class RenderSystemDisableLtwWorkaroundGrammarContractTest {

    @Test
    void acceptsOneAndAsciiPaddedTrue() {
        assertTrue(RenderSystem.disableLtwWorkaround("1"));
        assertTrue(RenderSystem.disableLtwWorkaround(" true "));
        assertTrue(RenderSystem.disableLtwWorkaround("\tTRUE\r\n"));
        assertTrue(RenderSystem.disableLtwWorkaround("true"));
        assertTrue(RenderSystem.disableLtwWorkaround("TrUe"));
    }

    @Test
    void offSpellingsAndUnrecognisedStayOff() {
        assertFalse(RenderSystem.disableLtwWorkaround(null));
        assertFalse(RenderSystem.disableLtwWorkaround(""));
        assertFalse(RenderSystem.disableLtwWorkaround("0"));
        assertFalse(RenderSystem.disableLtwWorkaround(" false "));
        assertFalse(RenderSystem.disableLtwWorkaround("false"));
        assertFalse(RenderSystem.disableLtwWorkaround("garbage"));
        assertFalse(RenderSystem.disableLtwWorkaround("\u2003true"));
        assertFalse(RenderSystem.disableLtwWorkaround("true\u001c"));
    }
}
