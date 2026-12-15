package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source pins for the #1735 per-TE-class census probe gate: the census must
 * be enableable on its own (probe facet.debug.beClassCensus, default off)
 * without turning on the pass-split timings, and every census seat (main,
 * setTile, shadow) must read the same combined gate so one leg run cannot
 * silently miss a seat. The driver only runs inside the game, so the gate
 * wiring is a source shape, labelled as such.
 */
class BeClassCensusProbeGateContractTest {

    private static String driverSource() throws IOException {
        String relative = "org/soutalab/facet/forge/terrain/FacetTerrainDriver.java";
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relative),
                Paths.get("src/main/java").resolve(relative),
                Paths.get("../forge122/src/main/java").resolve(relative),
        };
        for (Path candidate : candidates) {
            if (Files.isRegularFile(candidate)) {
                return Files.readString(candidate).replace("\r\n", "\n");
            }
        }
        return Files.readString(candidates[0]);
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        int i = 0;
        while ((i = haystack.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    @Test
    void probeGateIsDefinedOnceAndDefaultsOff() throws IOException {
        String driver = driverSource();
        assertEquals(1, count(driver,
                "FacetDebugFlags.probeBool(\"facet.debug.beClassCensus\")"),
                "the beClassCensus probe is read exactly once, with no default-true arm");
        assertTrue(driver.contains("private static boolean beCensusEnabled()"),
                "the combined census gate exists");
        assertTrue(driver.contains("BE_CLASS_CENSUS_PROBE"),
                "the probe value is latched in a static final field");
    }

    @Test
    void everyCensusSeatReadsTheCombinedGate() throws IOException {
        String driver = driverSource();
        assertEquals(1, count(driver, "boolean beCensusOn = beCensusEnabled();"),
                "the main seat reads the combined gate");
        assertEquals(1, count(driver, "boolean censusOn = beCensusEnabled();"),
                "the shadow seat reads the combined gate");
        assertEquals(1, count(driver, "if (!beCensusEnabled()) {"),
                "the setTile seat reads the combined gate");
    }
}
