package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

/**
 * Numbered CEM variants (round 23 F59 record-half): era packs ship
 * {@code wolf2.jem} beside {@code wolf.jem} for per-entity selection, but
 * program lookup is base-name only, so the variant was stored under its
 * own key and silently never selected. The scanner now records it in
 * {@code skipped()} naming base and variant until a per-entity variant
 * seat exists; selecting variants stays a separate, Souta-staged seat.
 */
class CemNumberedVariantContractTest {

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
    void variantBesideBaseIsRecordedSkippedAndBaseStillLoads() {
        CemPackScanner.Result result = scan("wolf", "wolf2");
        assertEquals(List.of("wolf"), List.copyOf(result.programs().keySet()));
        assertEquals(1, result.skipped().size());
        assertTrue(result.skipped().get(0).path().endsWith("wolf2.jem"));
        assertTrue(result.skipped().get(0).reason().contains("'wolf2' of 'wolf'"),
                result.skipped().get(0).reason());
    }

    @Test
    void variantWithoutBaseIsStillRecordedSkipped() {
        CemPackScanner.Result result = scan("cow3");
        assertTrue(result.programs().isEmpty());
        assertEquals(1, result.skipped().size());
        assertTrue(result.skipped().get(0).reason().contains("'cow3' of 'cow'"),
                result.skipped().get(0).reason());
    }

    @Test
    void multiDigitAndUnderscoreBaseVariantsAreRecorded() {
        CemPackScanner.Result result = scan("zombie_villager10", "wolf02");
        assertTrue(result.programs().isEmpty());
        assertEquals(2, result.skipped().size());
    }

    @Test
    void suffixZeroAndOneAreNotVariantGrammar() {
        CemPackScanner.Result result = scan("wolf0", "wolf1");
        assertEquals(2, result.programs().size());
        assertTrue(result.skipped().isEmpty());
    }

    @Test
    void plainModelNamesLoadUnchanged() {
        CemPackScanner.Result result = scan("wolf", "armor_stand");
        assertEquals(2, result.programs().size());
        assertTrue(result.skipped().isEmpty());
    }
}
