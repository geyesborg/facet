/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code scanIdentifier} finds identifier tokens in place instead of
 * running the {@code \b[A-Za-z_]\w*\b} regex matcher over every
 * candidate expression and line. The rulings pinned here are exactly
 * that pattern's, combining-mark boundaries included.
 */
class FragmentRegisterPressureIdentifierScanContractTest {

    private static List<String> tokens(String text) {
        List<String> found = new ArrayList<>();
        int[] span = new int[2];
        int from = 0;
        int next;
        while ((next = FragmentRegisterPressurePass.scanIdentifier(text, from, span)) >= 0) {
            from = next;
            found.add(text.substring(span[0], span[1]));
        }
        return found;
    }

    @Test
    void plainTokensInOrder() {
        assertEquals(List.of("vec4", "color", "rgb", "lightingFactor", "ambientTerm"),
                tokens("vec4(color.rgb * lightingFactor + ambientTerm, 1.0)"));
        assertEquals(List.of("_x1", "Z9"), tokens("  _x1 + Z9;"));
        assertEquals(List.of(), tokens("1.0 + 2.5 * 42"));
        assertEquals(List.of(), tokens(""));
    }

    @Test
    void gluedRunsDoNotYieldShorterTokens() {
        // A digit glued before a run refuses the whole run.
        assertEquals(List.of("ok"), tokens("1abc ok"));
        assertEquals(List.of(), tokens("9_lives"));
    }

    @Test
    void nonSpacingMarksJoinTheirBase() {
        // A mark on a letter/digit base removes the boundary on that side.
        assertEquals(List.of(), tokens("e\u0301foo"));
        assertEquals(List.of(), tokens("foo\u0301"));
        assertEquals(List.of("bar"), tokens("foo\u0301 bar"));
        // A mark on a space or underscore, or a run ending in an
        // underscore before a mark, keeps the boundary.
        assertEquals(List.of("foo"), tokens(" \u0301foo"));
        assertEquals(List.of("_", "foo"), tokens("_\u0301foo"));
        assertEquals(List.of("foo_"), tokens("foo_\u0301"));
        assertEquals(List.of("_"), tokens("_\u0301"));
        // A non-ASCII letter is a boundary neighbour for the ASCII \b.
        assertEquals(List.of("foo"), tokens("\u00e9foo"));
    }
}
