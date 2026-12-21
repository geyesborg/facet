package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

/**
 * Parentheses in {@code heights.N=} are only the negative-end spelling
 * ({@code (-3)-64}); a parenthesised non-negative end is garbled and
 * refuses the entry like any other unparseable height, instead of
 * landing as the plain non-negative form.
 */
class MobParenthesisedHeightContractTest {

    private static MobRuleList.Entry entry(String heights) throws IOException {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1\nheights.1=" + heights + "\n"));
        return rules.entries().get(0);
    }

    @Test
    void parenthesisedNonNegativeSingleRefuses() throws IOException {
        assertTrue(entry("(64)").neverMatches());
        assertTrue(entry("(-0)").neverMatches());
        assertTrue(entry("(+64)").neverMatches());
        assertFalse(entry("(64)").matches(null, 64),
                "garbled heights.1= must not land as the plain 64 form");
    }

    @Test
    void parenthesisedNonNegativeRangeEndsRefuse() throws IOException {
        assertTrue(entry("(64)-128").neverMatches());
        assertTrue(entry("0-(64)").neverMatches());
        assertTrue(entry("0-(-0)").neverMatches());
        assertTrue(entry("0-16 (32)-48").neverMatches(),
                "one garbled token refuses the whole entry");
    }

    @Test
    void plainAndParenthesisedNegativeFormsUnchanged() throws IOException {
        assertTrue(entry("64").matches(null, 64));
        assertTrue(entry("0-64").matches(null, 64));
        assertTrue(entry("(-64)-(-1)").matches(null, -64));
        assertTrue(entry("(-64)-0").matches(null, 0));
        assertFalse(entry("(-64)-(-1)").matches(null, 0));
    }

    @Test
    void legacyHeightBoundsUnchanged() throws IOException {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1\nminHeight.1=-64\nmaxHeight.1=64\n"));
        assertTrue(rules.entries().get(0).matches(null, 64));
        assertFalse(rules.entries().get(0).neverMatches());
    }
}
