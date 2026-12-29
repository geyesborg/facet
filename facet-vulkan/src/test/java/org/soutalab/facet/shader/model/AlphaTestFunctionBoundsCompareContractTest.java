package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Padded and mixed-case alpha-test function spellings resolve by
 * comparing the ASCII-trimmed bounds in place instead of through a
 * trimmed substring copy upper-cased into a second copy. The ruling
 * is the old pipeline's: ASCII trim, any case, {@code gl_always}
 * means ALWAYS, and Unicode lookalikes miss -- no function name
 * contains k, the one ASCII letter a non-ASCII character (the
 * Kelvin sign) lower-cases to, so the upper-casing never landed a
 * spelling the ASCII compare refuses.
 */
class AlphaTestFunctionBoundsCompareContractTest {

    /** The previous pipeline: strip, ASCII-upper, exact switch. */
    private static Optional<AlphaTestFunction> oracle(String name) {
        String trimmed = AlphaTestFunction.asciiStrip(name);
        StringBuilder builder = null;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c >= 'a' && c <= 'z') {
                if (builder == null) {
                    builder = new StringBuilder(trimmed.length());
                    builder.append(trimmed, 0, i);
                }
                builder.append((char) (c - ('a' - 'A')));
            } else if (builder != null) {
                builder.append(c);
            }
        }
        String upper = builder == null ? trimmed : builder.toString();
        return switch (upper) {
            case "NEVER" -> Optional.of(AlphaTestFunction.NEVER);
            case "LESS" -> Optional.of(AlphaTestFunction.LESS);
            case "EQUAL" -> Optional.of(AlphaTestFunction.EQUAL);
            case "LEQUAL" -> Optional.of(AlphaTestFunction.LEQUAL);
            case "GREATER" -> Optional.of(AlphaTestFunction.GREATER);
            case "NOTEQUAL" -> Optional.of(AlphaTestFunction.NOTEQUAL);
            case "GEQUAL" -> Optional.of(AlphaTestFunction.GEQUAL);
            case "ALWAYS", "GL_ALWAYS" ->
                    Optional.of(AlphaTestFunction.ALWAYS);
            default -> Optional.empty();
        };
    }

    @Test
    void mixedCaseAndPaddedSpellingsMeanTheFunction() {
        assertEquals(Optional.of(AlphaTestFunction.NEVER),
                AlphaTestFunction.fromString("Never"));
        assertEquals(Optional.of(AlphaTestFunction.LESS),
                AlphaTestFunction.fromString(" Less\t"));
        assertEquals(Optional.of(AlphaTestFunction.EQUAL),
                AlphaTestFunction.fromString("eQuAl"));
        assertEquals(Optional.of(AlphaTestFunction.LEQUAL),
                AlphaTestFunction.fromString("\r\nLequal "));
        assertEquals(Optional.of(AlphaTestFunction.GREATER),
                AlphaTestFunction.fromString("Greater"));
        assertEquals(Optional.of(AlphaTestFunction.NOTEQUAL),
                AlphaTestFunction.fromString("NotEqual"));
        assertEquals(Optional.of(AlphaTestFunction.GEQUAL),
                AlphaTestFunction.fromString("Gequal"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS),
                AlphaTestFunction.fromString("Always"));
        assertEquals(Optional.of(AlphaTestFunction.ALWAYS),
                AlphaTestFunction.fromString(" Gl_Always "));
    }

    @Test
    void garbageAndLookalikesStillMiss() {
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("lessx"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("gl-always"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("gl always"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("\u017fess"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("le\u017fs"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("\u2003less"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("less\u001c"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("\u0001less"));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString(""));
        assertEquals(Optional.empty(), AlphaTestFunction.fromString("   "));
    }

    @Test
    void boundsCompareRulesOnlyTheSpan() {
        assertTrue(AlphaTestFunction.asciiEqualsIgnoreCase(
                "xxLessyy", 2, 6, "less"));
        assertTrue(AlphaTestFunction.asciiEqualsIgnoreCase(
                "GL_ALWAYS", 0, 9, "gl_always"));
        assertFalse(AlphaTestFunction.asciiEqualsIgnoreCase(
                "xxLessyy", 2, 7, "less"));
        assertFalse(AlphaTestFunction.asciiEqualsIgnoreCase(
                "xxLes\u017fyy", 2, 6, "less"));
        assertFalse(AlphaTestFunction.asciiEqualsIgnoreCase(
                "less", 0, 0, "less"));
    }

    @Test
    void matchesTheStripUpperSwitchOracle() {
        String[] names = {"never", "less", "equal", "lequal", "greater",
                "notequal", "gequal", "always", "gl_always"};
        for (String name : names) {
            for (int mask = 0; mask < (1 << name.length()); mask += 7) {
                StringBuilder variant = new StringBuilder(name.length());
                for (int i = 0; i < name.length(); i++) {
                    char c = name.charAt(i);
                    variant.append((mask & (1 << i)) != 0
                            ? Character.toUpperCase(c) : c);
                }
                for (String spelling : new String[] {
                        variant.toString(),
                        " " + variant + "\t",
                        variant + "x",
                        "x" + variant}) {
                    assertEquals(oracle(spelling),
                            AlphaTestFunction.fromString(spelling), spelling);
                }
            }
        }
        String[] garbage = {"", " ", "lessx", "xless", "gl-always",
                "gl always", "alway", "alwaysx", "\u017fess", "le\u017fs",
                "\u2003less", "less\u001c", "\u0001less", "never2", "notequa"};
        for (String spelling : garbage) {
            assertEquals(oracle(spelling),
                    AlphaTestFunction.fromString(spelling), spelling);
        }
    }
}
