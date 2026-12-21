package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Parentheses in {@code heights=} are only the negative-end spelling
 * ({@code (-64)-(-1)}); a parenthesised non-negative end is garbled and
 * refuses the list like any other unparseable token, instead of landing
 * as the plain non-negative form.
 */
class CtmParenthesisedHeightContractTest {

    @Test
    void parenthesisedNonNegativeSingleRefuses() {
        assertNull(CtmRule.parseHeights(List.of("(64)")));
        assertNull(CtmRule.parseHeights(List.of("(-0)")));
        assertNull(CtmRule.parseHeights(List.of("(+64)")));
    }

    @Test
    void parenthesisedNonNegativeRangeEndsRefuse() {
        assertNull(CtmRule.parseHeights(List.of("(64)-128")));
        assertNull(CtmRule.parseHeights(List.of("0-(64)")));
        assertNull(CtmRule.parseHeights(List.of("0-(-0)")));
        assertNull(CtmRule.parseHeights(List.of("0-16", "(32)-48")),
                "one garbled token refuses the whole list");
    }

    @Test
    void plainAndParenthesisedNegativeFormsUnchanged() {
        assertTrue(CtmRule.parseHeights(List.of("64")).get(0).contains(64));
        assertTrue(CtmRule.parseHeights(List.of("0-64")).get(0).contains(64));
        assertTrue(CtmRule.parseHeights(List.of("(-64)-(-1)")).get(0).contains(-64));
        assertTrue(CtmRule.parseHeights(List.of("(-64)-0")).get(0).contains(0));
        assertFalse(CtmRule.parseHeights(List.of("(-64)-(-1)")).get(0).contains(0));
    }

    @Test
    void refusedHeightsMatchNothing() throws IOException {
        CtmRule rule = CtmRule.parse(McPatcherProperties.parse(
                "method=fixed\ntiles=a\nheights=(64)\n"), "test");
        assertFalse(rule.heightMatches(64),
                "garbled heights= must not land as the plain 64 form");
    }
}
