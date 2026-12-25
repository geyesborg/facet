package org.soutalab.facet.shader.shaderpack.option;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The line split every shader source file goes through on
 * {@link OptionAnnotatedSource} construction uses one shared compiled
 * {@code \R} pattern instead of {@code String.split} recompiling it per
 * call. The ruling is unchanged: every Unicode line break splits, CRLF is
 * one break, and trailing empty lines are dropped exactly as
 * {@code String.split} dropped them (unlike a {@code -1} limit split).
 */
class OptionAnnotatedSourceLineBreakPatternContractTest {

    @Test
    void everyUnicodeLineBreakSplitsAndCrlfIsOneBreak() {
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\nb"));
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\r\nb"));
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\rb"));
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\u000bb"));
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\u000cb"));
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\u0085b"));
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\u2028b"));
        assertArrayEquals(new String[] {"a", "b"}, OptionAnnotatedSource.splitLines("a\u2029b"));
        // A tab or a Unicode space is not a line break.
        assertArrayEquals(new String[] {"a\tb\u2003c"}, OptionAnnotatedSource.splitLines("a\tb\u2003c"));
    }

    @Test
    void trailingEmptyLinesDropAndInnerEmptyLinesStay() {
        assertArrayEquals(new String[] {""}, OptionAnnotatedSource.splitLines(""));
        assertArrayEquals(new String[] {"a"}, OptionAnnotatedSource.splitLines("a"));
        assertArrayEquals(new String[] {"a"}, OptionAnnotatedSource.splitLines("a\n"));
        assertArrayEquals(new String[] {"a"}, OptionAnnotatedSource.splitLines("a\r\n"));
        assertArrayEquals(new String[] {"a"}, OptionAnnotatedSource.splitLines("a\n\n"));
        assertArrayEquals(new String[0], OptionAnnotatedSource.splitLines("\n"));
        assertArrayEquals(new String[] {"", "a"}, OptionAnnotatedSource.splitLines("\na"));
        assertArrayEquals(new String[] {"a", "", "b"}, OptionAnnotatedSource.splitLines("a\n\nb"));
        assertArrayEquals(new String[] {"a", "", "b"}, OptionAnnotatedSource.splitLines("a\r\n\rb"));
    }

    @Test
    void sharedPatternIsStableAcrossConstructions() {
        final String source = "#define FEATURE // [true false]\r\nconst bool shadowHardwareFiltering = true;\r\n";
        for (int i = 0; i < 3; i++) {
            assertArrayEquals(
                new String[] {"#define FEATURE // [true false]", "const bool shadowHardwareFiltering = true;"},
                OptionAnnotatedSource.splitLines(source));
            // Construction still discovers the same options through the split.
            assertTrue(new OptionAnnotatedSource(source)
                .getOptionSet(
                    org.soutalab.facet.shader.shaderpack.include.AbsolutePackPath
                        .fromAbsolutePath("/line-break-pattern-test"),
                    java.util.Set.of("FEATURE"))
                .getBooleanOptions().containsKey("FEATURE"));
        }
    }
}
