package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The {@code angelica.disableGlCache} switch resolves through the tree's
 * switch grammar: {@code =1} and a padded {@code " true "} bypass the GL
 * state cache as asked instead of raw {@code Boolean.parseBoolean}
 * silently reading them as off and leaving the cache on. Drives the pure
 * production seam; unset/unrecognised values and control/Unicode pads
 * stay off (cache stays on, as before).
 */
class GLStateManagerDisableGlCacheGrammarContractTest {

    @Test
    void acceptsOneAndAsciiPaddedTrue() {
        assertTrue(GLStateManager.disableGlCache("1"));
        assertTrue(GLStateManager.disableGlCache(" true "));
        assertTrue(GLStateManager.disableGlCache("\tTRUE\r\n"));
        assertTrue(GLStateManager.disableGlCache("true"));
        assertTrue(GLStateManager.disableGlCache("TrUe"));
    }

    @Test
    void offSpellingsAndUnrecognisedStayOff() {
        assertFalse(GLStateManager.disableGlCache(null));
        assertFalse(GLStateManager.disableGlCache(""));
        assertFalse(GLStateManager.disableGlCache("0"));
        assertFalse(GLStateManager.disableGlCache(" false "));
        assertFalse(GLStateManager.disableGlCache("false"));
        assertFalse(GLStateManager.disableGlCache("garbage"));
        assertFalse(GLStateManager.disableGlCache("\u2003true"));
        assertFalse(GLStateManager.disableGlCache("true\u001c"));
    }
}
