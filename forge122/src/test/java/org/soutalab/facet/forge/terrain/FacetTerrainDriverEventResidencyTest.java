package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.util.math.ChunkPos;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/**
 * The event-driven residency transitions (redesign PR-1) at the key level: the load /
 * unload / emptiness bookkeeping the ChunkProviderClient seats drive, exercised
 * without a world through the same set-level seams the diff's own tests use. The
 * world-reading halves (which storage a chunk carries, which chunk a column maps to)
 * stay thin adapters over these.
 */
class FacetTerrainDriverEventResidencyTest {

    @Test
    void sectionAppearanceQueuesOnceAndSkipsResidentAndInFlight() {
        FacetTerrainDriver driver = new FacetTerrainDriver();
        long k = key(1, 2, 1);
        assertTrue(driver.applySectionAppeared(k), "a new section is newly queued");
        assertTrue(longSet(driver, "present").contains(k));
        assertTrue(longSet(driver, "dirty").contains(k));
        assertFalse(driver.applySectionAppeared(k), "already present: not queued twice");
        assertEquals(1, longSet(driver, "dirty").size());

        long residentKey = key(2, 2, 1);
        longSet(driver, "resident").add(residentKey);
        assertFalse(driver.applySectionAppeared(residentKey),
                "resident sections are registered, not rebuilt");
        assertTrue(longSet(driver, "present").contains(residentKey));
        assertFalse(longSet(driver, "dirty").contains(residentKey));

        long inFlightKey = key(3, 2, 1);
        pending(driver).put(inFlightKey, CompletableFuture.completedFuture(null));
        assertFalse(driver.applySectionAppeared(inFlightKey),
                "an in-flight section is registered, not double-queued");
        assertTrue(longSet(driver, "present").contains(inFlightKey));
        assertFalse(longSet(driver, "dirty").contains(inFlightKey));
    }

    @Test
    void columnUnloadVanishesOnlyThatColumnWithoutFanOut() {
        FacetTerrainDriver driver = new FacetTerrainDriver();
        // Two loaded columns side by side; column (0,0) holds two resident sections
        // and one queued, column (1,0) one resident section face-adjacent to them.
        driver.applyColumnLoaded(ChunkPos.asLong(0, 0), true);
        driver.applyColumnLoaded(ChunkPos.asLong(1, 0), true);
        for (int y = 0; y <= 1; y++) {
            longSet(driver, "present").add(key(0, y, 0));
            longSet(driver, "resident").add(key(0, y, 0));
        }
        longSet(driver, "present").add(key(0, 2, 0));
        longSet(driver, "dirty").add(key(0, 2, 0));
        longSet(driver, "present").add(key(1, 0, 0));
        longSet(driver, "resident").add(key(1, 0, 0));

        driver.applyColumnUnloaded(0, 0);

        assertFalse(longSet(driver, "present").contains(key(0, 0, 0)));
        assertFalse(longSet(driver, "present").contains(key(0, 1, 0)));
        assertFalse(longSet(driver, "present").contains(key(0, 2, 0)));
        assertFalse(longSet(driver, "resident").contains(key(0, 0, 0)));
        assertFalse(longSet(driver, "resident").contains(key(0, 1, 0)));
        assertFalse(longSet(driver, "loadedChunkColumns").contains(ChunkPos.asLong(0, 0)));
        assertFalse(longSet(driver, "populatedChunks").contains(ChunkPos.asLong(0, 0)));
        // The neighbour column is untouched, and its resident section did NOT gain a
        // rebuild from the vanish: a whole-column unload is the fan-out's skip case.
        assertTrue(longSet(driver, "present").contains(key(1, 0, 0)));
        assertTrue(longSet(driver, "resident").contains(key(1, 0, 0)));
        assertFalse(longSet(driver, "dirty").contains(key(1, 0, 0)),
                "no fan-out on a column unload");
        assertTrue(longSet(driver, "loadedChunkColumns").contains(ChunkPos.asLong(1, 0)));
    }

    @Test
    void emptinessFillQueuesAndEmptyingVanishesWithFanOut() {
        FacetTerrainDriver driver = new FacetTerrainDriver();
        long k = key(4, 1, 4);
        long neighbour = key(5, 1, 4);
        longSet(driver, "present").add(neighbour);
        longSet(driver, "resident").add(neighbour);

        assertTrue(driver.applySectionEmptiness(k, true), "a fill queues like an appearance");
        assertTrue(longSet(driver, "present").contains(k));
        assertTrue(longSet(driver, "dirty").contains(k));

        // Simulate the build landing: resident, no longer queued.
        longSet(driver, "dirty").remove(k);
        longSet(driver, "resident").add(k);
        assertFalse(driver.applySectionEmptiness(k, false), "an emptying queues nothing itself");
        assertFalse(longSet(driver, "present").contains(k), "the emptied section leaves present");
        assertFalse(longSet(driver, "resident").contains(k), "the emptied section leaves resident");
        assertTrue(longSet(driver, "dirty").contains(neighbour),
                "the column is still loaded, so the face neighbour re-queues (the diff's fan-out case)");

        assertFalse(driver.applySectionEmptiness(key(9, 9, 9), false),
                "emptying a section the world never had is a no-op");
    }

    @Test
    void columnTileEntityRemovalSubtractsExactlyTheRecordedShare() throws Exception {
        FacetTerrainDriver driver = new FacetTerrainDriver();
        long colKey = ChunkPos.asLong(2, 2);
        // One (empty) bucket in the column, a recorded share of 5, a population of 7:
        // the removal must drop the bucket and exactly the recorded share, nothing else.
        Object bucket = newTileEntitySectionBucket();
        tileEntitiesBySection(driver).put(key(2, 3, 2), bucket);
        tileEntityPopulationByColumn(driver).put(colKey, 5);
        setIntField(driver, "tileEntityPopulation", 7);

        driver.removeColumnTileEntities(colKey, 2, 2);

        assertFalse(tileEntitiesBySection(driver).containsKey(key(2, 3, 2)),
                "the column's bucket leaves the index");
        assertEquals(1, tileEntityBucketPool(driver).size(), "the bucket is recycled to the pool");
        assertEquals(2, intField(driver, "tileEntityPopulation"),
                "the population loses exactly the recorded share");
        assertFalse(tileEntityPopulationByColumn(driver).containsKey(colKey),
                "the recorded share is consumed by the removal");

        driver.removeColumnTileEntities(colKey, 2, 2);
        assertEquals(2, intField(driver, "tileEntityPopulation"),
                "a second removal for the same column subtracts nothing");
    }

    @Test
    void entryPointsAreInertWhileTheProbeIsOff() {
        // The probe is a launch argument read once at class load; the test JVM does
        // not set it, so the public seats must be exact no-ops here. If a run ever
        // sets the probe, this test skips instead of asserting the wrong contract.
        assumeFalse(FacetTerrainDriver.EVENT_RESIDENCY, "probe on: inertness does not apply");
        FacetTerrainDriver driver = new FacetTerrainDriver();
        longSet(driver, "present").add(key(0, 0, 0));
        longSet(driver, "resident").add(key(0, 0, 0));
        driver.onChunkUnloaded(0, 0);
        driver.onChunkLoaded(null);
        assertTrue(longSet(driver, "present").contains(key(0, 0, 0)));
        assertTrue(longSet(driver, "resident").contains(key(0, 0, 0)));
    }

    @Test
    void residencyMixinAndDriverWiringArePinnedAtTheSource() throws Exception {
        String mixin = readMainSource(
                "org/soutalab/facet/forge/mixin/core/terrain/ChunkProviderClientResidencyMixin.java");
        assertTrue(mixin.contains("@Mixin(ChunkProviderClient.class)"),
                "the seats hang on the client chunk provider");
        assertTrue(mixin.contains("method = \"loadChunk\""), "the load seat exists");
        assertTrue(mixin.contains("method = \"unloadChunk\""), "the unload seat exists");
        assertTrue(mixin.contains("require = 0"),
                "a differently shaped tree loses the events, not the game");
        assertTrue(mixin.contains("FacetTerrainDriver.EVENT_RESIDENCY"),
                "the probe gate is at the hooks' head");

        String driver = readMainSource(
                "org/soutalab/facet/forge/terrain/FacetTerrainDriver.java");
        assertTrue(driver.contains("probeBool(\"facet.terrain.eventResidency\", true)"),
                "the residency probe is read by the driver, default on since the ffresidency-verify-1208 leg verified the reworked seat");
        assertTrue(driver.contains("probeBool(\"facet.terrain.eventResidencyParity\")"),
                "the parity audit is its own opt-in probe");
        assertTrue(driver.contains("\"facet.terrain.lightFingerprintSweep\""),
                "the light sweep's kill switch is a probe, not a deletion");
        assertTrue(driver.contains("tickEventResidency();"),
                "the tick routes to the event bookkeeping while the probe is on");
        assertTrue(driver.contains("void reconcileArrivedColumn(int cx, int cz)"),
                "the arrived-column reconcile exists (the post-fill seat)");
        assertTrue(driver.contains("reconcileArrivedColumn(colX, colZ);"),
                "the full-column arrival mark drives the arrived-column reconcile");
        assertTrue(driver.contains("reconcileArrivedColumn(x, z);"),
                "the section reconcile routes an unregistered column through the arrival reconcile");
    }

    // ------------------------------------------------------------------
    // Helpers (the FacetTerrainDriverTest reflection style)
    // ------------------------------------------------------------------

    private static long key(int x, int y, int z) {
        try {
            Method key = FacetTerrainDriver.class.getDeclaredMethod(
                    "key", int.class, int.class, int.class);
            key.setAccessible(true);
            return (long) key.invoke(null, x, y, z);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static LongOpenHashSet longSet(Object target, String fieldName) {
        return (LongOpenHashSet) field(target, fieldName);
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, CompletableFuture<?>> pending(Object target) {
        return (Map<Long, CompletableFuture<?>>) field(target, "pending");
    }

    @SuppressWarnings("unchecked")
    private static Long2ObjectOpenHashMap<Object> tileEntitiesBySection(Object target) {
        return (Long2ObjectOpenHashMap<Object>) field(target, "tileEntitiesBySection");
    }

    private static Long2IntOpenHashMap tileEntityPopulationByColumn(Object target) {
        return (Long2IntOpenHashMap) field(target, "tileEntityPopulationByColumn");
    }

    @SuppressWarnings("unchecked")
    private static List<Object> tileEntityBucketPool(Object target) {
        return (List<Object>) field(target, "tileEntityBucketPool");
    }

    private static Object newTileEntitySectionBucket() throws Exception {
        Class<?> bucketClass = Class.forName(
                "org.soutalab.facet.forge.terrain.FacetTerrainDriver$TileEntitySectionBucket");
        var constructor = bucketClass.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static void setIntField(Object target, String fieldName, int value) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.setInt(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static int intField(Object target, String fieldName) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.getInt(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static Object field(Object target, String fieldName) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            return field.get(target);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static String readMainSource(String relative) throws Exception {
        Path moduleRelative = Path.of("src/main/java", relative);
        if (Files.exists(moduleRelative)) {
            return Files.readString(moduleRelative);
        }
        return Files.readString(Path.of("forge122/src/main/java", relative));
    }
}
