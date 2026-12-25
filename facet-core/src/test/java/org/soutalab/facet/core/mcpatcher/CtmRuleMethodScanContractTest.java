package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code Method.parse} runs for every CTM rule a pack ships. It used
 * to trim the {@code method=} value into two copies (the blank check
 * and the switch) and lower-case it into a third just to switch on
 * the method keywords; it now compares the value in place on its
 * ASCII trim bounds with the file's existing ASCII-ignore-case
 * helper, as {@code Connect.parse} already does. The rulings are
 * unchanged: ASCII case folds, ASCII whitespace pads trim, and
 * non-ASCII spellings (long s, dotless i, dotted capital I), control
 * pads and em-space pads still refuse as unrecognised instead of
 * landing as a keyword. No keyword contains k, so a Kelvin-sign
 * spelling never landed under the old lower-cased switch either.
 */
class CtmRuleMethodScanContractTest {

    @Test
    void keywordsParseInAnyAsciiCase() {
        assertEquals(CtmRule.Method.CTM, CtmRule.Method.parse("ctm"));
        assertEquals(CtmRule.Method.CTM, CtmRule.Method.parse("CTM"));
        assertEquals(CtmRule.Method.CTM_COMPACT, CtmRule.Method.parse("Ctm_Compact"));
        assertEquals(CtmRule.Method.CTM_COMPACT, CtmRule.Method.parse("COMPACT"));
        assertEquals(CtmRule.Method.OVERLAY, CtmRule.Method.parse("Overlay"));
        assertEquals(CtmRule.Method.OVERLAY_CTM, CtmRule.Method.parse("OVERLAY_CTM"));
        assertEquals(CtmRule.Method.OVERLAY_RANDOM, CtmRule.Method.parse("overlay_Random"));
        assertEquals(CtmRule.Method.OVERLAY_REPEAT, CtmRule.Method.parse("Overlay_Repeat"));
        assertEquals(CtmRule.Method.OVERLAY_FIXED, CtmRule.Method.parse("OVERLAY_FIXED"));
        assertEquals(CtmRule.Method.RANDOM, CtmRule.Method.parse("Random"));
        assertEquals(CtmRule.Method.REPEAT, CtmRule.Method.parse("REPEAT"));
        assertEquals(CtmRule.Method.FIXED, CtmRule.Method.parse("Fixed"));
        assertEquals(CtmRule.Method.HORIZONTAL, CtmRule.Method.parse("HORIZONTAL"));
        assertEquals(CtmRule.Method.VERTICAL, CtmRule.Method.parse("Vertical"));
        assertEquals(CtmRule.Method.HORIZONTAL_VERTICAL,
                CtmRule.Method.parse("Horizontal+Vertical"));
        assertEquals(CtmRule.Method.HORIZONTAL_VERTICAL,
                CtmRule.Method.parse("HORIZONTAL_VERTICAL"));
        assertEquals(CtmRule.Method.HORIZONTAL_VERTICAL,
                CtmRule.Method.parse("vertical+horizontal"));
        assertEquals(CtmRule.Method.TOP, CtmRule.Method.parse("Top"));
        assertEquals(CtmRule.Method.ALL, CtmRule.Method.parse("ALL"));
        assertEquals(CtmRule.Method.SIDES, CtmRule.Method.parse("sIdEs"));
    }

    @Test
    void asciiWhitespacePadsStillTrim() {
        assertEquals(CtmRule.Method.CTM, CtmRule.Method.parse("  ctm  "));
        assertEquals(CtmRule.Method.RANDOM, CtmRule.Method.parse("\trandom\r\n"));
        assertEquals(CtmRule.Method.SIDES, CtmRule.Method.parse("\u000Bsides\f"));
    }

    @Test
    void absentAndBlankRefuse() {
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse(null));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse(""));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("   "));
    }

    @Test
    void nonAsciiSpellingsStillRefuse() {
        // The long s and dotless i fold under equalsIgnoreCase, and
        // the dotted capital I lower-cases to a two-char sequence;
        // none of them is the ASCII keyword.
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("\u017Fides"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("s\u0131des"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("f\u0130xed"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("vert\u0131cal"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("ct\u212A"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("\u001Cctm"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("\u2003ctm"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("ctm\u2003"));
    }

    @Test
    void nearMissesStillRefuse() {
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("ct"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("ctmx"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("overlay-ctm"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("horizontal vertical"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("vertical_horizontal"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("compact0"));
        assertEquals(CtmRule.Method.UNKNOWN, CtmRule.Method.parse("banana"));
    }

    @Test
    void ruleParseWiringIsUnchanged() {
        assertEquals(CtmRule.Method.OVERLAY_RANDOM,
                CtmRule.parse(McPatcherProperties.parse(
                        "method=Overlay_Random\ntiles=0\n"),
                        "test.properties").method());
    }
}
