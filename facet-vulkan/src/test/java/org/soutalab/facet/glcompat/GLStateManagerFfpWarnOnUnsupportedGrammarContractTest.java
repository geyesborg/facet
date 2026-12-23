package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code angelica.ffp.warnOnUnsupported} switch resolves through the
 * tree's switch grammar: {@code =1} and a padded {@code " true "} downgrade
 * unsupported fixed-function calls to once-per-function warnings as asked
 * instead of raw {@code Boolean.parseBoolean} silently reading them as off
 * and keeping the throw. Drives the pure production seam;
 * unset/unrecognised values and control/Unicode pads stay off (the throw
 * stays, as before).
 */
class GLStateManagerFfpWarnOnUnsupportedGrammarContractTest {

    @Test
    void acceptsOneAndAsciiPaddedTrue() {
        assertTrue(GLStateManager.ffpWarnOnUnsupported("1"));
        assertTrue(GLStateManager.ffpWarnOnUnsupported(" true "));
        assertTrue(GLStateManager.ffpWarnOnUnsupported("\tTRUE\r\n"));
        assertTrue(GLStateManager.ffpWarnOnUnsupported("true"));
        assertTrue(GLStateManager.ffpWarnOnUnsupported("TrUe"));
    }

    @Test
    void offSpellingsAndUnrecognisedStayOff() {
        assertFalse(GLStateManager.ffpWarnOnUnsupported(null));
        assertFalse(GLStateManager.ffpWarnOnUnsupported(""));
        assertFalse(GLStateManager.ffpWarnOnUnsupported("0"));
        assertFalse(GLStateManager.ffpWarnOnUnsupported(" false "));
        assertFalse(GLStateManager.ffpWarnOnUnsupported("false"));
        assertFalse(GLStateManager.ffpWarnOnUnsupported("garbage"));
        assertFalse(GLStateManager.ffpWarnOnUnsupported("\u2003true"));
        assertFalse(GLStateManager.ffpWarnOnUnsupported("true\u001c"));
    }
}
