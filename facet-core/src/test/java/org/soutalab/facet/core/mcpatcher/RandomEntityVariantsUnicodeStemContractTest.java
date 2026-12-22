package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract tests for the Random Entities spec separator: the dotted
 * form ({@code cow2.2.png}) applies only when the stem ends in an
 * ASCII digit. A stem ending in a Unicode decimal or fullwidth digit
 * is letter-ending for the spec spelling, so its variants probe the
 * plain form ({@code <stem>2.png}), not {@code <stem>.2.png}.
 */
class RandomEntityVariantsUnicodeStemContractTest {

    private static List<String> enumerate(String base, Set<String> existing) {
        return RandomEntityVariants.enumerate(base, existing::contains);
    }

    @Test
    void unicodeDigitStemProbesPlainSeparator() {
        // Arabic-Indic digit two and fullwidth digit two.
        assertEquals(
                List.of("mob/cow\u0662.png", "mob/cow\u06622.png", "mob/cow\u06623.png"),
                enumerate("mob/cow\u0662.png",
                        Set.of("mob/cow\u0662.png", "mob/cow\u06622.png", "mob/cow\u06623.png",
                                "mob/cow\u0662.2.png")));
        assertEquals(
                List.of("mob/cow\uff12.png", "mob/cow\uff122.png"),
                enumerate("mob/cow\uff12.png",
                        Set.of("mob/cow\uff12.png", "mob/cow\uff122.png", "mob/cow\uff12.2.png")));
    }

    @Test
    void asciiDigitAndLetterStemsUnchanged() {
        assertEquals(
                List.of("mob/cow2.png", "mob/cow2.2.png", "mob/cow2.3.png"),
                enumerate("mob/cow2.png",
                        Set.of("mob/cow2.png", "mob/cow2.2.png", "mob/cow2.3.png")));
        assertEquals(
                List.of("mob/cow.png", "mob/cow2.png", "mob/cow3.png"),
                enumerate("mob/cow.png",
                        Set.of("mob/cow.png", "mob/cow2.png", "mob/cow3.png")));
    }

    @Test
    void legacyUnderscoreFallbackUnchanged() {
        assertEquals(
                List.of("mob/cow\u0662.png", "mob/cow\u0662_2.png"),
                enumerate("mob/cow\u0662.png",
                        Set.of("mob/cow\u0662.png", "mob/cow\u0662_2.png")));
        assertEquals(
                List.of("mob/cow.png", "mob/cow_2.png"),
                enumerate("mob/cow.png", Set.of("mob/cow.png", "mob/cow_2.png")));
    }
}
