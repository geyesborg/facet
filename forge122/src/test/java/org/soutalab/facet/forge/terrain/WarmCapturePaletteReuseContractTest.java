package org.soutalab.facet.forge.terrain;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Warm-to-capture palette reuse: within one scheduleBuilds attempt,
 * {@code warmNeighbourhoodStates} scans every cache-miss section's palette and
 * {@code captureSectionInto} used to scan the same palettes again immediately
 * afterwards. The warm scan now records the states it read in a trial-local
 * scratch, and the capture reuses them only on an exact identity match
 * (storage, container, palette, bits, scan length).
 * <p>
 * The contract pinned here executes the production capture path both ways -
 * with the scratch recorded and with it cleared - and requires the captured
 * slice to be identical in every field the capture writes, plus the identity
 * gate itself: a different storage (or palette, or bits) must not be served
 * from the scratch. The table is the shared hand-wired table of
 * {@link DynamicModelMeshContractTest#table}.
 */
class WarmCapturePaletteReuseContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void clearScratch() {
        ForgeSectionScanner.clearWarmPaletteScratch();
    }

    private static ForgeBlockFaceData table() throws Exception {
        return tableWith();
    }

    private static ForgeBlockFaceData tableWith(IBlockState... extra) throws Exception {
        IBlockState[] states = new IBlockState[4 + extra.length];
        states[0] = Blocks.AIR.getDefaultState();
        states[1] = Blocks.STONE.getDefaultState();
        states[2] = Blocks.GLASS.getDefaultState();
        states[3] = Blocks.SAND.getDefaultState();
        System.arraycopy(extra, 0, states, 4, extra.length);
        return DynamicModelMeshContractTest.table(states);
    }

    /** A section whose palette holds air, stone, glass and sand in distinct cells. */
    private static ExtendedBlockStorage storage() {
        ExtendedBlockStorage storage = new ExtendedBlockStorage(0, true);
        storage.set(1, 2, 3, Blocks.STONE.getDefaultState());
        storage.set(4, 5, 6, Blocks.GLASS.getDefaultState());
        storage.set(7, 8, 9, Blocks.SAND.getDefaultState());
        storage.set(15, 15, 15, Blocks.STONE.getDefaultState());
        return storage;
    }

    /** Reads a container's palette and bits the same way the scanner's handles do. */
    private static Object[] paletteAndBits(BlockStateContainer data) throws Throwable {
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        IBlockStatePalette palette = null;
        int bits = -1;
        for (Field f : BlockStateContainer.class.getDeclaredFields()) {
            if (Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            f.setAccessible(true);
            MethodHandle handle = lookup.unreflectGetter(f);
            if (f.getType() == IBlockStatePalette.class) {
                palette = (IBlockStatePalette) handle.asType(
                        MethodType.methodType(IBlockStatePalette.class, BlockStateContainer.class))
                        .invokeExact(data);
            } else if (f.getType() == int.class && bits < 0) {
                bits = (int) handle.asType(
                        MethodType.methodType(int.class, BlockStateContainer.class))
                        .invokeExact(data);
            }
        }
        return new Object[]{palette, bits};
    }

    /** The warm scan's recording step, run on a storage exactly as warmNeighbourhoodStates runs it. */
    private static IBlockState[] recordWarm(ExtendedBlockStorage storage) throws Throwable {
        BlockStateContainer data = storage.getData();
        Object[] paletteBits = paletteAndBits(data);
        IBlockStatePalette palette = (IBlockStatePalette) paletteBits[0];
        int bits = (Integer) paletteBits[1];
        int paletteScan = paletteScanLength(palette, bits);
        return ForgeSectionScanner.recordWarmPaletteScan(storage, data, palette, bits, paletteScan);
    }

    private static int paletteScanLength(IBlockStatePalette palette, int bits) throws Exception {
        // Mirrors the scanner's own bound: the linear palette's live size (its
        // second int field) when the palette is linear, the capacity otherwise.
        // The recorded length must equal the length the capture will ask the
        // scratch for, or the identity gate would (correctly) miss.
        int paletteCap = 1 << bits;
        if (palette instanceof net.minecraft.world.chunk.BlockStatePaletteLinear) {
            int intCount = 0;
            for (Field f : net.minecraft.world.chunk.BlockStatePaletteLinear.class.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType() != int.class) {
                    continue;
                }
                intCount++;
                if (intCount == 2) {
                    f.setAccessible(true);
                    int linearLen = f.getInt(palette);
                    if (linearLen >= 0 && linearLen <= paletteCap) {
                        return linearLen;
                    }
                }
            }
        }
        return paletteCap;
    }

    private static void assertSliceEquals(ClonedSectionSlice expected, ClonedSectionSlice actual) {
        assertEquals(expected.storagePresent, actual.storagePresent);
        assertEquals(expected.storageNonEmpty, actual.storageNonEmpty);
        assertEquals(expected.bitsPerEntry, actual.bitsPerEntry);
        assertEquals(expected.paletteLength, actual.paletteLength);
        assertEquals(expected.hasLive, actual.hasLive);
        assertSame(expected.table, actual.table);
        assertEquals(expected.epoch, actual.epoch);
        assertEquals(expected.refs, actual.refs);
        assertEquals(expected.inCache, actual.inCache);
        // Full arrays, not just the captured prefix: a recycled slice must leave
        // no stale palette entry behind where a fresh slice still has defaults.
        assertArrayEquals(expected.paletteStates, actual.paletteStates,
                "palette states must be identical");
        assertArrayEquals(expected.paletteDenseIds, actual.paletteDenseIds,
                "palette dense ids must be identical");
        assertArrayEquals(expected.paletteDynamic, actual.paletteDynamic,
                "palette dynamic flags must be identical");
        assertArrayEquals(expected.paletteLive, actual.paletteLive,
                "palette live flags must be identical");
        assertEquals(expected.backingLength, actual.backingLength);
        if (expected.backingLongs == null) {
            assertNull(actual.backingLongs,
                    "backingLongs must stay null when no backing was captured");
        } else {
            assertNotNull(actual.backingLongs);
            assertEquals(expected.backingLongs.length, actual.backingLongs.length,
                    "recycled backing capacity must match a fresh slice");
            assertArrayEquals(expected.backingLongs, actual.backingLongs,
                    "backing longs must be identical");
        }
        assertArrayEquals(expected.skyLight, actual.skyLight);
        assertArrayEquals(expected.blockLight, actual.blockLight);
    }

    private static ExtendedBlockStorage storageWithLight(byte skyByte, byte blockByte) {
        ExtendedBlockStorage storage = storage();
        NibbleArray sky = storage.getSkyLight();
        NibbleArray block = storage.getBlockLight();
        assertNotNull(sky, "test storage carries a sky-light array");
        assertNotNull(block, "test storage carries a block-light array");
        Arrays.fill(sky.getData(), skyByte);
        Arrays.fill(block.getData(), blockByte);
        return storage;
    }

    private static ExtendedBlockStorage storageWithLiveState(IBlockState liveState,
            byte skyByte, byte blockByte) {
        ExtendedBlockStorage storage = storageWithLight(skyByte, blockByte);
        storage.set(10, 10, 10, liveState);
        return storage;
    }

    private static ExtendedBlockStorage stoneOnlyStorage() {
        ExtendedBlockStorage storage = new ExtendedBlockStorage(0, true);
        storage.set(1, 1, 1, Blocks.STONE.getDefaultState());
        return storage;
    }

    private static void markLive(ForgeBlockFaceData table, IBlockState state, boolean live)
            throws Exception {
        Field field = ForgeBlockFaceData.class.getDeclaredField("tintIndices");
        field.setAccessible(true);
        int[][] rows = (int[][]) field.get(table);
        int id = table.idOfState(state);
        assertTrue(id >= 0, "test state is in the face table");
        rows[id] = live ? new int[] {0} : null;
    }

    private static ClonedSectionSlice freshCapture(ExtendedBlockStorage storage,
            ForgeBlockFaceData table) {
        ClonedSectionSlice fresh = new ClonedSectionSlice();
        assertTrue(ForgeSectionScanner.captureSectionInto(fresh, storage, table),
                "fresh oracle capture stays on the fast route");
        return fresh;
    }

    /**
     * Captures a first section into a pooled slice, evicts it through the LRU
     * bound, acquires that exact slice back, captures a second section into it,
     * and compares every field/content against a fresh-slice capture of the same
     * second section.
     */
    private static void assertRecycledCaptureMatchesFresh(ExtendedBlockStorage first,
            ExtendedBlockStorage second, ForgeBlockFaceData table, IBlockState liveState,
            int keyX) throws Throwable {
        RawSectionCache cache = new RawSectionCache(1, 1, 1);
        long key = RawSectionCache.packSection(keyX, 3, 5);
        long evictorKey = key + 1;
        markLive(table, liveState, true);
        ClonedSectionSlice slice = cache.acquireSection();
        assertTrue(ForgeSectionScanner.captureSectionInto(slice, first, table));
        slice.table = table;
        slice.epoch = 9L;
        cache.installSection(key, slice);
        cache.releaseSection(slice);

        ClonedSectionSlice evictor = new ClonedSectionSlice();
        cache.installSection(evictorKey, evictor);
        cache.releaseSection(evictor);
        assertEquals(1, cache.pooledSections(),
                "LRU eviction returns the unreferenced slice to the pool");
        assertFalse(slice.inCache);

        ClonedSectionSlice reused = cache.acquireSection();
        assertSame(slice, reused, "the cache miss acquires the evicted slice back");
        assertNull(reused.table, "acquire resets the table identity");
        assertEquals(0L, reused.epoch, "acquire resets the epoch");
        assertTrue(ForgeSectionScanner.captureSectionInto(reused, second, table));
        reused.table = table;
        reused.epoch = 9L;

        ClonedSectionSlice fresh = freshCapture(second, table);
        fresh.table = table;
        fresh.epoch = 9L;
        assertSliceEquals(fresh, reused);
    }

    @Test
    void captureWithWarmReuseProducesIdenticalSlice() throws Throwable {
        ForgeBlockFaceData table = table();
        ExtendedBlockStorage storage = storage();

        ForgeSectionScanner.clearWarmPaletteScratch();
        ClonedSectionSlice baseline = new ClonedSectionSlice();
        assertTrue(ForgeSectionScanner.captureSectionInto(baseline, storage, table),
                "baseline capture stays on the fast route");

        IBlockState[] recorded = recordWarm(storage);
        assertNotNull(recorded);
        // The scratch serves this exact section identity.
        BlockStateContainer data = storage.getData();
        Object[] paletteBits = paletteAndBits(data);
        assertNotNull(ForgeSectionScanner.warmPaletteScratchFor(storage, data,
                (IBlockStatePalette) paletteBits[0], (Integer) paletteBits[1], recorded.length));

        ClonedSectionSlice reused = new ClonedSectionSlice();
        assertTrue(ForgeSectionScanner.captureSectionInto(reused, storage, table),
                "reuse capture stays on the fast route");
        assertSliceEquals(baseline, reused);
    }

    @Test
    void recycledSliceCaptureMatchesFreshOracleAcrossEmptyNullAndPaletteCases() throws Throwable {
        IBlockState liveState = new Block(Material.GLASS) { }.getDefaultState();
        ForgeBlockFaceData table = tableWith(liveState);
        ExtendedBlockStorage litFirst = storageWithLiveState(liveState, (byte) 0x17, (byte) 0x29);
        ExtendedBlockStorage litSecond = storageWithLiveState(liveState, (byte) 0x53, (byte) 0x6A);
        ExtendedBlockStorage emptyLit = new ExtendedBlockStorage(0, true);
        Arrays.fill(emptyLit.getSkyLight().getData(), (byte) 0x31);
        Arrays.fill(emptyLit.getBlockLight().getData(), (byte) 0x42);
        ExtendedBlockStorage emptyNoLight = new ExtendedBlockStorage(0, true);
        emptyNoLight.setSkyLight(null);
        emptyNoLight.setBlockLight(null);
        ExtendedBlockStorage paletteNoLight = storage();
        paletteNoLight.setSkyLight(null);
        paletteNoLight.setBlockLight(null);

        // A second palette carries fewer entries than the first and has no live
        // state: any stale paletteLive/hasLive/paletteState entry fails the oracle.
        assertRecycledCaptureMatchesFresh(
                litFirst, stoneOnlyStorage(), table, liveState, 1);
        // Same palette shape with live still on: verifies hasLive true is captured.
        assertRecycledCaptureMatchesFresh(
                litFirst, litSecond, table, liveState, 2);
        // No light in the source must clear the recycled slice's light fields.
        assertRecycledCaptureMatchesFresh(
                litFirst, paletteNoLight, table, liveState, 3);
        // Empty storage still clones light and clears the palette/backing fields.
        assertRecycledCaptureMatchesFresh(
                litFirst, emptyLit, table, liveState, 4);
        assertRecycledCaptureMatchesFresh(
                litFirst, emptyNoLight, table, liveState, 5);
        // Absent storage resets every captured field to a fresh slice's values.
        assertRecycledCaptureMatchesFresh(
                litFirst, null, table, liveState, 6);
    }

    @Test
    void recycledSliceReusesLightBuffersInPlaceAndClearsAbsentLight() throws Throwable {
        ForgeBlockFaceData table = table();
        RawSectionCache cache = new RawSectionCache(1, 1, 2);
        long key = RawSectionCache.packSection(12, 2, -4);
        ExtendedBlockStorage firstStorage = storageWithLight((byte) 0x11, (byte) 0x22);
        ClonedSectionSlice slice = cache.acquireSection();
        assertTrue(ForgeSectionScanner.captureSectionInto(slice, firstStorage, table));
        byte[] skyBuffer = slice.skyLight;
        byte[] blockBuffer = slice.blockLight;
        assertNotNull(skyBuffer);
        assertNotNull(blockBuffer);
        slice.table = table;
        slice.epoch = 4L;
        cache.installSection(key, slice);
        cache.releaseSection(slice);

        ClonedSectionSlice evictor = new ClonedSectionSlice();
        cache.installSection(key + 1, evictor);
        cache.releaseSection(evictor);
        assertEquals(1, cache.pooledSections());

        ClonedSectionSlice reused = cache.acquireSection();
        assertSame(slice, reused);
        assertNull(reused.skyLight, "reset hides the retained buffer");
        assertNull(reused.blockLight, "reset hides the retained buffer");

        ExtendedBlockStorage secondStorage = storageWithLight((byte) 0x53, (byte) 0x6A);
        assertTrue(ForgeSectionScanner.captureSectionInto(reused, secondStorage, table));
        assertSame(skyBuffer, reused.skyLight, "sky light is rewritten in place");
        assertSame(blockBuffer, reused.blockLight, "block light is rewritten in place");
        assertSliceEquals(freshCapture(secondStorage, table), reused);

        // Recycle again, then capture a null-light section: the fields must go
        // null while a present-light capture still reuses the retained buffers.
        reused.table = table;
        reused.epoch = 4L;
        cache.installSection(key, reused);
        cache.releaseSection(reused);
        cache.invalidateSection(key);
        ClonedSectionSlice again = cache.acquireSection();
        assertSame(reused, again, "invalidated unreferenced slice is pooled and reused");
        ExtendedBlockStorage noLight = storage();
        noLight.setSkyLight(null);
        noLight.setBlockLight(null);
        assertTrue(ForgeSectionScanner.captureSectionInto(again, noLight, table));
        assertNull(again.skyLight, "absent sky light stays null");
        assertNull(again.blockLight, "absent block light stays null");
        assertSliceEquals(freshCapture(noLight, table), again);

        ExtendedBlockStorage thirdStorage = storageWithLight((byte) 0x21, (byte) 0x7C);
        assertTrue(ForgeSectionScanner.captureSectionInto(again, thirdStorage, table));
        assertSame(skyBuffer, again.skyLight,
                "the retained sky buffer survives a null-light cycle");
        assertSame(blockBuffer, again.blockLight,
                "the retained block buffer survives a null-light cycle");
        assertSliceEquals(freshCapture(thirdStorage, table), again);
    }

    @Test
    void identityMismatchFallsBackToFullScanWithIdenticalOutput() throws Throwable {
        ForgeBlockFaceData table = table();
        ExtendedBlockStorage recordedStorage = storage();
        ExtendedBlockStorage otherStorage = storage();

        ForgeSectionScanner.clearWarmPaletteScratch();
        ClonedSectionSlice baseline = new ClonedSectionSlice();
        assertTrue(ForgeSectionScanner.captureSectionInto(baseline, otherStorage, table));

        IBlockState[] recorded = recordWarm(recordedStorage);
        assertNotNull(recorded);

        // A different storage object must not be served from the scratch, even
        // though its palette content is the same.
        BlockStateContainer otherData = otherStorage.getData();
        Object[] paletteBits = paletteAndBits(otherData);
        assertNull(ForgeSectionScanner.warmPaletteScratchFor(otherStorage, otherData,
                        (IBlockStatePalette) paletteBits[0], (Integer) paletteBits[1], recorded.length),
                "identity mismatch must miss the scratch");
        // A bits mismatch on the recorded storage itself must also miss.
        BlockStateContainer data = recordedStorage.getData();
        Object[] recordedBits = paletteAndBits(data);
        assertNull(ForgeSectionScanner.warmPaletteScratchFor(recordedStorage, data,
                (IBlockStatePalette) recordedBits[0], (Integer) recordedBits[1] + 1, recorded.length));

        ClonedSectionSlice fallback = new ClonedSectionSlice();
        assertTrue(ForgeSectionScanner.captureSectionInto(fallback, otherStorage, table),
                "fallback capture stays on the fast route");
        assertSliceEquals(baseline, fallback);
    }
}
