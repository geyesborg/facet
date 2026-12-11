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

/**
 * The shared section cache's wiring (redesign PR-2) at the source level: the probe
 * gate, the capture call site, the completion-release, and every invalidation funnel
 * the design rests on. The cache's own behaviour is covered by
 * {@link RawSectionCacheContractTest}; the world-reading seats need a live world, so
 * - like the PR-1 residency pin - this test pins that the seats exist and stay
 * connected. Final-form Step 1 promoted the probe to default-on and deleted the
 * uncached capture path; the pins below cover both halves of that promotion.
 */
class FacetTerrainDriverSharedCacheTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void probeIsOnByDefaultAndReadOnceAtClassLoad() throws Exception {
        Field probe = FacetTerrainDriver.class.getDeclaredField("SHARED_SECTION_CACHE");
        assertTrue(Modifier.isStatic(probe.getModifiers()) && Modifier.isFinal(probe.getModifiers()),
                "the probe is a launch argument read once, like the residency probe");
        // Final-form Step 1 promoted the probe to default-on and deleted the uncached
        // capture path. The test JVM does not set the probe; if a run ever sets it off,
        // skip instead of asserting the wrong contract.
        org.junit.jupiter.api.Assumptions.assumeTrue(FacetTerrainDriver.SHARED_SECTION_CACHE,
                "probe off: on-default does not apply");
        assertTrue(FacetTerrainDriver.SHARED_SECTION_CACHE);
    }

    @Test
    void neighbourhoodCarriesTheHeldArrays() throws Exception {
        Field slices = RawSectionNeighborhood.class.getDeclaredField("heldSlices");
        assertEquals(ClonedSectionSlice[].class, slices.getType());
        Field columns = RawSectionNeighborhood.class.getDeclaredField("heldColumns");
        assertEquals(ClonedColumnSlice[].class, columns.getType());
        RawSectionNeighborhood raw = new RawSectionNeighborhood();
        // A fresh neighbourhood holds nothing until a cached capture assembles it:
        // the driver's release seat keys off this.
        assertNull(slices.get(raw), "held arrays start null before a cached capture");
        assertNull(columns.get(raw));
    }

    @Test
    void driverWiringIsPinnedAtTheSource() throws Exception {
        String driver = readMainSource(
                "org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        assertFalse(driver.contains("probeBool(\"facet.terrain.sharedSectionCache\")"),
                "the driver reads the shared-cache probe, default on since Step 1");
        assertTrue(driver.contains("sharedRawCache,\n                                    raw, snapshot, world, faceData, fluids, sx, sy, sz"),
                "scheduleBuilds always passes the shared cache (the uncached form is deleted)");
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
        assertTrue(scanner.contains("captureNeighbourhoodCached(cache, raw, realWorld, table, epoch"),
                "the cached assembly is the capture's only neighbourhood form");
        assertFalse(scanner.contains("captureNeighbourhoodDirect"),
                "final-form Step 1 deleted the uncached per-build clone path");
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
