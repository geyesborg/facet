package org.soutalab.facet.forge.terrain;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyInteger;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.bytes.ByteList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.floats.FloatList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntList;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Blocks answer for themselves whether two of their cells hide the face between them. */
class SameBlockSidesTest {

    private static final PropertyInteger VARIATION = PropertyInteger.create("variation", 0, 3);

    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
    }

    /** See-through, not a BlockBreakable, and hides a face only against the same state. */
    private static class ModdedGlass extends Block {
        ModdedGlass() {
            super(Material.GLASS);
        }

        @Override
        protected BlockStateContainer createBlockState() {
            return new BlockStateContainer(this, VARIATION);
        }

        @Override
        public IBlockState getStateFromMeta(int meta) {
            return getDefaultState().withProperty(VARIATION, meta);
        }

        @Override
        public int getMetaFromState(IBlockState state) {
            return state.getValue(VARIATION);
        }

        @Override
        public boolean isOpaqueCube(IBlockState state) {
            return false;
        }

        @Override
        public boolean shouldSideBeRendered(IBlockState state, IBlockAccess world, BlockPos pos, EnumFacing side) {
            return super.shouldSideBeRendered(state, world, pos, side)
                    && world.getBlockState(pos.offset(side)) != state;
        }
    }

    @Test
    void moddedGlassHidesFacesBetweenIdenticalStatesOnly() {
        IBlockState state = new ModdedGlass().getDefaultState();
        assertTrue(SameBlockSides.hiddenBetweenIdentical(state));
        assertFalse(SameBlockSides.hiddenBetweenAll(state));
    }

    @Test
    void panesAndBarsHideFacesWhateverTheState() {
        for (Block block : new Block[]{Blocks.GLASS_PANE, Blocks.STAINED_GLASS_PANE, Blocks.IRON_BARS}) {
            for (IBlockState state : block.getBlockState().getValidStates()) {
                assertTrue(SameBlockSides.hiddenBetweenIdentical(state), state.toString());
                assertTrue(SameBlockSides.hiddenBetweenAll(state), state.toString());
            }
        }
    }

    @Test
    void theProbeAgreesWithTheKnownGlassRules() {
        assertTrue(SameBlockSides.hiddenBetweenIdentical(Blocks.STAINED_GLASS.getDefaultState()));
        assertFalse(SameBlockSides.hiddenBetweenAll(Blocks.STAINED_GLASS.getDefaultState()));
        assertTrue(SameBlockSides.hiddenBetweenAll(Blocks.ICE.getDefaultState()));
    }

    @Test
    void blocksWithoutTheRuleKeepTheirFaces() {
        for (Block block : new Block[]{Blocks.OAK_FENCE, Blocks.STONE_SLAB, Blocks.OAK_STAIRS,
                Blocks.GRASS_PATH, Blocks.TALLGRASS, Blocks.CACTUS, Blocks.STONE, Blocks.CHEST}) {
            assertFalse(SameBlockSides.hiddenBetweenIdentical(block.getDefaultState()), block.toString());
        }
    }

    @Test
    void aBlockThatThrowsKeepsItsFaces() {
        Block broken = new ModdedGlass() {
            @Override
            public boolean shouldSideBeRendered(IBlockState state, IBlockAccess world, BlockPos pos,
                                                EnumFacing side) {
                throw new IllegalStateException("needs a real world");
            }
        };
        assertFalse(SameBlockSides.hiddenBetweenIdentical(broken.getDefaultState()));
        assertFalse(SameBlockSides.hiddenBetweenAll(broken.getDefaultState()));
    }

    @Test
    void theFaceTableRecordsTheAnswer() throws Exception {
        IBlockState glass = new ModdedGlass().getDefaultState();
        IBlockState pane = Blocks.GLASS_PANE.getDefaultState();
        IBlockState joinedPane = pane.withProperty(net.minecraft.block.BlockPane.NORTH, true);
        Object tables = filledRows(glass, pane, joinedPane, Blocks.OAK_FENCE.getDefaultState(),
                Blocks.LEAVES.getDefaultState());
        boolean[] cullsSame = (boolean[]) field(tables, "cullsSame");
        int[] group = (int[]) field(tables, "sameBlockGroup");
        assertTrue(cullsSame[0], "modded glass");
        assertEquals(0, group[0], "modded glass keeps the face when the state differs");
        assertTrue(cullsSame[1] && cullsSame[2], "panes");
        assertNotEquals(0, group[1], "panes hide the face across connection states");
        assertEquals(group[1], group[2], "one block, one group");
        assertFalse(cullsSame[3], "fence");
        assertFalse(cullsSame[4], "leaves follow the leaf-culling option");
    }

    private static Object filledRows(IBlockState... states) throws Exception {
        Class<?> tablesClass = Class.forName("org.soutalab.facet.forge.terrain.ForgeBlockFaceData$Tables");
        Constructor<?> constructor = tablesClass.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object tables = constructor.newInstance();
        Field size = tablesClass.getDeclaredField("size");
        size.setAccessible(true);
        size.set(tables, states.length);
        Method allocate = tablesClass.getDeclaredMethod("allocate");
        allocate.setAccessible(true);
        allocate.invoke(tables);
        Method fillRow = ForgeBlockFaceData.class.getDeclaredMethod("fillRow", tablesClass,
                AtlasSpriteIndex.class, int.class, IBlockState.class, FloatList.class, IntList.class,
                IntList.class, FloatList.class, IntList.class, ByteList.class, ByteList.class,
                Class.forName("org.soutalab.facet.shader.block_rendering.BlockRenderingSettings"));
        fillRow.setAccessible(true);
        for (int id = 0; id < states.length; id++) {
            fillRow.invoke(null, tables, new AtlasSpriteIndex(), id, states[id], new FloatArrayList(),
                    new IntArrayList(), new IntArrayList(), new FloatArrayList(), new IntArrayList(),
                    new ByteArrayList(), new ByteArrayList(), null);
        }
        return tables;
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }
}
