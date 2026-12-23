package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Leading zeros in a CEM numbered-variant suffix: the variant test is on
 * the suffix value (2 or more), so {@code wolf01}/{@code wolf001} (value 1)
 * are not variant grammar and load under their exact stem like the pinned
 * {@code wolf1}, while {@code wolf02}/{@code wolf010} (values 2 and 10)
 * stay recorded as never-selected variants. The old multi-digit test was
 * "any nonzero digit", which seated value-1 spellings with leading zeros
 * as variants of a base they do not belong to.
 */
class CemLeadingZeroVariantSuffixContractTest {

    private static final String JEM = "{ \"models\": [ { \"part\": \"head\", \"id\": \"h\" } ] }";

    private static CemPackScanner.Result scan(String... modelNames) {
        Map<String, byte[]> files = new TreeMap<>();
        for (String name : modelNames) {
            files.put(CemPackScanner.CEM_PREFIX + name + CemPackScanner.JEM_SUFFIX,
                    JEM.getBytes(StandardCharsets.UTF_8));
        }
        return CemPackScanner.scan(PackResourceSource.ofMap(files));
    }

    @Test
    void leadingZeroValueOneSuffixLoadsUnderExactStem() {
        CemPackScanner.Result result = scan("wolf01", "wolf001", "wolf0001");
        assertEquals(List.of("wolf0001", "wolf001", "wolf01"),
                List.copyOf(result.programs().keySet()));
        assertTrue(result.skipped().isEmpty());
    }

    @Test
    void leadingZeroValueZeroSuffixLoadsUnderExactStem() {
        CemPackScanner.Result result = scan("wolf00", "wolf000");
        assertEquals(2, result.programs().size());
        assertTrue(result.skipped().isEmpty());
    }

    @Test
    void leadingZeroVariantValuesStayRecordedSkipped() {
        CemPackScanner.Result result = scan("wolf02", "wolf010", "wolf0002");
        assertTrue(result.programs().isEmpty());
        assertEquals(3, result.skipped().size());
    }

    @Test
    void plainSuffixesUnchanged() {
        CemPackScanner.Result result = scan("wolf0", "wolf1", "wolf2", "wolf10");
        assertEquals(List.of("wolf0", "wolf1"), List.copyOf(result.programs().keySet()));
        assertEquals(2, result.skipped().size());
    }
}
