package org.soutalab.facet.forge.terrain;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Asks a block itself whether it hides the faces between two of its own cells.
 *
 * <p>Vanilla puts that question to {@code shouldSideBeRendered} for every face. Glass-like blocks
 * answer it in their own override, and many of them extend neither {@code BlockBreakable} nor any
 * other shared class (vanilla panes and bars, Chisel's glass), so a class test misses them. The
 * answer is read once per state, when its table row is filled.
 */
final class SameBlockSides {

    /** The stored states tried per block; one with more keeps the identical-state rule only. */
    private static final int MAX_STORED_STATES = 64;

    private SameBlockSides() {
    }

    /** Whether two touching cells of this state hide their shared face, whatever the side. */
    static boolean hiddenBetweenIdentical(IBlockState state) {
        try {
            // An opaque cube already hides every face that touches it.
            return !state.isOpaqueCube() && hiddenAgainst(state, stored(state));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Whether a cell of this state hides its face against every state of its own block. */
    static boolean hiddenBetweenAll(IBlockState state) {
        try {
            Block block = state.getBlock();
            Set<IBlockState> neighbors = new LinkedHashSet<>();
            for (IBlockState valid : block.getBlockState().getValidStates()) {
                neighbors.add(stored(valid));
                if (neighbors.size() > MAX_STORED_STATES) {
                    return false;
                }
            }
            for (IBlockState neighbor : neighbors) {
                if (!hiddenAgainst(state, neighbor)) {
                    return false;
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** The state a world stores for this one: the neighbour a block compares itself with. */
    @SuppressWarnings("deprecation")
    private static IBlockState stored(IBlockState state) {
        Block block = state.getBlock();
        return block.getStateFromMeta(block.getMetaFromState(state));
    }

    /**
     * Whether every side shows against air and hides against {@code neighbor}. A block that hides
     * some sides only (a slab, a path block) is not described by the table's per-state rule.
     */
    private static boolean hiddenAgainst(IBlockState state, IBlockState neighbor) {
        IBlockAccess open = new Surrounded(state, Blocks.AIR.getDefaultState());
        IBlockAccess joined = new Surrounded(state, neighbor);
        for (EnumFacing side : EnumFacing.VALUES) {
            if (!state.shouldSideBeRendered(open, BlockPos.ORIGIN, side)
                    || state.shouldSideBeRendered(joined, BlockPos.ORIGIN, side)) {
                return false;
            }
        }
        return true;
    }

    /** One cell at the origin with the same state everywhere around it. */
    private record Surrounded(IBlockState center, IBlockState around) implements IBlockAccess {

        @Override
        public IBlockState getBlockState(BlockPos pos) {
            return BlockPos.ORIGIN.equals(pos) ? center : around;
        }

        @Override
        public boolean isAirBlock(BlockPos pos) {
            return getBlockState(pos).getBlock() == Blocks.AIR;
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
        public Biome getBiome(BlockPos pos) {
            return Biomes.PLAINS;
        }

        @Override
        public int getStrongPower(BlockPos pos, EnumFacing direction) {
            return 0;
        }

        @Override
        public WorldType getWorldType() {
            return WorldType.DEFAULT;
        }

        @Override
        public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) {
            return fallback;
        }
    }
}
