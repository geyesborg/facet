package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the FACET_LANE4_CENSUS promotion (q-facet-v041-0070): the Lane 4 diagnostics that
 * used to exist only on the F3 overlay must reach the log as one key=value line carrying
 * every field an acceptance leg reads (LEG-LANE4-HOLEFIX-ACCEPT-2026-12-04 section 5
 * reservation), on a startup + periodic cadence.
 */
class Lane4CensusContractTest {

    @Test
    void censusLineCarriesEveryDiagnosticsField() {
        String line = Lane4LodFrontend.censusLine(true, 1234L, 567,
                89L, 40L, 30L, 19L, 1000L, 25L, 120L, 31L, true, 7L);
        assertEquals("[Facet] FACET_LANE4_CENSUS enabled=true frames=1234 tiles=567"
                + " visibleTiles=89 visibleTilesL1=40 visibleTilesL2=30 visibleTilesL3=19"
                + " opaqueQuads=1000 translucentQuads=25 testedTiles=120"
                + " culledByFarPlane=31 boundLightmapIsReal=true uploadRefusals=7", line);
    }

    @Test
    void censusLineReadsZeroStateAsZeroNotAbsent() {
        String line = Lane4LodFrontend.censusLine(false, 0L, 0,
                0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, false, 0L);
        assertTrue(line.contains("enabled=false"), line);
        assertTrue(line.contains("visibleTilesL1=0"), line);
        assertTrue(line.contains("opaqueQuads=0"), line);
        assertTrue(line.contains("boundLightmapIsReal=false"), line);
        assertTrue(line.contains("uploadRefusals=0"), line);
    }

    @Test
    void fogLineCarriesRawAndEffectiveFog() {
        // Distance-128 play-report conditions: vanilla RD12 linear fog stretched by
        // LodFogCurve to start 1536 / end 2048 over a 2048 far end.
        String line = Lane4LodFrontend.fogLine(1, 144.0f, 192.0f, 1.0f,
                1, 1536.0f, 2048.0f, 1.0f, 2048.0f, 128, 12);
        assertEquals("[Facet] FACET_LOD_FOG rawMode=1 rawStart=144.0 rawEnd=192.0"
                + " rawDensity=1.0000 effMode=1 effStart=1536.0 effEnd=2048.0"
                + " effDensity=1.0000 farEnd=2048.0 lodChunks=128 rdChunks=12", line);
    }

    @Test
    void censusCadenceIsStartupPlusPeriodic() {
        assertTrue(Lane4LodFrontend.censusDue(1L), "first call prints the startup reading");
        assertFalse(Lane4LodFrontend.censusDue(2L));
        assertFalse(Lane4LodFrontend.censusDue(Lane4LodFrontend.CENSUS_INTERVAL_CALLS - 1L));
        assertTrue(Lane4LodFrontend.censusDue(Lane4LodFrontend.CENSUS_INTERVAL_CALLS));
        assertTrue(Lane4LodFrontend.censusDue(Lane4LodFrontend.CENSUS_INTERVAL_CALLS * 2L));
        assertFalse(Lane4LodFrontend.censusDue(Lane4LodFrontend.CENSUS_INTERVAL_CALLS * 2L + 1L));
    }
}
