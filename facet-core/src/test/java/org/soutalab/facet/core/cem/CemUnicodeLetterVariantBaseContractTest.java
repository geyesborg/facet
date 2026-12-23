package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Unicode-letter CEM variant base: the numbered-variant scan required
 * {@code Character.isLetter} before the ASCII-digit suffix, which also
 * accepts Unicode letters, so a stem ending in one ({@code wol\u017f2},
 * {@code wolf\u00e93}) was recorded as a never-selected numbered variant of
 * a base no entity kind can be named. The variant grammar writes an
 * ASCII-letter base (the suffix scan already requires ASCII digits),
 * so such a stem loads under its exact name like an underscore-ending
 * stem ({@code wolf_2}) already does; canonical variants, including an
 * uppercase ASCII base, are unchanged.
 */
class CemUnicodeLetterVariantBaseContractTest {

    private static final String JEM = "{ \"models\": [ { \"part\": \"head\", \"id\": \"h\" } ] }";

    private static CemPackScanner.Result scan(String... modelNames) {
        Map<String, byte[]> files = new java.util.TreeMap<>();
        for (String name : modelNames) {
            files.put(CemPackScanner.CEM_PREFIX + name + CemPackScanner.JEM_SUFFIX,
                    JEM.getBytes(StandardCharsets.UTF_8));
        }
        return CemPackScanner.scan(PackResourceSource.ofMap(files));
    }

    @Test
    void unicodeLetterBaseLoadsUnderItsExactStem() {
        // wol + long-s + 2, wolf + e-acute + 3, zombie_villager + e-acute + 10
        CemPackScanner.Result result = scan("wol\u017f2", "wolf\u00e93", "zombie_villager\u00e910");
        assertEquals(3, result.programs().size());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }

    @Test
    void canonicalAndUppercaseAsciiVariantsUnchanged() {
        CemPackScanner.Result result = scan("wolf", "wolf2", "Wolf2", "zombie_villager10");
        assertEquals(List.of("wolf"), List.copyOf(result.programs().keySet()));
        assertEquals(3, result.skipped().size());
        assertTrue(result.skipped().stream()
                .anyMatch(s -> s.reason().contains("'wolf2' of 'wolf'")));
        assertTrue(result.skipped().stream()
                .anyMatch(s -> s.reason().contains("'Wolf2' of 'Wolf'")));
    }

    @Test
    void underscoreSuffixZeroOneAndPlainNamesUnchanged() {
        CemPackScanner.Result result = scan("wolf_2", "wolf0", "wolf1", "armor_stand");
        assertEquals(4, result.programs().size());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }
}
