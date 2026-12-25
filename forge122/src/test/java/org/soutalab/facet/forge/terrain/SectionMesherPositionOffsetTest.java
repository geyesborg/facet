package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.block.Block;
import net.minecraft.block.BlockTallGrass;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IBlockAccess;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.shader.TerrainVertexRequirements;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Vanilla shifts plants a little by position ({@code Block.getOffset}, applied in
 * {@code BlockModelRenderer}). The real table answers for real blocks and the real mesher emits
 * the quads; the block's own {@code getOffset} is the expected value.
 */
class SectionMesherPositionOffsetTest {

    private static final int PLANT = 10;
    private static final int STONE = 1;
    private static final int LAYER = TerrainLayer.SOLID.ordinal();
    private static final float[] CROSS = {0, 0, 0, 0, 1, 0, 1, 1, 1, 1, 0, 1};
    private static final float[] TOP = {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};
    private static final PropertyBool SNOWY = PropertyBool.create("snowy");

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** The real table with its rows filled, as the scanner leaves it for the mesher. */
    private static ForgeBlockFaceData table(IBlockState... states) throws Exception {
        ForgeBlockFaceData data = DynamicModelMeshContractTest.table(states);
        for (int id = 0; id < states.length; id++) {
            data.populateRow(id);
        }
        return data;
    }

    private static SectionMesherTest.Stub stub(IBlockState state, float[] quad, int cullFace) throws Exception {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        SectionMesherTest.Stub.Row row = stub.rows[PLANT];
        row.fullCube = false;
        row.occludes = false;
        row.quads = new float[][]{quad};
        row.quadCullFaces = new int[]{cullFace};
        row.offsetSource = table(state);
        row.offsetState = 0;
        return stub;
    }

    private static WorldSectionSnapshot snapshot(int sectionX, int sectionY, int sectionZ) {
        WorldSectionSnapshot snapshot = new WorldSectionSnapshot();
        snapshot.fill(sectionX, sectionY, sectionZ);
        java.util.Arrays.fill(snapshot.skyLight(), (byte) 15);
        java.util.Arrays.fill(snapshot.blockLight(), (byte) 0);
        return snapshot;
    }

    private static int cell(int x, int y, int z) {
        return WorldSectionSnapshot.index(x + 1, y + 1, z + 1);
    }

    private static MeshBuffers mesh(WorldSectionSnapshot snapshot, BlockFaceData data, MesherOptions options) {
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snapshot, data, options, out);
        return out;
    }

    private static float[] placed(float[] quad, int x, int y, int z, Vec3d offset) {
        float[] expected = new float[12];
        for (int c = 0; c < 4; c++) {
            expected[c * 3] = quad[c * 3] + x + (float) offset.x;
            expected[c * 3 + 1] = quad[c * 3 + 1] + y + (float) offset.y;
            expected[c * 3 + 2] = quad[c * 3 + 2] + z + (float) offset.z;
        }
        return expected;
    }

    private static IBlockState grass() {
        return Blocks.TALLGRASS.getDefaultState().withProperty(BlockTallGrass.TYPE, BlockTallGrass.EnumType.GRASS);
    }

    @Test
    void plantsStandWhereVanillaDrawsThem() throws Exception {
        int[][] sections = {{0, 4, 0}, {-3, 4, 7}, {1200, 0, -1875}};
        IBlockState[] states = {grass(), Blocks.YELLOW_FLOWER.getDefaultState(), Blocks.RED_FLOWER.getDefaultState(),
                Blocks.DOUBLE_PLANT.getDefaultState(), Blocks.DEADBUSH.getDefaultState()};
        for (IBlockState state : states) {
            SectionMesherTest.Stub stub = stub(state, CROSS, -1);
            for (int[] section : sections) {
                // The section corners included: the shifted quad may leave the section.
                for (int[] at : new int[][]{{0, 0, 0}, {15, 15, 15}, {3, 9, 12}, {15, 0, 4}}) {
                    WorldSectionSnapshot snapshot = snapshot(section[0], section[1], section[2]);
                    snapshot.states()[cell(at[0], at[1], at[2])] = PLANT;
                    MeshBuffers out = mesh(snapshot, stub, MesherOptions.PACK_OFF);
                    assertEquals(1, out.generalCount(LAYER));
                    Vec3d offset = state.getOffset(null, new BlockPos(section[0] * 16 + at[0],
                            section[1] * 16 + at[1], section[2] * 16 + at[2]));
                    assertArrayEquals(placed(CROSS, at[0], at[1], at[2], offset),
                            out.generalQuad(LAYER, 0).positions(), 1.0e-5f, state.toString());
                }
            }
        }
    }

    /** Vanilla's numbers themselves: the random is 0 at the origin, the low end of every axis. */
    @Test
    void grassAlsoSinksAndFlowersDoNot() throws Exception {
        float[] out = new float[3];
        ForgeBlockFaceData data = table(grass(), Blocks.YELLOW_FLOWER.getDefaultState());
        data.positionOffset(0, 0, 64, 0, out);
        assertArrayEquals(new float[]{-0.25f, -0.2f, -0.25f}, out, 1.0e-6f);
        data.positionOffset(1, 0, 64, 0, out);
        assertArrayEquals(new float[]{-0.25f, 0.0f, -0.25f}, out, 1.0e-6f);
    }

    @Test
    void perCellModelsAreShiftedToo() throws Exception {
        SectionMesherTest.Stub stub = stub(grass(), CROSS, -1);
        stub.rows[PLANT].quads = new float[0][];
        stub.rows[PLANT].dynamic = true;
        WorldSectionSnapshot snapshot = snapshot(2, 4, 5);
        int index = cell(6, 7, 8);
        snapshot.states()[index] = PLANT;
        snapshot.setDynamicCellQuads(index, new FloatArrayList(CROSS),
                new IntArrayList(new int[]{60, GeneralQuad.packNormal(0, 1, 0), -1, 0xFFFF}),
                new IntArrayList(GeneralQuad.fullSpriteUvPackedCopy()),
                new ByteArrayList(new byte[]{-1}), new ByteArrayList(new byte[]{-1}));
        MeshBuffers out = mesh(snapshot, stub, MesherOptions.PACK_OFF);
        assertEquals(1, out.generalCount(LAYER));
        Vec3d offset = grass().getOffset(null, new BlockPos(2 * 16 + 6, 4 * 16 + 7, 5 * 16 + 8));
        assertArrayEquals(placed(CROSS, 6, 7, 8, offset), out.generalQuad(LAYER, 0).positions(), 1.0e-5f);
    }

    @Test
    void cullingAndLightStayWithTheCell() throws Exception {
        // Grass sinks, so its top face no longer touches the cell boundary; the face must keep the
        // light above the cell and still disappear under a solid block.
        SectionMesherTest.Stub shifted = stub(grass(), TOP, TerrainDirs.UP);
        SectionMesherTest.Stub plain = stub(Blocks.STONE.getDefaultState(), TOP, TerrainDirs.UP);
        WorldSectionSnapshot snapshot = snapshot(0, 4, 0);
        snapshot.states()[cell(0, 8, 0)] = PLANT;
        snapshot.states()[cell(1, 9, 0)] = STONE;
        snapshot.skyLight()[cell(0, 8, 0)] = 0;
        snapshot.skyLight()[cell(0, 9, 0)] = 9;
        snapshot.skyLight()[cell(0, 9, 1)] = 4;
        MeshBuffers a = mesh(snapshot, shifted, MesherOptions.PACK_OFF);
        MeshBuffers b = mesh(snapshot, plain, MesherOptions.PACK_OFF);
        assertEquals(9 * 17, a.generalQuad(LAYER, 0).lightWord());
        assertEquals(b.generalCornerLight(LAYER, 0, 0), a.generalCornerLight(LAYER, 0, 0));
        assertEquals(b.generalCornerLight(LAYER, 0, 1), a.generalCornerLight(LAYER, 0, 1));
        assertNotEquals(b.generalQuad(LAYER, 0).positions()[0], a.generalQuad(LAYER, 0).positions()[0]);

        snapshot.states()[cell(0, 9, 0)] = STONE;
        assertEquals(0, mesh(snapshot, shifted, MesherOptions.PACK_OFF).generalCount(LAYER));
    }

    @Test
    void midBlockPointsFromTheShiftedCornerToTheBlockCentre() throws Exception {
        WorldSectionSnapshot snapshot = snapshot(0, 4, 0);
        snapshot.states()[cell(0, 0, 0)] = PLANT;
        MeshBuffers out = mesh(snapshot, stub(grass(), CROSS, -1), new MesherOptions(
                NativeLeafCulling.Mode.SOLID, true,
                new TerrainVertexRequirements(false, false, false, false, true)));
        // Corner 0 stands at (-0.25, -0.2, -0.25).
        assertEquals(SectionMesher.packMidBlockLocal(-0.25f, -0.2f, -0.25f, 0), out.generalMidBlock(LAYER, 0, 0));
    }

    /** Some mods override {@code getOffset} itself: off for one state, or with no offset type declared. */
    @Test
    void theBlocksOwnAnswerDecides() throws Exception {
        Block block = new Block(Material.PLANTS) {
            @Override
            protected BlockStateContainer createBlockState() {
                return new BlockStateContainer(this, SNOWY);
            }

            @Override
            public int getMetaFromState(IBlockState state) {
                return state.getValue(SNOWY) ? 1 : 0;
            }

            @Override
            public Vec3d getOffset(IBlockState state, IBlockAccess world, BlockPos pos) {
                return state.getValue(SNOWY) ? Vec3d.ZERO
                        : new Vec3d((MathHelper.getCoordinateRandom(pos.getX(), 0, pos.getZ()) & 3) / 16.0 + 0.125, 0, 0);
            }
        };
        IBlockState bare = block.getDefaultState().withProperty(SNOWY, false);
        IBlockState snowy = block.getDefaultState().withProperty(SNOWY, true);
        ForgeBlockFaceData data = table(bare, snowy);
        assertTrue(data.hasPositionOffset(0));
        assertFalse(data.hasPositionOffset(1));
        float[] out = new float[3];
        data.positionOffset(0, 5, 6, 7, out);
        assertEquals((float) bare.getOffset(null, new BlockPos(5, 6, 7)).x, out[0]);
    }

    @Test
    void otherBlocksAndBlocksThatNeedAWorldAreNotShifted() throws Exception {
        Block broken = new Block(Material.PLANTS) {
            @Override
            public Vec3d getOffset(IBlockState state, IBlockAccess world, BlockPos pos) {
                throw new IllegalStateException("needs a real world");
            }
        };
        ForgeBlockFaceData data = table(Blocks.STONE.getDefaultState(),
                Blocks.OAK_FENCE.getDefaultState(), Blocks.AIR.getDefaultState(), broken.getDefaultState());
        for (int state = -1; state <= 4; state++) {
            assertFalse(data.hasPositionOffset(state));
        }
    }
}
