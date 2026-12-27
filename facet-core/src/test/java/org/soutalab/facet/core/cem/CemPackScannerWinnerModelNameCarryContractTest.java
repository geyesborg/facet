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
 * Perf seat 418 under #1822: the scanner already substringed each
 * candidate's model name out of its path to key the best-spelling
 * table, then substringed the same name out of every winner's path
 * again. The candidate now carries the name into the winner pass.
 * Rulings pinned: winners still run in sorted-path order (program
 * and skipped order), the canonical spelling still wins a both-ship
 * twin, and variant/subfolder skips still name the carried model.
 */
class CemPackScannerWinnerModelNameCarryContractTest {

    private static final String JEM = "{ \"models\": [ { \"part\": \"head\", \"id\": \"h\" } ] }";

    private static CemPackScanner.Result scanPaths(String... paths) {
        Map<String, byte[]> files = new TreeMap<>();
        for (String path : paths) {
            files.put(path, JEM.getBytes(StandardCharsets.UTF_8));
        }
        return CemPackScanner.scan(PackResourceSource.ofMap(files));
    }

    @Test
    void winnersRunInSortedPathOrderWithCarriedNames() {
        CemPackScanner.Result result = scanPaths(
                CemPackScanner.CEM_PREFIX + "wolf.jem",
                CemPackScanner.CEM_PREFIX + "cow.jem",
                CemPackScanner.CEM_PREFIX + "armor_stand.jem");
        assertEquals(List.of("armor_stand", "cow", "wolf"),
                List.copyOf(result.programs().keySet()));
        assertTrue(result.skipped().isEmpty());
    }

    @Test
    void canonicalSpellingStillWinsBothShipTwin() {
        CemPackScanner.Result result = scanPaths(
                "ASSETS/minecraft/OPTIFINE/CEM/cow.JEM",
                CemPackScanner.CEM_PREFIX + "cow.jem");
        assertEquals(List.of("cow"), List.copyOf(result.programs().keySet()));
        assertTrue(result.skipped().isEmpty());
    }

    @Test
    void variantAndSubfolderSkipsNameTheCarriedModel() {
        CemPackScanner.Result result = scanPaths(
                CemPackScanner.CEM_PREFIX + "wolf2.jem",
                CemPackScanner.CEM_PREFIX + "sub/cow.jem",
                CemPackScanner.CEM_PREFIX + "pig.jem");
        assertEquals(List.of("pig"), List.copyOf(result.programs().keySet()));
        assertEquals(2, result.skipped().size());
        assertTrue(result.skipped().get(0).path().endsWith("sub/cow.jem"),
                result.skipped().toString());
        assertTrue(result.skipped().get(1).reason().contains("'wolf2' of 'wolf'"),
                result.skipped().get(1).reason());
    }
}
