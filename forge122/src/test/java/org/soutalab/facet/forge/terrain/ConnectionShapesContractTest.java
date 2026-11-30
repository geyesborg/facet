package org.soutalab.facet.forge.terrain;

import net.minecraft.block.Block;
import net.minecraft.block.BlockGrass;
import net.minecraft.block.BlockPane;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for the R-184 fix (rendering hunt R1-1): connection-shaped blocks -
 * panes, fences, walls, stairs, wire, fire, doors and every mod block with the same
 * structure - must keep one face-table row per valid state and must be meshed from
 * their actual state, not from the metadata projection the chunk storage holds.
 * <p>
 * The defect had two halves and both are pinned here. (1) The table's id space was
 * {@code Block.BLOCK_STATE_IDS} - {@code (block id << 4) | meta} - so states that
 * differ only in properties the metadata does not carry collided onto one row: a
 * pane's sixteen connection states shared the isolated post's row, and only the
 * post ever meshed. The dense enumeration of
 * {@link ForgeBlockFaceData#denseStates()} must give every valid state its own id.
 * (2) The scanner never resolved actual states, so even a distinct row would have
 * been unreachable: {@link ForgeBlockFaceData#resolvesActualState(Block)} must
 * classify exactly the blocks that override {@code getActualState}, and
 * {@link ForgeSectionScanner#resolveActualState} must fold the neighbours into
 * the state for those blocks.
 */
class ConnectionShapesContractTest {

    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
    }

    /** A minimal access over a sparse block map; everything unlisted is air. */
    private static final class MapAccess implements IBlockAccess {
        private final Map<BlockPos, IBlockState> blocks = new HashMap<>();

        void set(int x, int y, int z, IBlockState state) {
            blocks.put(new BlockPos(x, y, z), state);
        }

        @Override
        public TileEntity getTileEntity(BlockPos pos) {
            return null;
        }

        @Override
        public int getCombinedLight(BlockPos pos, int lightValue) {
            return (15 << 20) | (15 << 4);
        }

        @Override
        public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean _default) {
            return _default;
        }

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            IBlockState state = blocks.get(pos);
            return state == null ? Blocks.AIR.getDefaultState() : state;
        }

        @Override
        public boolean isAirBlock(BlockPos pos) {
            return getBlockState(pos).getBlock() == Blocks.AIR;
        }

        @Override
        public Biome getBiome(BlockPos pos) {
            return net.minecraft.init.Biomes.PLAINS;
        }

        @Override
        public int getStrongPower(BlockPos pos, EnumFacing direction) {
            return 0;
        }

        @Override
        public WorldType getWorldType() {
            return WorldType.DEFAULT;
        }
    }

    @Test
    void denseEnumerationGivesEveryValidStateItsOwnId() {
        List<IBlockState> states = ForgeBlockFaceData.denseStates();
        Map<IBlockState, Integer> ids = ForgeBlockFaceData.denseStateIds(states);

        assertSame(Blocks.AIR.getDefaultState(), states.get(0), "air owns id 0");
        int expected = 0;
        for (Block block : Block.REGISTRY) {
            expected += block.getBlockState().getValidStates().size();
        }
        assertEquals(expected, states.size(), "one row per valid state, no gaps, no duplicates");
        assertEquals(states.size(), ids.size(), "the id map is a bijection over the rows");
        for (int id = 0; id < states.size(); id++) {
            assertEquals(id, ids.get(states.get(id)).intValue(), "row " + id);
        }

        // The headline collision: a pane's sixteen connection states shared one
        // BLOCK_STATE_IDS id. Here they must own sixteen distinct rows.
        Set<Integer> paneIds = new HashSet<>();
        for (IBlockState state : Blocks.GLASS_PANE.getBlockState().getValidStates()) {
            paneIds.add(ids.get(state));
        }
        assertEquals(16, paneIds.size(), "every pane connection state owns its row");
    }

    @Test
    void dynamicClassificationFollowsGetActualStateOverrides() {
        // The vanilla override set (SRG map, mcp_stable 39): connection shapes and
        // the other neighbour readers - snowy grass/dirt, stems, tripwire, beds.
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.GLASS_PANE), "pane");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.OAK_FENCE), "fence");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.COBBLESTONE_WALL), "wall");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.OAK_STAIRS), "stairs shape");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.REDSTONE_WIRE), "wire");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.FIRE), "fire");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.VINE), "vine");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.GRASS), "snowy grass");
        assertTrue(ForgeBlockFaceData.resolvesActualState(Blocks.DIRT), "snowy dirt");

        // Blocks that never override it keep the stored-state fast path.
        assertFalse(ForgeBlockFaceData.resolvesActualState(Blocks.STONE), "stone");
        assertFalse(ForgeBlockFaceData.resolvesActualState(Blocks.GLASS), "glass");
        assertFalse(ForgeBlockFaceData.resolvesActualState(Blocks.WATER), "water");
        assertFalse(ForgeBlockFaceData.resolvesActualState(Blocks.AIR), "air");
    }

    @Test
    void paneResolvesConnectionsFromNeighbours() {
        Map<IBlockState, Integer> ids = ForgeBlockFaceData.denseStateIds(
                ForgeBlockFaceData.denseStates());
        IBlockState stored = Blocks.GLASS_PANE.getDefaultState();
        assertFalse(stored.getValue(BlockPane.EAST), "the stored projection is the isolated post");

        // Stone on two sides: a pane grows arms toward opaque neighbours.
        MapAccess access = new MapAccess();
        access.set(0, 64, 0, stored);
        access.set(1, 64, 0, Blocks.STONE.getDefaultState());
        access.set(0, 64, 1, Blocks.STONE.getDefaultState());
        IBlockState actual = ForgeSectionScanner.resolveActualState(
                stored, access, new BlockPos(0, 64, 0));
        assertNotSame(stored, actual);
        assertTrue(actual.getValue(BlockPane.EAST), "arm toward the eastern stone");
        assertTrue(actual.getValue(BlockPane.SOUTH), "arm toward the southern stone");
        assertFalse(actual.getValue(BlockPane.NORTH));
        assertFalse(actual.getValue(BlockPane.WEST));
        assertFalse(ids.get(actual).equals(ids.get(stored)),
                "the connected state owns a different row than the post");

        // The control: no neighbours, the resolution is the stored state itself.
        MapAccess empty = new MapAccess();
        empty.set(0, 64, 0, stored);
        assertSame(stored, ForgeSectionScanner.resolveActualState(
                stored, empty, new BlockPos(0, 64, 0)), "an isolated pane stays the post");
    }

    @Test
    void grassResolvesSnowyFromTheBlockAbove() {
        Map<IBlockState, Integer> ids = ForgeBlockFaceData.denseStateIds(
                ForgeBlockFaceData.denseStates());
        IBlockState stored = Blocks.GRASS.getDefaultState();
        assertFalse(stored.getValue(BlockGrass.SNOWY));

        MapAccess access = new MapAccess();
        access.set(0, 64, 0, stored);
        access.set(0, 65, 0, Blocks.SNOW.getDefaultState());
        IBlockState actual = ForgeSectionScanner.resolveActualState(
                stored, access, new BlockPos(0, 64, 0));
        assertTrue(actual.getValue(BlockGrass.SNOWY), "snow above makes the grass snowy");
        assertFalse(ids.get(actual).equals(ids.get(stored)),
                "the snowy state owns a different row than the bare state");

        MapAccess bare = new MapAccess();
        bare.set(0, 64, 0, stored);
        assertSame(stored, ForgeSectionScanner.resolveActualState(
                stored, bare, new BlockPos(0, 64, 0)), "no snow, no change");
    }
}
