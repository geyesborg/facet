package org.soutalab.facet.forge.terrain;

import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The shared section cache's wiring (redesign PR-2) at the source level: the probe
 * gate, the capture call site, the completion-release, and every invalidation funnel
 * the design rests on. The cache's own behaviour is covered by
 * {@link RawSectionCacheContractTest}; the world-reading seats need a live world, so
 * - like the PR-1 residency pin - this test pins that the seats exist and stay
 * connected, and that the entry points are inert while the probe is off.
 */
class FacetTerrainDriverSharedCacheTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void probeIsOffByDefaultAndReadOnceAtClassLoad() throws Exception {
        Field probe = FacetTerrainDriver.class.getDeclaredField("SHARED_SECTION_CACHE");
        assertTrue(Modifier.isStatic(probe.getModifiers()) && Modifier.isFinal(probe.getModifiers()),
                "the probe is a launch argument read once, like the residency probe");
        // The test JVM does not set the probe; if a run ever sets it, skip instead of
        // asserting the wrong contract.
        assumeFalse(FacetTerrainDriver.SHARED_SECTION_CACHE, "probe on: off-default does not apply");
        assertFalse(FacetTerrainDriver.SHARED_SECTION_CACHE);
    }

    @Test
    void neighbourhoodCarriesTheHeldArrays() throws Exception {
        Field slices = RawSectionNeighborhood.class.getDeclaredField("heldSlices");
        assertEquals(ClonedSectionSlice[].class, slices.getType());
        Field columns = RawSectionNeighborhood.class.getDeclaredField("heldColumns");
        assertEquals(ClonedColumnSlice[].class, columns.getType());
        RawSectionNeighborhood raw = new RawSectionNeighborhood();
        // A fresh (uncached-path) neighbourhood holds nothing: the driver's release
        // seat keys off this, so the uncached path must never allocate the arrays.
        assertNull(slices.get(raw), "held arrays start null on the uncached path");
        assertNull(columns.get(raw));
    }

    @Test
    void driverWiringIsPinnedAtTheSource() throws Exception {
        String driver = readMainSource(
                "org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        assertTrue(driver.contains("probeBool(\"facet.terrain.sharedSectionCache\")"),
                "the driver reads the shared-cache probe");
        assertTrue(driver.contains("SHARED_SECTION_CACHE ? sharedRawCache : null"),
                "scheduleBuilds passes the cache only while the probe is on");
        assertTrue(driver.contains("sharedRawCache.releaseAll(capturedRaw)"),
                "build completion returns the neighbourhood's holds");
        assertTrue(driver.contains("sharedRawCache.clear()"),
                "a world switch drops the whole cache");
        // The invalidation funnels: block-area edits, the residency vanish seat, the
        // column load/unload bookkeeping, light promotion, and the sweep.
        assertTrue(driver.contains("sharedRawCache.invalidateSectionBox("),
                "block-area edits invalidate the edited box plus its light reach");
        assertTrue(driver.contains("sharedRawCache.invalidateNeighbourhoodOf("),
                "a light-fingerprint mismatch invalidates the swept footprint");
        assertTrue(driver.contains("sharedRawCache.invalidateColumn("),
                "column load / unload / notification seats invalidate the column");
        assertTrue(driver.contains("sharedRawCache.invalidateSection("),
                "the vanish funnel and light promotion invalidate the one section");
    }

    @Test
    void scannerWiringIsPinnedAtTheSource() throws Exception {
        String scanner = readMainSource(
                "org/soutalab/facet/forge/terrain/ForgeSectionScanner.java");
        assertTrue(scanner.contains("return captureRaw(null, raw, snapshot, world, table, fluids,"
                        + " sectionX, sectionY, sectionZ);"),
                "the historical entry point delegates with no cache");
        assertTrue(scanner.contains("captureNeighbourhoodCached(cache, raw, realWorld, table, epoch"),
                "the cached assembly exists on the cache form");
        assertTrue(scanner.contains("captureNeighbourhoodDirect(raw, realWorld, table"),
                "the uncached capture survives as its own body");
        assertTrue(scanner.contains("cache.releaseAll(raw);"),
                "a failed or throwing cached capture releases the holds it took");
        assertTrue(scanner.contains("cache.installSection(key, slice);"),
                "only a fully captured section is installed");
        assertTrue(scanner.contains("cache.installColumn(colKey, column);"),
                "columns install through the same discipline");
    }

    private static String readMainSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src/main/java", relative);
        if (Files.exists(moduleRelative)) {
            return Files.readString(moduleRelative);
        }
        return Files.readString(Path.of("forge122/src/main/java", relative));
    }
}
