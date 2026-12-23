package org.soutalab.facet.forge.terrain;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
        return DynamicModelMeshContractTest.table(
                Blocks.AIR.getDefaultState(),
                Blocks.STONE.getDefaultState(),
                Blocks.GLASS.getDefaultState(),
                Blocks.SAND.getDefaultState());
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
        assertArrayEquals(
                Arrays.copyOf(expected.paletteStates, expected.paletteLength),
                Arrays.copyOf(actual.paletteStates, actual.paletteLength),
                "palette states must be identical");
        assertArrayEquals(
                Arrays.copyOf(expected.paletteDenseIds, expected.paletteLength),
                Arrays.copyOf(actual.paletteDenseIds, actual.paletteLength),
                "palette dense ids must be identical");
        assertArrayEquals(
                Arrays.copyOf(expected.paletteDynamic, expected.paletteLength),
                Arrays.copyOf(actual.paletteDynamic, actual.paletteLength),
                "palette dynamic flags must be identical");
        assertArrayEquals(
                Arrays.copyOf(expected.paletteLive, expected.paletteLength),
                Arrays.copyOf(actual.paletteLive, actual.paletteLength),
                "palette live flags must be identical");
        assertEquals(expected.backingLength, actual.backingLength);
        assertArrayEquals(
                Arrays.copyOf(expected.backingLongs, expected.backingLength),
                Arrays.copyOf(actual.backingLongs, actual.backingLength),
                "backing longs must be identical");
        assertArrayEquals(expected.skyLight, actual.skyLight);
        assertArrayEquals(expected.blockLight, actual.blockLight);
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
