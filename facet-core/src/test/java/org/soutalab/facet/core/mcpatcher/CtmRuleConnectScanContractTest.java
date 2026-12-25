package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code Connect.parse} runs for every CTM rule a pack ships. It used
 * to trim the {@code connect=} value into one copy and lower-case it
 * into a second just to switch on six keywords; it now compares the
 * value in place on its ASCII trim bounds with the file's existing
 * ASCII-ignore-case helper. The rulings are unchanged: ASCII case
 * folds, ASCII whitespace pads trim, and non-ASCII spellings (Kelvin
 * sign, long s, dotless i), control pads and em-space pads still
 * refuse as unrecognised instead of landing as a keyword.
 */
class CtmRuleConnectScanContractTest {

    @Test
    void keywordsParseInAnyAsciiCase() {
        assertEquals(CtmRule.Connect.BLOCK, CtmRule.Connect.parse("block"));
        assertEquals(CtmRule.Connect.BLOCK, CtmRule.Connect.parse("BLOCK"));
        assertEquals(CtmRule.Connect.MATERIAL, CtmRule.Connect.parse("Material"));
        assertEquals(CtmRule.Connect.STATE, CtmRule.Connect.parse("sTaTe"));
        assertEquals(CtmRule.Connect.TILE, CtmRule.Connect.parse("TILE"));
        assertEquals(CtmRule.Connect.BLOCK_OR_MATERIAL,
                CtmRule.Connect.parse("BlockOrMaterial"));
        assertEquals(CtmRule.Connect.NONE, CtmRule.Connect.parse("none"));
    }

    @Test
    void asciiWhitespacePadsStillTrim() {
        assertEquals(CtmRule.Connect.BLOCK, CtmRule.Connect.parse("  block  "));
        assertEquals(CtmRule.Connect.TILE, CtmRule.Connect.parse("\ttile\r\n"));
        assertEquals(CtmRule.Connect.NONE, CtmRule.Connect.parse("\u000Bnone\f"));
    }

    @Test
    void absentDefaultsAndBlankRefuses() {
        assertEquals(CtmRule.Connect.BLOCK, CtmRule.Connect.parse(null));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse(""));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("   "));
    }

    @Test
    void nonAsciiSpellingsStillRefuse() {
        // The Kelvin sign folds to k under String.toLowerCase; the
        // long s and dotless i fold under equalsIgnoreCase. None of
        // them is the ASCII keyword.
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("bloc\u212A"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("\u017Ftate"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("t\u0131le"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("\u001Cblock"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("\u2003block"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("block\u2003"));
    }

    @Test
    void nearMissesStillRefuse() {
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("bloc"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("blockx"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("block or material"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("blockormateria"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("none0"));
        assertEquals(CtmRule.Connect.UNKNOWN, CtmRule.Connect.parse("banana"));
    }

    @Test
    void ruleParseWiringIsUnchanged() {
        assertEquals(CtmRule.Connect.BLOCK_OR_MATERIAL,
                CtmRule.parse(McPatcherProperties.parse(
                        "method=ctm\ntiles=0\nconnect=BlockOrMaterial\n"),
                        "test.properties").connect());
    }
}
