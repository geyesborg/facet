package org.soutalab.celtium.forge.terrain;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.PackedAxisQuad;
import org.soutalab.celtium.vulkan.terrain.lane1.SectionGeometryRaw;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The S2-b-perf CPU-1/CPU-2 pieces of the terrain driver that are testable without a world:
 * the tick gate's state machine (the diff and the light sweep are due only when the world
 * time advances) and the word-parallel light fingerprint's contract (same bytes, same value;
 * a changed byte changes the value - it is an internal change detector, nothing more).
 */
class CeltiumTerrainDriverTest {

    @Test
    void setupStatsDrainLineReportsTheWindowAndResets() {
        CeltiumTerrainDriver.SetupStats stats = new CeltiumTerrainDriver.SetupStats();
        assertNull(stats.drainLine(0L, 0L), "no frames counted: no line");
        stats.noteFrame(true, 3, 2, 1, 10, 4);
        stats.noteFrame(false, 5, 1, 0, 20, 6);
        stats.noteMarkArea(7);
        stats.noteMarkArea(0);
        stats.noteDirtyAddedByDiff(4);
        stats.noteDirtyAddedByDiff(1);
        stats.noteDirtyAddedBySweep(2);
        stats.noteBuildFailure(true);
        stats.noteBuildFailure(false);
        stats.noteBuildFailure(false);
        stats.noteTerrainUpdateAll();
        String line = stats.drainLine(11L, 2_500_000L);
        assertTrue(line.contains("frames=2"), line);
        assertTrue(line.contains("tickFrames=1"), line);
        assertTrue(line.contains("snapshots=8"), line);
        assertTrue(line.contains("snapshotsMax=5"), line);
        assertTrue(line.contains("dirtyAvg=15"), line);
        assertTrue(line.contains("dirtyMax=20"), line);
        assertTrue(line.contains("pendingAvg=5"), line);
        assertTrue(line.contains("uploads=3"), line);
        assertTrue(line.contains("uploadsMax=2"), line);
        assertTrue(line.contains("refusedUploads=1"), line);
        assertTrue(line.contains("markAreaCalls=2"), line);
        assertTrue(line.contains("markAreaAdded=7"), line);
        assertTrue(line.contains("dirtyAddedByDiff=5"), line);
        assertTrue(line.contains("dirtyAddedBySweep=2"), line);
        assertTrue(line.contains("buildFailures=3"), line);
        assertTrue(line.contains("buildFailuresExceptional=1"), line);
        assertTrue(line.contains("buildFailuresCancelled=2"), line);
        assertTrue(line.contains("terrainUpdateAllCalls=1"), line);
        assertTrue(line.contains("tintCells=11"), line);
        assertTrue(line.contains("tintMs=2.500"), line);
        assertNull(stats.drainLine(0L, 0L), "the drain reset the window");
    }

    @Test
    void dirtyAgeTracksTheCurrentStayAndTheCensusLineCarriesTheR124Readouts() {
        // R-124: the oldest dirty age is the tail-starvation evidence, and the census
        // line is the terminal seat for the call count, the failure split and the
        // awaiting-light population. A section queued at frame 0 ages with the frame
        // counter; the readout keys must all be present even at zero.
        CeltiumTerrainDriver driver = driverWithPresentShell();
        driver.scheduleRebuildForBlockArea(5, 5, 5, 5, 5, 5, false);
        assertEquals(0L, driver.oldestDirtyAgeFrames(), "queued this frame: no age yet");
        setLongField(driver, "frameCounter", 25L);
        assertEquals(25L, driver.oldestDirtyAgeFrames());
        String line = driver.censusLine();
        assertTrue(line.contains("awaitingLight=0"), line);
        assertTrue(line.contains("terrainSetupCalls=0"), line);
        assertTrue(line.contains("buildFailures=0"), line);
        assertTrue(line.contains("buildFailuresExceptional=0"), line);
        assertTrue(line.contains("buildFailuresCancelled=0"), line);
        assertTrue(line.contains("oldestDirtyAgeFrames=25"), line);
        assertTrue(line.contains("oldestPendingAgeMs=0"), line);
    }

    @Test
    void buildFailureSurfaceReachesTheCensusLine() {
        // R-124 path 3 surface: the census carries the failure-type readout at zero
        // (keys present, like the failure split), and a surfaced failure moves it.
        CeltiumTerrainDriver driver = new CeltiumTerrainDriver();
        String calm = driver.censusLine();
        assertTrue(calm.contains("buildFailureTypes=0"), calm);
        assertTrue(calm.contains("buildFailureTop=none"), calm);
        BuildFailureSurface surface =
                (BuildFailureSurface) field(driver, "buildFailureSurface");
        surface.note(3, 4, 5, new java.util.concurrent.CompletionException(
                new ArrayIndexOutOfBoundsException("Index -324 out of bounds for length 5832")));
        String line = driver.censusLine();
        assertTrue(line.contains("buildFailureTypes=1"), line);
        assertTrue(line.contains(
                "buildFailureTop=java.lang.ArrayIndexOutOfBoundsException:1"), line);
    }

    @Test
    void littleTilesCensusRidesTheCensusLineOnlyWithTheMod() throws Exception {
        // COMPAT-LT-PATH-DISCRIM: the form A adapter's census is the probe-free
        // reading of whether it consumed anything, so it rides this line - but
        // only when LittleTiles is loaded. Without the mod (this test env) the
        // fragment is empty and the line carries no LT keys at all.
        CeltiumTerrainDriver driver = new CeltiumTerrainDriver();
        String line = driver.censusLine();
        assertFalse(line.contains("ltTracked"), line);
        assertFalse(line.contains("ltQuads"), line);
        String source = readMainSource(
                "org/soutalab/celtium/forge/terrain/CeltiumTerrainDriver.java");
        assertTrue(source.contains("+ littleTiles.censusFragment();"),
                "the census line carries the adapter census fragment");
    }

    @Test
    void drainSurfacesTheExceptionItDrops() throws Exception {
        // The wiring pin: the drain's exceptional branch hands the future's own
        // error to the surface (not a paraphrase), and the debug strings - the
        // validation fixture's VERIFY seat - carry the surface's detail lines.
        String driver = readMainSource(
                "org/soutalab/celtium/forge/terrain/CeltiumTerrainDriver.java");
        assertTrue(driver.contains(
                "buildFailureSurface.note(keyX(k), keyY(k), keyZ(k), buildError(future))"),
                "the drain surfaces the dropped build's exception");
        assertTrue(driver.contains("lines.addAll(buildFailureSurface.detailLines())"),
                "the debug strings carry the failure detail");
        assertTrue(driver.contains("+ buildFailureSurface.censusFragment()"),
                "the census line carries the failure-type fragment");
    }

    @Test
    void pendingAgeReadsTheIssueStamp() {
        // R-124: the pending reading's cross-check - an in-flight build issued five
        // seconds ago must report an age in that neighbourhood, not the constant 12
        // the tick-phase census used to show.
        CeltiumTerrainDriver driver = new CeltiumTerrainDriver();
        @SuppressWarnings("unchecked")
        Map<Long, CompletableFuture<?>> pending =
                (Map<Long, CompletableFuture<?>>) field(driver, "pending");
        pending.put(key(0, 0, 0), CompletableFuture.completedFuture(null));
        it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap stamps =
                (it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap) field(driver, "pendingSinceMillis");
        stamps.put(key(0, 0, 0), System.currentTimeMillis() - 5_000L);
        long age = driver.oldestPendingAgeMillis();
        assertTrue(age >= 4_000L && age < 60_000L, "age was " + age);
    }

    private static void setLongField(Object target, String fieldName, long value) {
        try {
            Field field = target.getClass().getDeclaredField(fieldName);
            field.setAccessible(true);
            field.setLong(target, value);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void reloadMarksEveryResidentSectionDirty() {
        // P0-1: reload() is the one remaining all-sections trigger - a resource
        // reload or an explicit settings hook, never the vanilla notification.
        CeltiumTerrainDriver driver = new CeltiumTerrainDriver();
        LongOpenHashSet resident = longSet(driver, "resident");
        resident.add(key(0, 0, 0));
        resident.add(key(3, 1, -2));
        driver.reload();
        LongOpenHashSet dirty = longSet(driver, "dirty");
        assertEquals(2, dirty.size());
        assertTrue(dirty.contains(key(0, 0, 0)));
        assertTrue(dirty.contains(key(3, 1, -2)));
    }

    @Test
    void vanillaNotificationNoLongerReachesTheDriver() throws Exception {
        // P0-1's cut, pinned at the source: the mixin must not observe
        // setDisplayListEntitiesDirty, the driver must not offer the old
        // scheduleTerrainUpdate entry, and dirty.addAll(resident) survives
        // in reload() only.
        String mixin = readMainSource(
                "org/soutalab/celtium/forge/mixin/core/terrain/RenderGlobalMixin.java");
        assertFalse(mixin.contains("setDisplayListEntitiesDirty"),
                "the notification injection is gone");
        assertFalse(mixin.contains("scheduleTerrainUpdate"),
                "the mixin no longer calls the all-sections update");
        String driver = readMainSource(
                "org/soutalab/celtium/forge/terrain/CeltiumTerrainDriver.java");
        assertFalse(driver.contains("scheduleTerrainUpdate"),
                "the notification entry point itself is gone");
        assertEquals(1, countOccurrences(driver, "dirty.addAll(resident)"),
                "the all-sections dirtying remains in reload() only");
        String screen = readMainSource(
                "org/soutalab/celtium/forge/ui/CeltiumVideoSettingsScreen.java");
        assertFalse(screen.contains("renderGlobal.setDisplayListEntitiesDirty()"),
                "the settings screen no longer pokes the vanilla notification");
        assertTrue(screen.contains("driver.reload()"),
                "the settings hook calls the driver's reload explicitly");
    }

    @Test
    void markAreaMidSectionAddsNoNeighbors() {
        CeltiumTerrainDriver driver = driverWithPresentShell();
        driver.scheduleRebuildForBlockArea(5, 5, 5, 5, 5, 5, false);
        LongOpenHashSet dirty = longSet(driver, "dirty");
        assertEquals(1, dirty.size());
        assertTrue(dirty.contains(key(0, 0, 0)));
    }

    @Test
    void markAreaLowEdgeAddsOnlyTheLowNeighbor() {
        CeltiumTerrainDriver driver = driverWithPresentShell();
        driver.scheduleRebuildForBlockArea(0, 5, 5, 0, 5, 5, false);
        LongOpenHashSet dirty = longSet(driver, "dirty");
        assertEquals(2, dirty.size());
        assertTrue(dirty.contains(key(0, 0, 0)));
        assertTrue(dirty.contains(key(-1, 0, 0)), "the touched low neighbor joins");
        assertFalse(dirty.contains(key(1, 0, 0)), "the untouched high neighbor does not");
    }

    @Test
    void markAreaHighEdgeAddsOnlyTheHighNeighbor() {
        CeltiumTerrainDriver driver = driverWithPresentShell();
        driver.scheduleRebuildForBlockArea(15, 5, 5, 15, 5, 5, false);
        LongOpenHashSet dirty = longSet(driver, "dirty");
        assertEquals(2, dirty.size());
        assertTrue(dirty.contains(key(0, 0, 0)));
        assertTrue(dirty.contains(key(1, 0, 0)), "the touched high neighbor joins");
        assertFalse(dirty.contains(key(-1, 0, 0)), "the untouched low neighbor does not");
    }

    @Test
    void markAreaCornerTouchesBothLowNeighborsAndTheDiagonal() {
        CeltiumTerrainDriver driver = driverWithPresentShell();
        driver.scheduleRebuildForBlockArea(0, 5, 0, 0, 5, 0, false);
        LongOpenHashSet dirty = longSet(driver, "dirty");
        assertEquals(4, dirty.size());
        assertTrue(dirty.contains(key(-1, 0, -1)), "both axes touch: the diagonal joins");
        assertFalse(dirty.contains(key(1, 0, 1)));
    }

    @Test
    void markAreaSkipsSectionsAlreadyQueued() {
        CeltiumTerrainDriver driver = driverWithPresentShell();
        LongOpenHashSet dirty = longSet(driver, "dirty");
        dirty.add(key(0, 0, 0));
        driver.scheduleRebuildForBlockArea(5, 5, 5, 5, 5, 5, false);
        assertEquals(1, dirty.size(), "already dirty: not re-queued");

        CeltiumTerrainDriver pendingDriver = driverWithPresentShell();
        @SuppressWarnings("unchecked")
        Map<Long, CompletableFuture<?>> pending =
                (Map<Long, CompletableFuture<?>>) field(pendingDriver, "pending");
        pending.put(key(0, 0, 0), CompletableFuture.completedFuture(null));
        pendingDriver.scheduleRebuildForBlockArea(5, 5, 5, 5, 5, 5, false);
        assertTrue(longSet(pendingDriver, "dirty").isEmpty(),
                "a build in flight is the rebuild: not re-queued");
    }

    @Test
    void markAreaClampsTheVerticalRange() {
        CeltiumTerrainDriver driver = driverWithPresentShell();
        // y=0 is the low edge of section y=0; the would-be neighbor y=-1 is clamped.
        driver.scheduleRebuildForBlockArea(5, 0, 5, 5, 0, 5, false);
        LongOpenHashSet dirty = longSet(driver, "dirty");
        assertEquals(1, dirty.size());
        assertTrue(dirty.contains(key(0, 0, 0)));
    }

    /** A driver whose present set covers sections -2..2 on x/z and 0..1 on y. */
    private static CeltiumTerrainDriver driverWithPresentShell() {
        CeltiumTerrainDriver driver = new CeltiumTerrainDriver();
        LongOpenHashSet present = longSet(driver, "present");
        for (int x = -2; x <= 2; x++) {
            for (int y = 0; y <= 1; y++) {
                for (int z = -2; z <= 2; z++) {
                    present.add(key(x, y, z));
                }
            }
        }
        return driver;
    }

    private static long key(int x, int y, int z) {
        try {
            Method key = CeltiumTerrainDriver.class.getDeclaredMethod("key", int.class, int.class, int.class);
            key.setAccessible(true);
            return (long) key.invoke(null, x, y, z);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static LongOpenHashSet longSet(Object target, String fieldName) {
        return (LongOpenHashSet) field(target, fieldName);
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

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void tickGateAdvancesOnlyWhenTheWorldTimeChanges() {
        CeltiumTerrainDriver.TickGate gate = new CeltiumTerrainDriver.TickGate();
        assertTrue(gate.advance(100L), "the first frame of a world always syncs");
        assertFalse(gate.advance(100L), "same tick: nothing new can have loaded or relit");
        assertFalse(gate.advance(100L));
        assertTrue(gate.advance(101L));
        assertFalse(gate.advance(101L));
        assertTrue(gate.advance(99L), "time moving backwards (set / new world) also syncs");
        gate.reset();
        assertTrue(gate.advance(99L), "a reset gate accepts the next frame unconditionally");
    }

    @Test
    void fingerprintIsDeterministicForEqualBytes() {
        byte[] data = patterned(2048);
        assertEquals(CeltiumTerrainDriver.fingerprintWords(data),
                CeltiumTerrainDriver.fingerprintWords(patterned(2048)));
        assertEquals(CeltiumTerrainDriver.fingerprintWords(new byte[2048]),
                CeltiumTerrainDriver.fingerprintWords(new byte[2048]));
    }

    @Test
    void fingerprintChangesWithAnySingleByte() {
        byte[] base = patterned(2048);
        int expected = CeltiumTerrainDriver.fingerprintWords(base);
        // One probe per accumulator lane, the word seams and the very last byte.
        for (int position : new int[]{0, 1, 7, 8, 9, 100, 511, 1024, 2040, 2047}) {
            byte[] changed = base.clone();
            changed[position] ^= 0x5A;
            assertNotEquals(expected, CeltiumTerrainDriver.fingerprintWords(changed),
                    "byte " + position + " changed but the fingerprint did not");
        }
    }

    @Test
    void fingerprintHandlesTheTailBytes() {
        // Lengths that are not whole words take the tail path; changes there count too.
        byte[] base = patterned(2051);
        int expected = CeltiumTerrainDriver.fingerprintWords(base);
        assertEquals(expected, CeltiumTerrainDriver.fingerprintWords(patterned(2051)));
        for (int position : new int[]{2048, 2049, 2050}) {
            byte[] changed = base.clone();
            changed[position] ^= 0x33;
            assertNotEquals(expected, CeltiumTerrainDriver.fingerprintWords(changed),
                    "tail byte " + position + " changed but the fingerprint did not");
        }
        assertNotEquals(CeltiumTerrainDriver.fingerprintWords(patterned(2048)),
                CeltiumTerrainDriver.fingerprintWords(patterned(2051)),
                "different lengths must not collide on this pattern");
    }

    @Test
    void toRawCarriesTheCornerLightColumnInStoreLayout() throws Exception {
        // R-107, ruling #15648 condition 1: the driver's toRaw handoff must carry the
        // per-corner light column into the raw carrier, in the store's layout - every
        // axis quad's two words in layer order, then every general quad's.
        MeshBuffers buffers = new MeshBuffers();
        buffers.reset(false, true);
        PackedAxisQuad quad = PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, 3, 0, 0, 15, 15,
                255, 0, 0, 0, 0);
        buffers.addAxisQuad(0, quad, (short) 0, 1000, 1001, 0.10f, 0.11f);
        buffers.addAxisQuad(0, quad, (short) 0, 1010, 1011, 0.20f, 0.21f);
        buffers.addAxisQuad(1, quad, (short) 0, 1100, 1101, 0.30f, 0.31f);
        float[] positions = new float[12];
        int[] uv = new int[4];
        buffers.addGeneralQuad(0, positions, 1, 0, 0, 0, uv, 255, 2000, 2001, 0.40f, 0.41f);
        buffers.addGeneralQuad(2, positions, 1, 0, 0, 0, uv, 255, 2200, 2201, 0.50f, 0.51f);

        SectionGeometryRaw raw = toRaw(buffers);
        assertEquals(3, raw.axisQuadCount());
        assertEquals(2, raw.generalQuadCount());
        assertArrayEquals(new int[]{1000, 1001, 1010, 1011, 1100, 1101, 2000, 2001, 2200, 2201},
                raw.cornerLight(), "axis layers first, then general layers, two words per quad");
        assertArrayEquals(buffers.cornerLightColumn(), raw.cornerLight(),
                "the carrier holds the buffers' concatenated column itself");
        // Q8: the mid-texcoord column rides in the same layout - axis layers first, then
        // general layers, two floats per quad.
        assertArrayEquals(new float[]{0.10f, 0.11f, 0.20f, 0.21f, 0.30f, 0.31f,
                        0.40f, 0.41f, 0.50f, 0.51f},
                raw.midTexCoords(), "axis layers first, then general layers, two floats per quad");
        assertArrayEquals(buffers.midTexCoordColumn(), raw.midTexCoords(),
                "the carrier holds the buffers' concatenated mid column itself");
    }

    private static SectionGeometryRaw toRaw(MeshBuffers buffers) throws Exception {
        Method toRaw = CeltiumTerrainDriver.class.getDeclaredMethod("toRaw", MeshBuffers.class);
        toRaw.setAccessible(true);
        return (SectionGeometryRaw) toRaw.invoke(null, buffers);
    }

    private static byte[] patterned(int length) {
        byte[] data = new byte[length];
        for (int i = 0; i < length; i++) {
            data[i] = (byte) (i * 31 + (i >>> 3));
        }
        return data;
    }
}
