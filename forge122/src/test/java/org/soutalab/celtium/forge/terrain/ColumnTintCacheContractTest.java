package org.soutalab.celtium.forge.terrain;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.color.IBlockColor;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.registries.IRegistryDelegate;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for the R-112 bound on the D11-b P1-1 tint column cache (Neon ruling
 * Q11, from the D11-b conformance audit's finding 中-1): the column cache may only
 * serve states whose colour handler cannot depend on the cell's own position.
 * The four tests are the ruling's mandatory set, in its order: (1) vanilla
 * {@link BlockColors} handlers and unregistered blocks are column-cacheable,
 * (2) the flower pot falls back to per-cell resolution, (3) an external handler
 * registered over a vanilla block switches that block to per-cell resolution,
 * (4) a custom handler whose colour varies with y inside one column keeps every
 * cell's own colour through the scanner.
 * <p>
 * The classification tests run against a real {@code BlockColors.init()}
 * registry - the production decision function is only meaningful against the
 * genuine vanilla handler classes, which are anonymous classes inside
 * {@code BlockColors} and cannot be fabricated. The registry map is read by
 * reflection here because the mixin accessor is not applied in a unit test;
 * production reads the same field through Facet's own accessor.
 */
class ColumnTintCacheContractTest {

    private static BlockColors vanillaColors;
    private static Map<IRegistryDelegate<Block>, IBlockColor> vanillaHandlers;

    @BeforeAll
    static void bootstrapRegistriesAndVanillaColors() throws Exception {
        Bootstrap.register();
        vanillaColors = BlockColors.init();
        vanillaHandlers = handlerMap(vanillaColors);
    }

    @SuppressWarnings("unchecked")
    private static Map<IRegistryDelegate<Block>, IBlockColor> handlerMap(BlockColors colors) throws Exception {
        Field field = BlockColors.class.getDeclaredField("blockColorMap");
        field.setAccessible(true);
        return (Map<IRegistryDelegate<Block>, IBlockColor>) field.get(colors);
    }

    /** Every registered block state by {@code Block.BLOCK_STATE_IDS} id (nulls in id gaps). */
    private static List<IBlockState> statesById() {
        List<IBlockState> states = new ArrayList<>();
        for (Block block : Block.REGISTRY) {
            for (IBlockState state : block.getBlockState().getValidStates()) {
                int id = Block.BLOCK_STATE_IDS.get(state);
                while (states.size() <= id) {
                    states.add(null);
                }
                states.set(id, state);
            }
        }
        return states;
    }

    private static int stateId(Block block) {
        return Block.BLOCK_STATE_IDS.get(block.getDefaultState());
    }

    @Test
    void vanillaHandlersAndUnregisteredBlocksAreColumnCacheable() {
        // The genuine vanilla handlers: anonymous classes owned by BlockColors itself.
        assertTrue(ForgeBlockFaceData.columnTintCacheableFor(false,
                vanillaHandlers.get(Blocks.GRASS.delegate)), "grass");
        assertTrue(ForgeBlockFaceData.columnTintCacheableFor(false,
                vanillaHandlers.get(Blocks.LEAVES.delegate)), "leaves");
        assertTrue(ForgeBlockFaceData.columnTintCacheableFor(false,
                vanillaHandlers.get(Blocks.WATER.delegate)), "water");
        // No handler at all: resolution falls back to the model colour.
        assertNull(vanillaHandlers.get(Blocks.STONE.delegate));
        assertTrue(ForgeBlockFaceData.columnTintCacheableFor(false, null), "unregistered");

        boolean[] cacheable = ForgeBlockFaceData.computeColumnTintCacheable(statesById(), vanillaHandlers);
        assertTrue(cacheable[stateId(Blocks.GRASS)], "grass states");
        assertTrue(cacheable[stateId(Blocks.LEAVES)], "leaves states");
        assertTrue(cacheable[stateId(Blocks.WATER)], "water states");
        assertTrue(cacheable[stateId(Blocks.STONE)], "stone states");
    }

    @Test
    void flowerPotFallsBackToPerCellResolution() {
        // The flower pot's handler IS one of BlockColors' own classes - the explicit
        // exclusion is what keeps it out of the column cache, because it reads the
        // tile entity (the potted plant) at the cell's own position.
        IBlockColor potHandler = vanillaHandlers.get(Blocks.FLOWER_POT.delegate);
        assertNotNull(potHandler);
        assertFalse(ForgeBlockFaceData.columnTintCacheableFor(true, potHandler));

        boolean[] cacheable = ForgeBlockFaceData.computeColumnTintCacheable(statesById(), vanillaHandlers);
        for (IBlockState state : Blocks.FLOWER_POT.getBlockState().getValidStates()) {
            assertFalse(cacheable[Block.BLOCK_STATE_IDS.get(state)],
                    "flower pot state " + state);
        }
    }

    @Test
    void externalOverrideOnAVanillaBlockSwitchesToPerCell() throws Exception {
        // A mod re-registering its own handler over a vanilla block (Q11-2): the
        // replacement entry's class is defined outside BlockColors, so the block
        // must leave the column cache even though it is a vanilla block.
        BlockColors colors = BlockColors.init();
        IBlockColor external = new IBlockColor() {
            @Override
            public int colorMultiplier(IBlockState state, IBlockAccess world, BlockPos pos, int tintIndex) {
                return 0x123456;
            }
        };
        Map<IRegistryDelegate<Block>, IBlockColor> handlers = handlerMap(colors);
        int originalSize = handlers.size();
        colors.registerBlockColorHandler(external, Blocks.GRASS);
        assertEquals(originalSize, handlers.size(), "an overwrite must invalidate without growing the map");
        assertSame(external, handlers.get(Blocks.GRASS.delegate));
        assertFalse(ForgeBlockFaceData.columnTintCacheableFor(false,
                handlers.get(Blocks.GRASS.delegate)), "overridden grass");

        boolean[] cacheable = ForgeBlockFaceData.computeColumnTintCacheable(statesById(), handlers);
        assertFalse(cacheable[stateId(Blocks.GRASS)], "overridden grass states");
        assertTrue(cacheable[stateId(Blocks.LEAVES)], "untouched leaves keep the cache");
    }

    @Test
    void scannerRefreshUsesTheRegistrationHookEvenWhenMapSizeIsUnchanged() throws Exception {
        Path root = Path.of("").toAbsolutePath();
        while (root != null && !Files.isDirectory(root.resolve("forge122/src/main"))) {
            root = root.getParent();
        }
        assertNotNull(root, "repository root");
        Path source = root.resolve("forge122/src/main/java/org/soutalab/celtium/forge");
        String hook = Files.readString(source.resolve("mixin/terrain/BlockColorsRegistrationMixin.java"));
        assertTrue(hook.contains("@WrapMethod(method = {\"registerBlockColorHandler\", \"func_186722_a\"}, require = 1)"));
        assertTrue(hook.contains("original.call(handler, blocks);"));
        assertTrue(hook.indexOf("finally {") > hook.indexOf("original.call(handler, blocks);"));
        assertTrue(hook.contains("ForgeBlockFaceData.blockColorsRegistered();"));

        String scanner = Files.readString(source.resolve("terrain/ForgeSectionScanner.java"));
        assertTrue(scanner.contains("table.refreshColumnTintCacheable();"));
        String table = Files.readString(source.resolve("terrain/ForgeBlockFaceData.java"));
        assertTrue(table.contains("size == blockColorMapSize && registration == blockColorRegistration"));
        assertTrue(table.contains("BLOCK_COLOR_REGISTRATIONS.incrementAndGet();"));
    }

    @Test
    void customHandlerColoursArePreservedPerCell() {
        IBlockState grass = Blocks.GRASS.getDefaultState();
        int stateId = Block.BLOCK_STATE_IDS.get(grass);
        long column = 7L; // an arbitrary (z * SIZE + x) column index
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        // A custom handler whose colour depends on the cell's own y.
        ForgeSectionScanner.TintSource yDependent =
                (world, p, state, tintIndex) -> 0x100000 + p.getY();

        ForgeSectionScanner.clearTintCache();
        ForgeSectionScanner.TintStats stats = new ForgeSectionScanner.TintStats();
        pos.setPos(3, 4, 5);
        int low = ForgeSectionScanner.resolveTintedCell(false, column, stateId, 0,
                null, pos, grass, yDependent, stats);
        pos.setPos(3, 9, 5);
        int high = ForgeSectionScanner.resolveTintedCell(false, column, stateId, 0,
                null, pos, grass, yDependent, stats);
        assertEquals(0x100000 + 4, low);
        assertEquals(0x100000 + 9, high);
        assertEquals(2, stats.tintCells, "both cells resolved: nothing shared, nothing flattened");

        // The control: the column-cacheable path DOES share the first resolution
        // down the column - that sharing is exactly what the classification keeps
        // custom handlers away from.
        ForgeSectionScanner.clearTintCache();
        ForgeSectionScanner.TintStats cacheStats = new ForgeSectionScanner.TintStats();
        pos.setPos(3, 4, 5);
        int first = ForgeSectionScanner.resolveTintedCell(true, column, stateId, 0,
                null, pos, grass, yDependent, cacheStats);
        pos.setPos(3, 9, 5);
        int shared = ForgeSectionScanner.resolveTintedCell(true, column, stateId, 0,
                null, pos, grass, yDependent, cacheStats);
        assertEquals(first, shared);
        assertEquals(1, cacheStats.tintCells, "one resolution served the whole column");
    }

    @Test
    void columnCacheKeepsCollidingTintIndicesIndependent() {
        IBlockState state = Blocks.GRASS.getDefaultState();
        int stateId = stateId(Blocks.GRASS);
        ForgeSectionScanner.TintSource source = (world, pos, block, tintIndex) -> tintIndex + 17;
        ForgeSectionScanner.clearTintCache();
        ForgeSectionScanner.TintStats stats = new ForgeSectionScanner.TintStats();

        for (int i = 0; i < 2; i++) {
            assertEquals(18, ForgeSectionScanner.resolveTintedCell(true, 7, stateId, 1,
                    null, BlockPos.ORIGIN, state, source, stats));
            assertEquals(1042, ForgeSectionScanner.resolveTintedCell(true, 7, stateId, 1025,
                    null, BlockPos.ORIGIN, state, source, stats));
        }
        assertEquals(2, stats.tintCells);
    }
}
