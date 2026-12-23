package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Unicode case-fold CTM keys: known keys are fixed ASCII words
 * recognised in any ASCII case, so a long-s or dotless-i spelling
 * of {@code tiles}/{@code minHeight}/{@code biomes}/{@code faces}/
 * {@code symmetry} is an unknown key, not that known key. ASCII
 * spellings in any case keep applying, canonical winning.
 */
class CtmRuleKeyUnicodeCaseFoldContractTest {

    @Test
    void unicodeFoldKeysDoNotInstall() {
        var props = McPatcherProperties.parse(
                "t\u0131les=x\nm\u0131nHeight=5\nb\u0131omes=plains\n"
                        + "face\u017f=top\n\u017fymmetry=2\n");
        assertNull(CtmRule.value(props, "tiles"));
        assertNull(CtmRule.value(props, "minHeight"));
        assertNull(CtmRule.value(props, "biomes"));
        assertNull(CtmRule.value(props, "faces"));
        assertNull(CtmRule.value(props, "symmetry"));
        assertFalse(CtmRule.contains(props, "tiles"));
        assertFalse(CtmRule.contains(props, "symmetry"));
    }

    @Test
    void asciiKeysInAnyCaseStillApply() {
        var props = McPatcherProperties.parse(
                "TILES=x\nMinHeight=5\nBIOMES=plains\nFACES=top\nSYMMETRY=2\n");
        assertEquals("x", CtmRule.value(props, "tiles"));
        assertEquals("5", CtmRule.value(props, "minHeight"));
        assertEquals("plains", CtmRule.value(props, "biomes"));
        assertEquals("top", CtmRule.value(props, "faces"));
        assertEquals("2", CtmRule.value(props, "symmetry"));
        assertTrue(CtmRule.contains(props, "tiles"));
    }

    @Test
    void canonicalSpellingWinsAndFoldDoesNotShadow() {
        var props = McPatcherProperties.parse("tiles=canonical\nt\u0131les=fold\nTILES=upper\n");
        assertEquals("canonical", CtmRule.value(props, "tiles"));
    }
}
