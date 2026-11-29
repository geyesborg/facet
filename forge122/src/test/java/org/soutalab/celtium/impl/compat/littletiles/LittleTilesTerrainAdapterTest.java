package org.soutalab.celtium.impl.compat.littletiles;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The form A adapter's observability contract (COMPAT-LT-PATH-DISCRIM-2026-11-30).
 * The discriminator leg (COMPAT-LT-DISCRIM-VERDICTS-2026-11-30) ran two full runs
 * with {@code -Dceltium.debug.ltCacheProbe=1} and got zero probe lines, for two
 * independent reasons pinned here: the probe flag was read with
 * {@code Boolean.getBoolean}, which parses the leg's {@code =1} as false; and the
 * CACHE line only existed at the poll seat, which a build-once run never reaches.
 * The third pin is the census wiring: the adapter's counters must ride the terrain
 * driver's census line (the validation fixture's renderer-debug seat) with no
 * probe flag involved, and must leave that line byte-identical without the mod.
 */
class LittleTilesTerrainAdapterTest {

    @Test
    void probeParseAcceptsOnlyOneAndTrue() {
        // The leg's arming form is "=1": it must arm. This is the exact value the
        // old Boolean.getBoolean read as false for two whole runs.
        assertTrue(LittleTilesTerrainAdapter.parseProbe("1"));
        assertTrue(LittleTilesTerrainAdapter.parseProbe("true"));
        assertTrue(LittleTilesTerrainAdapter.parseProbe("TRUE"));
        assertFalse(LittleTilesTerrainAdapter.parseProbe("0"));
        assertFalse(LittleTilesTerrainAdapter.parseProbe("false"));
        assertFalse(LittleTilesTerrainAdapter.parseProbe("yes"));
        assertFalse(LittleTilesTerrainAdapter.parseProbe(""));
        assertFalse(LittleTilesTerrainAdapter.parseProbe(null));
    }

    @Test
    void probeFlagIsReadThroughTheParser() throws Exception {
        String adapter = readMainSource(
                "org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java");
        assertTrue(adapter.contains("parseProbe(System.getProperty(PROBE_PROPERTY))"),
                "the probe flag is read through the arming parser");
        assertFalse(adapter.contains("Boolean.getBoolean("),
                "Boolean.getBoolean reads the leg's =1 as false and must not return");
    }

    @Test
    void cacheLineHasAFirstConsumptionSeat() throws Exception {
        // The registered discriminator reading ("a filled cache was consumed",
        // CELTIUM_LT_CACHE with len > 0 and verts > 0) must be reachable on a
        // build-once run: one print seat at first consumption in appendTo, in
        // addition to the poll seat's identity-change print.
        String adapter = readMainSource(
                "org/soutalab/celtium/impl/compat/littletiles/LittleTilesTerrainAdapter.java");
        assertTrue(adapter.contains("cacheReported[layer]"),
                "the first-consumption report is tracked per tile entity and layer");
        assertEquals(2, countOccurrences(adapter, "CELTIUM_LT_CACHE te="),
                "two CACHE print seats: first consumption and poll-side identity change");
    }

    @Test
    void censusStartsAtZeroWithTheRegisteredKeys() {
        LittleTilesTerrainAdapter adapter = new LittleTilesTerrainAdapter();
        assertEquals("ltTracked=0 ltQuads=0 ltSpriteMisses=0", adapter.census());
    }

    @Test
    void censusFragmentIsEmptyWithoutLittleTiles() {
        // No LittleTiles in the test environment: the fragment must be empty so
        // the driver's census line stays byte-identical without the mod, and the
        // seat must stay defensive (a census must never break the line it rides).
        LittleTilesTerrainAdapter adapter = new LittleTilesTerrainAdapter();
        assertEquals("", adapter.censusFragment());
    }

    private static String readMainSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src/main/java", relative);
        if (Files.exists(moduleRelative)) {
            return Files.readString(moduleRelative);
        }
        return Files.readString(Path.of("forge122/src/main/java", relative));
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }
}
