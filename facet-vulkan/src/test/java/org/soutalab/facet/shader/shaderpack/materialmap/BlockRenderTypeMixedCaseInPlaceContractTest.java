package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Mixed-case {@code layer.<type>} names compare in place instead of
 * through a lower-cased copy. No render-type name contains k, so the
 * Kelvin sign (the one non-ASCII character that lower-cases to an
 * ASCII letter) can never land as one, and long-s, dotted-I and
 * fullwidth lookalikes miss exactly as the lower-cased switch ruled
 * them.
 */
class BlockRenderTypeMixedCaseInPlaceContractTest {

    /** The previous recognition: ASCII trim, then a lower-cased switch. */
    private static Optional<BlockRenderType> oracle(String name) {
        if (name == null) {
            return Optional.empty();
        }
        int start = 0;
        int end = name.length();
        while (start < end && isAsciiWhitespace(name.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(name.charAt(end - 1))) {
            end--;
        }
        return switch (name.substring(start, end).toLowerCase(Locale.ROOT)) {
            case "solid" -> Optional.of(BlockRenderType.SOLID);
            case "cutout" -> Optional.of(BlockRenderType.CUTOUT);
            case "cutout_mipped" -> Optional.of(BlockRenderType.CUTOUT_MIPPED);
            case "translucent" -> Optional.of(BlockRenderType.TRANSLUCENT);
            default -> Optional.empty();
        };
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r'
                || c == '\u000b' || c == '\f';
    }

    @Test
    void mixedCaseSpellingsMeanTheRenderType() {
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString("SoLiD"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT),
                BlockRenderType.fromString("cUtOuT"));
        assertEquals(Optional.of(BlockRenderType.CUTOUT_MIPPED),
                BlockRenderType.fromString("Cutout_MIPPED"));
        assertEquals(Optional.of(BlockRenderType.TRANSLUCENT),
                BlockRenderType.fromString("tRaNsLuCeNt"));
        assertEquals(Optional.of(BlockRenderType.SOLID),
                BlockRenderType.fromString(" SoLiD "));
    }

    @Test
    void unicodeLookalikesStillMiss() {
        assertEquals(Optional.empty(), BlockRenderType.fromString("\u017folid"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("SOL\u0130D"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("\uff33olid"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("solid\u212a"));
        assertEquals(Optional.empty(), BlockRenderType.fromString("cutout\u212a"));
    }

    @Test
    void matchesTheLowerCasedOracle() {
        String[] names = {"solid", "cutout", "cutout_mipped", "translucent"};
        for (String name : names) {
            for (int mask = 0; mask < (1 << name.length()); mask += 7) {
                StringBuilder variant = new StringBuilder(name.length());
                for (int i = 0; i < name.length(); i++) {
                    char c = name.charAt(i);
                    variant.append((mask & (1 << i)) != 0
                            ? Character.toUpperCase(c) : c);
                }
                String input = variant.toString();
                assertEquals(oracle(input), BlockRenderType.fromString(input), input);
                assertEquals(oracle(" " + input + "\t"),
                        BlockRenderType.fromString(" " + input + "\t"), input);
            }
        }
        String[] garbage = {"", " ", "solidx", "xsolid", "cutout-mipped",
                "cutout mipped", "translucen", "translucentt", "\u2003solid",
                "\u001csolid", "soli", "cutou", "opaque", "SOLID2"};
        for (String input : garbage) {
            assertEquals(oracle(input), BlockRenderType.fromString(input), input);
        }
        assertEquals(oracle(null), BlockRenderType.fromString(null));
    }
}
