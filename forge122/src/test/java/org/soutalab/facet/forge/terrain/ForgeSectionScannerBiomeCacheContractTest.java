package org.soutalab.facet.forge.terrain;

import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.registries.IForgeRegistryEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for CTM biome snapshot capture: the scanner reads one biome per inner column
 * (biomes are constant across y) and resolves each distinct biome identity's registry
 * name once per fill, then writes the cached string into every non-air inner cell of
 * that column. Air cells, apron cells and null registry names stay null exactly as
 * before.
 */
class ForgeSectionScannerBiomeCacheContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @BeforeEach
    @AfterEach
    void resetScannerWorldState() {
        // fill() leaves its gathered world, chunks and scratch in the scanner statics.
        ForgeSectionScanner.resetWorldState();
    }

    @Test
    void biomeResolvedPerColumnAndDistinctIdentity() throws Exception {
        int[] alphaToString = {0};
        int[] betaToString = {0};
        ResourceLocation alphaName = new CountingResourceLocation("facet", "alpha", alphaToString);
        ResourceLocation betaName = new CountingResourceLocation("facet", "beta", betaToString);
        Biome alpha = biomeWithRegistryName(alphaName);
        Biome beta = biomeWithRegistryName(betaName);
        Biome nameless = biomeWithRegistryName(null);
        assertSame(alphaName, alpha.getRegistryName());
        assertSame(betaName, beta.getRegistryName());
        assertNull(nameless.getRegistryName());

        IBlockState air = Blocks.AIR.getDefaultState();
        IBlockState stone = Blocks.STONE.getDefaultState();
        IBlockState[] centerStates = new IBlockState[4096];
        Arrays.fill(centerStates, air);
        // Full-height stone columns at several columns; one partial column; one all-air
        // column left untouched; the same biome objects reused across columns.
        setColumn(centerStates, 0, 0, 0, 15, stone);
        setColumn(centerStates, 1, 0, 2, 5, stone);
        setColumn(centerStates, 3, 0, 0, 15, stone);
        setColumn(centerStates, 4, 0, 0, 15, stone);
        setColumn(centerStates, 5, 0, 0, 15, stone);
        setColumn(centerStates, 0, 5, 0, 15, stone);

        // A non-air neighbour cell lives in the east chunk's apron plane: it must not
        // trigger a biome lookup or receive a biome snapshot.
        IBlockState[] eastStates = new IBlockState[4096];
        Arrays.fill(eastStates, air);
        for (int y = 0; y < 16; y++) {
            eastStates[(y << 8)] = stone;
        }

        StubStorage centerStorage = TestInstances.allocate(StubStorage.class);
        centerStorage.states = centerStates;
        StubStorage eastStorage = TestInstances.allocate(StubStorage.class);
        eastStorage.states = eastStates;
        ExtendedBlockStorage[] centerSections = new ExtendedBlockStorage[16];
        centerSections[0] = centerStorage;
        ExtendedBlockStorage[] eastSections = new ExtendedBlockStorage[16];
        eastSections[0] = eastStorage;

        StubChunk centerChunk = TestInstances.allocate(StubChunk.class);
        centerChunk.sections = centerSections;
        StubChunk eastChunk = TestInstances.allocate(StubChunk.class);
        eastChunk.sections = eastSections;

        Map<Long, Biome> biomesByColumn = new HashMap<>();
        biomesByColumn.put(pairKey(0, 0), alpha);
        biomesByColumn.put(pairKey(1, 0), alpha);
        biomesByColumn.put(pairKey(3, 0), beta);
        biomesByColumn.put(pairKey(4, 0), nameless);
        biomesByColumn.put(pairKey(5, 0), beta);
        biomesByColumn.put(pairKey(0, 5), alpha);

        Map<Long, String> namesByColumn = new HashMap<>();
        namesByColumn.put(pairKey(0, 0), "facet:alpha");
        namesByColumn.put(pairKey(1, 0), "facet:alpha");
        namesByColumn.put(pairKey(3, 0), "facet:beta");
        namesByColumn.put(pairKey(4, 0), null);
        namesByColumn.put(pairKey(5, 0), "facet:beta");
        namesByColumn.put(pairKey(0, 5), "facet:alpha");

        Map<Long, Chunk> chunks = new HashMap<>();
        chunks.put(pairKey(0, 0), centerChunk);
        chunks.put(pairKey(1, 0), eastChunk);
        CountingWorld world = TestInstances.allocate(CountingWorld.class);
        world.biomesByColumn = biomesByColumn;
        world.chunksByChunk = chunks;
        world.requestedColumns = new HashSet<>();

        TerrainCtm ctm = biomeCtm();
        assertTrue(ctm.usesBiomes);
        ForgeBlockFaceData table = tableWithCtm(ctm);

        WorldSectionSnapshot snapshot = new WorldSectionSnapshot();
        ForgeSectionScanner.fill(snapshot, world, table, null, 0, 0, 0);

        assertEquals(biomesByColumn.keySet(), world.requestedColumns,
                "getBiome is asked once per non-air inner column, never for air or apron columns");
        assertEquals(biomesByColumn.size(), world.getBiomeCalls,
                "getBiome is called per non-air inner column, not per non-air inner cell");
        assertEquals(1, alphaToString[0],
                "one distinct biome identity stringifies its registry name once per fill");
        assertEquals(1, betaToString[0],
                "columns sharing a second biome identity reuse its cached name");
        assertFalse(world.requestedColumns.contains(pairKey(2, 0)),
                "an all-air inner column never asks for a biome");
        assertFalse(world.requestedColumns.contains(pairKey(16, 0)),
                "an apron column never asks for a biome");

        String alphaNameText = "facet:alpha";
        for (int y = 0; y < WorldSectionSnapshot.SIZE; y++) {
            for (int z = 0; z < WorldSectionSnapshot.SIZE; z++) {
                for (int x = 0; x < WorldSectionSnapshot.SIZE; x++) {
                    int index = WorldSectionSnapshot.index(x, y, z);
                    int state = snapshot.stateAt(index);
                    String expected = null;
                    if (WorldSectionSnapshot.isInner(x, y, z) && state != 0) {
                        long column = pairKey(x - 1, z - 1);
                        assertTrue(namesByColumn.containsKey(column),
                                "unexpected non-air inner column (" + (x - 1) + ", " + (z - 1) + ")");
                        expected = namesByColumn.get(column);
                    }
                    assertEquals(expected, snapshot.ctmBiome(index),
                            "snapshot biome at (" + x + ", " + y + ", " + z + ")");
                }
            }
        }

        // All y of one column carry the same cached value, including the partial column
        // whose non-air cells start at inner y=3.
        for (int y = 1; y <= WorldSectionSnapshot.INNER; y++) {
            assertEquals(alphaNameText, snapshot.ctmBiome(WorldSectionSnapshot.index(1, y, 1)),
                    "full column shares one name across y=" + y);
        }
        for (int y = 1; y <= WorldSectionSnapshot.INNER; y++) {
            int index = WorldSectionSnapshot.index(2, y, 1);
            if (y >= 3 && y <= 6) {
                assertEquals(alphaNameText, snapshot.ctmBiome(index), "partial column stone at y=" + y);
            } else {
                assertNull(snapshot.ctmBiome(index), "partial column air stays null at y=" + y);
            }
        }
        // Non-air cells of the nameless biome keep their stone state but a null snapshot
        // biome, matching the pre-cache answer for a null registry name.
        for (int y = 1; y <= WorldSectionSnapshot.INNER; y++) {
            int index = WorldSectionSnapshot.index(5, y, 1);
            assertEquals(1, snapshot.stateAt(index));
            assertNull(snapshot.ctmBiome(index), "null registry name stays null at y=" + y);
        }
        // The non-air apron cell is captured as stone, never as biome data.
        int apronIndex = WorldSectionSnapshot.index(17, 1, 1);
        assertEquals(1, snapshot.stateAt(apronIndex), "east neighbour stone lands in the apron");
        assertNull(snapshot.ctmBiome(apronIndex), "apron cells never capture a biome");
        assertEquals(0, snapshot.stateAt(WorldSectionSnapshot.index(3, 1, 1)),
                "the untouched all-air column stays air");
        assertNull(snapshot.ctmBiome(WorldSectionSnapshot.index(3, 1, 1)));
    }

    private static void setColumn(IBlockState[] states, int x, int z, int fromY, int toY,
                                  IBlockState state) {
        for (int y = fromY; y <= toY; y++) {
            states[(y << 8) | (z << 4) | x] = state;
        }
    }

    private static long pairKey(int a, int b) {
        return ((long) a << 32) ^ (b & 0xFFFFFFFFL);
    }

    private static Biome biomeWithRegistryName(ResourceLocation name) throws Exception {
        Biome biome = new Biome(new Biome.BiomeProperties("facet_probe")) { };
        if (name != null) {
            Field registryName = IForgeRegistryEntry.Impl.class.getDeclaredField("registryName");
            registryName.setAccessible(true);
            registryName.set(biome, name);
        }
        return biome;
    }

    private static TerrainCtm biomeCtm() throws Exception {
        Map<String, byte[]> files = Map.of(
                "assets/minecraft/mcpatcher/ctm/biome_rule.properties",
                ("method=fixed\ntiles=0\nmatchBlocks=stone\nbiomes=plains\n")
                        .getBytes(StandardCharsets.UTF_8));
        McPatcherPackIndex index = McPatcherPackScanner.scan(PackResourceSource.ofMap(files)).index();
        return new TerrainCtm(index, i -> "", i -> "minecraft:stone", i -> 0, i -> null,
                Map.of(), Map.of(), Map.of(), ref -> null, TerrainCtm.ModSettings.DEFAULT);
    }

    private static ForgeBlockFaceData tableWithCtm(TerrainCtm ctm) throws Exception {
        ForgeBlockFaceData table = TestInstances.allocate(ForgeBlockFaceData.class);
        IBlockState air = Blocks.AIR.getDefaultState();
        IBlockState stone = Blocks.STONE.getDefaultState();
        Reference2IntOpenHashMap<IBlockState> ids = new Reference2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        ids.put(air, 0);
        ids.put(stone, 1);
        setField(table, "stateIds", ids);
        setField(table, "states", List.of(air, stone));
        setField(table, "stateCount", 2);
        setField(table, "resolvesActual", new boolean[2]);
        setField(table, "air", new boolean[] {true, false});
        setField(table, "liquid", new boolean[2]);
        setField(table, "dynamicModel", new boolean[2]);
        setField(table, "pillarState", new boolean[2]);
        setField(table, "neighborBrightness", new boolean[2]);
        setField(table, "tintIndices", new int[2][]);
        setField(table, "terrainCtm", ctm);
        // The table's tint-cache refresh compares against the live registration epoch;
        // match both stored values so fill's head doesn't require a client BlockColors.
        Field registrations = ForgeBlockFaceData.class.getDeclaredField("BLOCK_COLOR_REGISTRATIONS");
        registrations.setAccessible(true);
        setField(table, "blockColorMapSize", -1);
        setField(table, "blockColorRegistration",
                ((AtomicLong) registrations.get(null)).get());
        return table;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    /** A registry location that counts the production path's {@code toString} calls. */
    private static final class CountingResourceLocation extends ResourceLocation {
        private final int[] toStringCalls;

        CountingResourceLocation(String namespace, String path, int[] toStringCalls) {
            super(namespace, path);
            this.toStringCalls = toStringCalls;
        }

        @Override
        public String toString() {
            toStringCalls[0]++;
            return super.toString();
        }
    }

    /** A storage over a flat 16^3 state array; lights are absent (zero). */
    private static final class StubStorage extends ExtendedBlockStorage {
        IBlockState[] states;

        StubStorage() {
            super(0, true);
        }

        @Override
        public IBlockState get(int x, int y, int z) {
            return states[(y << 8) | (z << 4) | x];
        }

        @Override
        public boolean isEmpty() {
            return false;
        }

        @Override
        public NibbleArray getSkyLight() {
            return null;
        }

        @Override
        public NibbleArray getBlockLight() {
            return null;
        }
    }

    private static final class StubChunk extends Chunk {
        ExtendedBlockStorage[] sections;

        StubChunk() {
            super(null, 0, 0);
        }

        @Override
        public ExtendedBlockStorage[] getBlockStorageArray() {
            return sections;
        }

        @Override
        public int getHeightValue(int x, int z) {
            return 0;
        }

        @Override
        public Map<BlockPos, TileEntity> getTileEntityMap() {
            return Map.of();
        }
    }

    /** World stub: chunks by chunk key and a counting biome lookup by column key. */
    private static final class CountingWorld extends World {
        Map<Long, Biome> biomesByColumn;
        Map<Long, Chunk> chunksByChunk;
        Set<Long> requestedColumns;
        int getBiomeCalls;

        CountingWorld() {
            super(null, null, null, null, false);
        }

        @Override
        public long getTotalWorldTime() {
            return 17L;
        }

        @Override
        public Biome getBiome(BlockPos pos) {
            getBiomeCalls++;
            long column = pairKey(pos.getX(), pos.getZ());
            requestedColumns.add(column);
            Biome biome = biomesByColumn.get(column);
            if (biome == null) {
                throw new AssertionError("unexpected getBiome at (" + pos.getX() + ", "
                        + pos.getY() + ", " + pos.getZ() + ")");
            }
            return biome;
        }

        @Override
        public Chunk getChunk(int chunkX, int chunkZ) {
            return chunksByChunk.get(pairKey(chunkX, chunkZ));
        }

        @Override
        protected IChunkProvider createChunkProvider() {
            return null;
        }

        @Override
        protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) {
            return false;
        }
    }
}
