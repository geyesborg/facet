package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Unicode-digit CEM variant suffix: the numbered-variant scan used
 * {@code Character.isDigit}, which accepts Unicode decimal/fullwidth
 * digits, and every such digit passes the single-char {@code >= '2'}
 * test, so {@code wolf} plus a fullwidth 1 (or Arabic-Indic 0/2) was
 * recorded as a never-selected numbered variant even though the
 * variant grammar writes ASCII digits, suffix 0/1 is not variant
 * grammar, and the model stem stays exact. The suffix scan now
 * requires ASCII digits, so a Unicode-digit stem loads under its own
 * exact name; canonical variants are unchanged.
 */
class CemUnicodeDigitVariantSuffixContractTest {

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
    void unicodeDigitSuffixLoadsUnderItsExactStem() {
        // wolf + Arabic-Indic 2, wolf + fullwidth 1, wolf + Arabic-Indic 0
        CemPackScanner.Result result = scan("wolf\u0662", "wolf\uFF11", "wolf\u0660");
        assertEquals(3, result.programs().size());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }

    @Test
    void mixedAsciiAndUnicodeSuffixLoadsUnderItsExactStem() {
        // wolf1 + Arabic-Indic 2, wolf + Arabic-Indic 2 + ASCII 2
        CemPackScanner.Result result = scan("wolf1\u0662", "wolf\u06622");
        assertEquals(2, result.programs().size());
        assertTrue(result.skipped().isEmpty(), result.skipped().toString());
    }

    @Test
    void canonicalVariantSuffixZeroOneAndPlainNamesUnchanged() {
        CemPackScanner.Result result = scan("wolf", "wolf2", "wolf0", "wolf1", "zombie_villager10");
        assertEquals(List.of("wolf", "wolf0", "wolf1"),
                List.copyOf(result.programs().keySet()).stream().sorted().toList());
        assertEquals(2, result.skipped().size());
        assertTrue(result.skipped().stream()
                .anyMatch(s -> s.reason().contains("'wolf2' of 'wolf'")));
    }
}
