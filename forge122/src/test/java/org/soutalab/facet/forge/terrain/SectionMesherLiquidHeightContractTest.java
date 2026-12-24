package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for dynamic liquid-block surface geometry in {@link SectionMesher}: vanilla
 * {@code BlockLiquid} (water/lava, still/flowing/falling) and Forge {@code BlockFluidBase}
 * states synthesise their top and side quads from neighbour fluid levels rather than emitting
 * the 1&times;1&times;1 missing-model / fallback cube.
 */
class SectionMesherLiquidHeightContractTest {

    private static final int STONE = 1;
    private static final int WATER_0 = 9;
    private static final int WATER_1 = 10;
    private static final int WATER_2 = 11;
    private static final int WATER_7 = 12;
    private static final int WATER_FALLING = 13;
    private static final int LAVA_0 = 14;
    private static final int MOD_FLUID = 15;

    private static final int TRANSLUCENT = TerrainLayer.TRANSLUCENT.ordinal();
    private static final int SOLID = TerrainLayer.SOLID.ordinal();

    private static final class FluidStub implements BlockFaceData {
        private final SectionMesherTest.Stub base = new SectionMesherTest.Stub();
        final float[] heights = new float[20];
        final boolean[] fullLevels = new boolean[20];
        final boolean[] solidMaterials = new boolean[20];
        final int[] alphas = new int[20];
        final int[] emissions = new int[20];
        final int[] colors = new int[20];

        FluidStub() {
            Arrays.fill(alphas, 255);
            Arrays.fill(colors, 0xFFFFFF);
            solidMaterials[STONE] = true;

            configureLiquid(WATER_0, 1, TRANSLUCENT, 0, 20, 21, 0, 255);
            configureLiquid(WATER_1, 1, TRANSLUCENT, 1, 20, 21, 0, 255);
            configureLiquid(WATER_2, 1, TRANSLUCENT, 2, 20, 21, 0, 255);
            configureLiquid(WATER_7, 1, TRANSLUCENT, 7, 20, 21, 0, 255);
            configureLiquid(WATER_FALLING, 1, TRANSLUCENT, 8, 20, 21, 0, 255);
            configureLiquid(LAVA_0, 2, SOLID, 0, 30, 31, 15, 255);
            configureLiquid(MOD_FLUID, 3, TRANSLUCENT, 0, 40, 41, 0, 0x80);
        }

        private void configureLiquid(int id, int group, int layer, int level,
                                     int stillTex, int flowTex, int emission, int alpha) {
            SectionMesherTest.Stub.Row row = base.rows[id];
            row.fullCube = false;
            row.occludes = false;
            row.cullsSame = true;
            row.liquid = true;
            row.liquidGroup = group;
            row.layer = layer;
            row.texture = stillTex;
            emissions[id] = emission;
            heights[id] = ForgeBlockFaceData.fluidHeightForClassicLevel(level);
            fullLevels[id] = ForgeBlockFaceData.isClassicFullLevel(level);
            alphas[id] = alpha;
        }

        @Override public boolean isAir(int state) { return base.isAir(state); }
        @Override public boolean isFullCube(int state) { return base.isFullCube(state); }
        @Override public boolean occludes(int state, int dir) { return base.occludes(state, dir); }
        @Override public boolean cullsSameState(int state) { return base.cullsSameState(state); }
        @Override public int sameBlockCullGroup(int state) { return base.sameBlockCullGroup(state); }
        @Override public int liquidMaterialGroup(int state) { return base.liquidMaterialGroup(state); }
        @Override public int layer(int state) { return base.layer(state); }
        @Override public int faceCell(int state, int dir) { return base.faceCell(state, dir); }
        @Override public void spriteRect(int textureIndex, float[] out) { base.spriteRect(textureIndex, out); }
        @Override public int faceTintIndex(int state, int dir) { return base.faceTintIndex(state, dir); }
        @Override public boolean faceEscapesToGeneral(int state, int dir) { return base.faceEscapesToGeneral(state, dir); }
        @Override public boolean isLeaves(int state) { return base.isLeaves(state); }
        @Override public boolean isLiquid(int state) { return base.isLiquid(state); }
        @Override public boolean isSideSolid(int state, int dir) { return base.isSideSolid(state, dir); }
        @Override public boolean noGreedyWhenPack(int state) { return base.noGreedyWhenPack(state); }
        @Override public short mcEntityId(int state) { return base.mcEntityId(state); }
        @Override public int lightValue(int state) { return state >= 0 && state < emissions.length ? emissions[state] : 0; }
        @Override public float aoLightValue(int state) { return base.aoLightValue(state); }
        @Override public boolean isTranslucent(int state) { return base.isTranslucent(state); }
        @Override public int generalQuadCount(int state) { return base.generalQuadCount(state); }
        @Override public void readGeneralQuad(int state, int quadIndex, ModelQuadView out) { base.readGeneralQuad(state, quadIndex, out); }

        @Override
        public int faceTexture(int state, int dir) {
            if (heights[state] > 0.0f) {
                int baseTex = base.rows[state].texture;
                return (dir == TerrainDirs.UP || dir == TerrainDirs.DOWN) ? baseTex : baseTex + 1;
            }
            return base.faceTexture(state, dir);
        }

        @Override
        public float fluidHeight(int state) {
            return heights[state];
        }

        @Override
        public boolean isFluidFullLevel(int state) {
            return fullLevels[state];
        }

        @Override
        public boolean isSolidMaterial(int state) {
            return solidMaterials[state];
        }

        @Override
        public int fluidColor(int state) {
            return colors[state];
        }

        @Override
        public int fluidAlpha(int state) {
            return alphas[state];
        }
    }

    private static WorldSectionSnapshot snapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        Arrays.fill(snap.skyLight(), (byte) 15);
        Arrays.fill(snap.blockLight(), (byte) 0);
        Arrays.fill(snap.tintRgb(), WorldSectionSnapshot.NO_TINT);
        return snap;
    }

    private static void set(WorldSectionSnapshot snap, int x, int y, int z, int state) {
        snap.states()[WorldSectionSnapshot.index(x + 1, y + 1, z + 1)] = state;
    }

    private static MeshBuffers mesh(WorldSectionSnapshot snap, BlockFaceData data) {
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, data, MesherOptions.PACK_OFF, out);
        return out;
    }

    private static GeneralQuad findQuadByNormal(MeshBuffers out, int layer, int nx, int ny, int nz) {
        int packed = GeneralQuad.packNormal(nx, ny, nz);
        for (int i = 0; i < out.generalCount(layer); i++) {
            GeneralQuad q = out.generalQuad(layer, i);
            if (q.normalPacked() == packed) {
                return q;
            }
        }
        return null;
    }

    /** A sheet of still water over the whole section, going on into the next column or not. */
    private static MeshBuffers sheet(boolean nextColumnLoaded) {
        WorldSectionSnapshot snap = snapshot();
        for (int x = -1; x <= (nextColumnLoaded ? 16 : 15); x++) {
            for (int z = -1; z <= 16; z++) {
                set(snap, x, 8, z, WATER_0);
            }
        }
        return mesh(snap, new FluidStub());
    }

    private static float lowestTopCorner(MeshBuffers out) {
        int up = GeneralQuad.packNormal(0, 1, 0);
        float lowest = Float.MAX_VALUE;
        for (int i = 0; i < out.generalCount(TRANSLUCENT); i++) {
            GeneralQuad quad = out.generalQuad(TRANSLUCENT, i);
            for (int c = 0; c < 4 && quad.normalPacked() == up; c++) {
                lowest = Math.min(lowest, quad.cornerY(c));
            }
        }
        return lowest;
    }

    /** Why such a section has to be meshed again: its border sits lower than the one its neighbour will draw. */
    @Test
    void aMissingNextColumnLowersTheWaterAtTheBorderAndIsReported() {
        assertEquals(8.0f + 8.0f / 9.0f - 0.001f, lowestTopCorner(sheet(true)), 1e-4f);
        MeshBuffers dipped = sheet(false);
        assertTrue(lowestTopCorner(dipped) < 8.83f, "corner at " + lowestTopCorner(dipped));
        assertTrue(dipped.liquidAtEdge());
    }

    @Test
    void waterInsideTheSectionIsNotReportedAsAtTheEdge() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER_0);
        assertFalse(mesh(snap, new FluidStub()).liquidAtEdge());
    }

    @Test
    void waterSourceInStoneBasinRendersBelowFullBlockHeight() {
        WorldSectionSnapshot snap = snapshot();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                set(snap, 8 + dx, 8, 8 + dz, STONE);
            }
        }
        set(snap, 8, 8, 8, WATER_0);
        set(snap, 8, 7, 8, STONE);

        MeshBuffers out = mesh(snap, new FluidStub());
        assertEquals(1, out.generalCount(TRANSLUCENT),
                "surrounded by stone on 5 sides, only the UP face renders");
        GeneralQuad top = out.generalQuad(TRANSLUCENT, 0);
        float expected = 8.0f + (8.0f / 9.0f) - 0.001f;
        for (int c = 0; c < 4; c++) {
            assertEquals(expected, top.cornerY(c), 1e-4f,
                    "still water surface sits at 8/9 - 0.001, never at full-block 1.0");
        }
    }

    /** Thaumcraft's liquid death and Advanced Rocketry's oxygen: grey textures coloured by the fluid itself. */
    @Test
    void aFluidsOwnColourReachesItsFacesAndMultipliesTheResolvedTint() {
        FluidStub data = new FluidStub();
        data.colors[MOD_FLUID] = 0xF00080;
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, MOD_FLUID);
        MeshBuffers out = mesh(snap, data);
        assertEquals(6, out.generalCount(TRANSLUCENT));
        for (int q = 0; q < 6; q++) {
            assertEquals(SectionMesher.tintFlags(0xF00080), out.generalQuad(TRANSLUCENT, q).flags());
        }

        snap.tintRgb()[WorldSectionSnapshot.index(9, 9, 9)] = 0x80FFFF;
        assertEquals(SectionMesher.tintFlags(0x780080), mesh(snap, data).generalQuad(TRANSLUCENT, 0).flags());

        // A rising gas has no surface of its own: its model's quads take the general path.
        data.heights[MOD_FLUID] = 0.0f;
        data.base.rows[MOD_FLUID].quads = new float[][] {new float[12]};
        snap.tintRgb()[WorldSectionSnapshot.index(9, 9, 9)] = WorldSectionSnapshot.NO_TINT;
        assertEquals(SectionMesher.tintFlags(0xF00080), mesh(snap, data).generalQuad(TRANSLUCENT, 0).flags());
    }

    @Test
    void isolatedLavaSourceInAirPullsCornersDownLikeVanilla() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, LAVA_0);

        MeshBuffers out = mesh(snap, new FluidStub());
        assertEquals(6, out.generalCount(SOLID), "isolated lava emits all 6 faces");
        GeneralQuad top = findQuadByNormal(out, SOLID, 0, 1, 0);
        // Vanilla: 1 source cell (weight 11, air 1/9) + 3 air cells (weight 1, air 1.0)
        // -> 1 - (11/9 + 3) / 14 = 88 / 126.
        float expectedCorner = 1.0f - ((11.0f / 9.0f) + 3.0f) / 14.0f;
        for (int c = 0; c < 4; c++) {
            assertEquals(8.0f + expectedCorner - 0.001f, top.cornerY(c), 1e-4f);
        }
        GeneralQuad north = findQuadByNormal(out, SOLID, 0, 0, -1);
        assertEquals(8.0f, north.cornerY(0), 1e-4f);
        assertEquals(8.0f, north.cornerY(1), 1e-4f);
        assertEquals(8.0f + expectedCorner, north.cornerY(2), 1e-4f);
        assertEquals(8.0f + expectedCorner, north.cornerY(3), 1e-4f);
    }

    @Test
    void flowingWaterSlopesDownAcrossLevelsAndMatchesSharedCorners() {
        WorldSectionSnapshot snap = snapshot();
        // Stone channel along +X (z = 7 and z = 9 are stone walls, y = 7 is stone floor).
        for (int x = 6; x <= 12; x++) {
            set(snap, x, 7, 8, STONE);
            set(snap, x, 8, 7, STONE);
            set(snap, x, 8, 9, STONE);
        }
        set(snap, 7, 8, 8, STONE);
        set(snap, 8, 8, 8, WATER_0);
        set(snap, 9, 8, 8, WATER_1);
        set(snap, 10, 8, 8, WATER_2);
        set(snap, 11, 8, 8, WATER_7);

        MeshBuffers out = mesh(snap, new FluidStub());
        // Collect UP quads by cell X.
        float[] westY = new float[4];
        float[] eastY = new float[4];
        int upNormal = GeneralQuad.packNormal(0, 1, 0);
        for (int i = 0; i < out.generalCount(TRANSLUCENT); i++) {
            GeneralQuad q = out.generalQuad(TRANSLUCENT, i);
            if (q.normalPacked() != upNormal) {
                continue;
            }
            int cellX = Math.round(q.cornerX(0));
            int idx = cellX - 8;
            if (idx >= 0 && idx < 4) {
                westY[idx] = q.cornerY(0);
                eastY[idx] = q.cornerY(3);
            }
        }
        assertTrue(westY[0] > eastY[0], "source cell slopes gently toward flowing neighbour");
        assertEquals(eastY[0], westY[1], 1e-5f, "shared corner between level 0 and level 1 is seamless");
        assertEquals(eastY[1], westY[2], 1e-5f, "shared corner between level 1 and level 2 is seamless");
        assertEquals(eastY[2], westY[3], 1e-5f, "shared corner between level 2 and level 7 is seamless");
        assertTrue(eastY[3] < 8.15f, "far end of level 7 stream slopes near the cell floor");
    }

    @Test
    void stackedWaterSpansFullHeightWithZeroVerticalGap() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER_0);
        set(snap, 8, 9, 8, WATER_FALLING);

        MeshBuffers out = mesh(snap, new FluidStub());
        assertEquals(10, out.generalCount(TRANSLUCENT),
                "internal horizontal faces between stacked water cells are culled");
        int northNormal = GeneralQuad.packNormal(0, 0, -1);
        GeneralQuad lowerNorth = null;
        for (int i = 0; i < out.generalCount(TRANSLUCENT); i++) {
            GeneralQuad q = out.generalQuad(TRANSLUCENT, i);
            if (q.normalPacked() == northNormal && Math.round(q.cornerY(0)) == 8) {
                lowerNorth = q;
            }
        }
        assertTrue(lowerNorth != null, "lower cell emits its north side face");
        assertEquals(9.0f, lowerNorth.cornerY(2), 1e-5f,
                "same liquid above pins the lower cell's top corners to 1.0");
        assertEquals(9.0f, lowerNorth.cornerY(3), 1e-5f);
    }

    @Test
    void liquidUnderOpaqueCeilingKeepsTopFaceAndOwnCellLight() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, LAVA_0);
        set(snap, 8, 9, 8, STONE);
        // Stone ceiling cell has zero light; lava cell has block light 15.
        int stoneIdx = WorldSectionSnapshot.index(9, 10, 9);
        int lavaIdx = WorldSectionSnapshot.index(9, 9, 9);
        snap.skyLight()[stoneIdx] = 0;
        snap.blockLight()[stoneIdx] = 0;
        snap.skyLight()[lavaIdx] = 0;
        snap.blockLight()[lavaIdx] = 15;

        MeshBuffers out = mesh(snap, new FluidStub());
        GeneralQuad top = findQuadByNormal(out, SOLID, 0, 1, 0);
        assertTrue(top != null, "liquid UP face survives under an opaque ceiling");
        assertEquals(15 * 17, (top.lightWord() >> 8) & 0xFF,
                "UP face under an occluding ceiling samples the liquid cell's own light");
    }

    @Test
    void waterUpFaceUnderOpenAirSamplesCellAboveLight() {
        // The UP face takes the unattenuated light of the cell above the surface:
        // sampling the water cell's own raw sky (12, attenuated by the liquid's
        // light opacity) rendered the surface at ~0.55x vanilla uniformly
        // (q-facet-v040-1351 above-water control). DOWN samples blockPosIn.down()
        // and horizontal sides sample their facing neighbour.
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER_0);
        int waterIdx = WorldSectionSnapshot.index(9, 9, 9);
        int aboveIdx = WorldSectionSnapshot.index(9, 10, 9);
        int belowIdx = WorldSectionSnapshot.index(9, 8, 9);
        int northIdx = WorldSectionSnapshot.index(9, 9, 8);
        snap.skyLight()[waterIdx] = 12;
        snap.blockLight()[waterIdx] = 3;
        snap.skyLight()[aboveIdx] = 15;
        snap.blockLight()[aboveIdx] = 0;
        snap.skyLight()[belowIdx] = 6;
        snap.blockLight()[belowIdx] = 2;
        snap.skyLight()[northIdx] = 9;
        snap.blockLight()[northIdx] = 4;

        MeshBuffers out = mesh(snap, new FluidStub());
        int upNormal = GeneralQuad.packNormal(0, 1, 0);
        int upIndex = -1;
        for (int q = 0; q < out.generalCount(TRANSLUCENT); q++) {
            if (out.generalQuad(TRANSLUCENT, q).normalPacked() == upNormal) {
                upIndex = q;
                break;
            }
        }
        assertTrue(upIndex >= 0, "water UP face emits under open air");
        GeneralQuad top = out.generalQuad(TRANSLUCENT, upIndex);
        assertEquals(15 * 17, top.lightWord() & 0xFF,
                "UP face under air must sample the sky light above the surface (15), not the water cell's attenuated 12");
        assertEquals(0, (top.lightWord() >> 8) & 0xFF,
                "UP face under air must sample the block light above the surface");
        for (int c = 0; c < 4; c++) {
            int word = out.generalCornerLight(TRANSLUCENT, upIndex, c >> 1);
            int field = (word >> ((c & 1) * 16)) & 0xFFFF;
            assertEquals(15 * 4, field & 63, "corner " + c + " sky sum is 4x cell above");
            assertEquals(0, (field >> 6) & 63, "corner " + c + " block sum is 4x cell above");
            assertEquals(15, (field >> 12) & 15, "corner " + c + " AO step is flat unoccluded (15)");
        }

        GeneralQuad down = findQuadByNormal(out, TRANSLUCENT, 0, -1, 0);
        assertTrue(down != null, "water DOWN face emits over air");
        assertEquals(6 * 17, down.lightWord() & 0xFF, "DOWN face samples blockPosIn.down() sky light");
        assertEquals(2 * 17, (down.lightWord() >> 8) & 0xFF, "DOWN face samples blockPosIn.down() block light");

        GeneralQuad north = findQuadByNormal(out, TRANSLUCENT, 0, 0, -1);
        assertTrue(north != null, "water NORTH face emits into air");
        assertEquals(9 * 17, north.lightWord() & 0xFF, "side face samples neighbour sky light");
        assertEquals(4 * 17, (north.lightWord() >> 8) & 0xFF, "side face samples neighbour block light");
    }

    @Test
    void waterUpFaceInStoneBasinKeepsUnoccludedFlatAboveCellLight() {
        // UP light sampling from ni (air above) must keep flat unoccluded corners
        // so opaque walls at the water's own y-level do not cast smooth AO shadows
        // onto the water surface (vanilla BlockFluidRenderer applies no corner AO).
        WorldSectionSnapshot snap = snapshot();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                set(snap, 8 + dx, 8, 8 + dz, STONE);
                int idx = WorldSectionSnapshot.index(9 + dx, 9, 9 + dz);
                snap.skyLight()[idx] = 0;
                snap.blockLight()[idx] = 0;
            }
        }
        set(snap, 8, 8, 8, WATER_0);
        set(snap, 8, 7, 8, STONE);
        int waterIdx = WorldSectionSnapshot.index(9, 9, 9);
        snap.skyLight()[waterIdx] = 12;
        snap.blockLight()[waterIdx] = 0;

        MeshBuffers out = mesh(snap, new FluidStub());
        assertEquals(1, out.generalCount(TRANSLUCENT));
        GeneralQuad top = out.generalQuad(TRANSLUCENT, 0);
        assertEquals(15 * 17, top.lightWord() & 0xFF);
        for (int c = 0; c < 4; c++) {
            int word = out.generalCornerLight(TRANSLUCENT, 0, c >> 1);
            int field = (word >> ((c & 1) * 16)) & 0xFFFF;
            assertEquals(15 * 4, field & 63, "corner " + c + " sky sum stays 4x cell above");
            assertEquals(15, (field >> 12) & 15,
                    "stone walls flanking the water cell must not darken the UP face with smooth AO");
        }
    }

    @Test
    void moddedFluidPreservesBakedAlphaAndLiquidTint() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, MOD_FLUID);
        snap.tintRgb()[WorldSectionSnapshot.index(9, 9, 9)] = 0x3366AA;

        MeshBuffers out = mesh(snap, new FluidStub());
        assertEquals(6, out.generalCount(TRANSLUCENT));
        GeneralQuad top = findQuadByNormal(out, TRANSLUCENT, 0, 1, 0);
        assertEquals(0x80, top.alpha(), "baked fluid alpha survives into synthesised liquid quads");
        assertEquals(SectionMesher.tintFlags(0x3366AA), top.flags(),
                "resolved liquid tint applies unconditionally");
    }

    @Test
    void forgeBlockFaceDataLevelHeightFormulasMatchVanillaAndForge() {
        assertEquals(8.0f / 9.0f, ForgeBlockFaceData.fluidHeightForClassicLevel(0), 1e-6f);
        assertEquals(7.0f / 9.0f, ForgeBlockFaceData.fluidHeightForClassicLevel(1), 1e-6f);
        assertEquals(1.0f / 9.0f, ForgeBlockFaceData.fluidHeightForClassicLevel(7), 1e-6f);
        assertEquals(8.0f / 9.0f, ForgeBlockFaceData.fluidHeightForClassicLevel(8), 1e-6f);
        assertEquals(8.0f / 9.0f, ForgeBlockFaceData.fluidHeightForClassicLevel(15), 1e-6f);

        assertTrue(ForgeBlockFaceData.isClassicFullLevel(0));
        assertFalse(ForgeBlockFaceData.isClassicFullLevel(1));
        assertFalse(ForgeBlockFaceData.isClassicFullLevel(7));
        assertTrue(ForgeBlockFaceData.isClassicFullLevel(8));

        assertEquals((1.0f / 8.0f) * (8.0f / 9.0f),
                ForgeBlockFaceData.fluidHeightForFiniteLevel(0, 7), 1e-6f);
        assertEquals(8.0f / 9.0f,
                ForgeBlockFaceData.fluidHeightForFiniteLevel(7, 7), 1e-6f);
    }

    @Test
    void waterUpFaceCulledUnderContinuousOpaqueCeiling() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER_0);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                set(snap, 8 + dx, 9, 8 + dz, STONE);
            }
        }

        MeshBuffers out = mesh(snap, new FluidStub());
        assertEquals(5, out.generalCount(TRANSLUCENT),
                "3x3 opaque ceiling suppresses UP quad; 4 sides + DOWN remain");
        assertTrue(findQuadByNormal(out, TRANSLUCENT, 0, 1, 0) == null,
                "no UP quad emitted when BlockLiquid.shouldRenderSides(pos.up()) is false");
    }

    @Test
    void waterUpFaceKeptUnderIsolatedOpaqueBlockOrCeilingHole() {
        // Isolated opaque block directly above: surrounding 8 cells are air -> UP kept.
        WorldSectionSnapshot isolated = snapshot();
        set(isolated, 8, 8, 8, WATER_0);
        set(isolated, 8, 9, 8, STONE);
        MeshBuffers outIsolated = mesh(isolated, new FluidStub());
        assertEquals(6, outIsolated.generalCount(TRANSLUCENT));
        assertTrue(findQuadByNormal(outIsolated, TRANSLUCENT, 0, 1, 0) != null,
                "single opaque block above water keeps UP quad");

        // 3x3 opaque ceiling with one air hole at corner -> UP kept.
        WorldSectionSnapshot holed = snapshot();
        set(holed, 8, 8, 8, WATER_0);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == -1 && dz == -1) {
                    continue;
                }
                set(holed, 8 + dx, 9, 8 + dz, STONE);
            }
        }
        MeshBuffers outHoled = mesh(holed, new FluidStub());
        assertEquals(6, outHoled.generalCount(TRANSLUCENT));
        assertTrue(findQuadByNormal(outHoled, TRANSLUCENT, 0, 1, 0) != null,
                "ceiling with non-full-cube hole in 3x3 keeps UP quad");

        // 3x3 ceiling where one cell is glass-like (fullCube=true, occludes=false) -> UP kept.
        FluidStub glassStub = new FluidStub();
        int glass = 2;
        glassStub.base.rows[glass].fullCube = true;
        glassStub.base.rows[glass].occludes = false;
        WorldSectionSnapshot withGlass = snapshot();
        set(withGlass, 8, 8, 8, WATER_0);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                set(withGlass, 8 + dx, 9, 8 + dz, (dx == 1 && dz == 1) ? glass : STONE);
            }
        }
        MeshBuffers outGlass = mesh(withGlass, glassStub);
        assertEquals(6, outGlass.generalCount(TRANSLUCENT));
        assertTrue(findQuadByNormal(outGlass, TRANSLUCENT, 0, 1, 0) != null,
                "non-opaque fullCube (glass/leaves) in 3x3 keeps UP quad");
    }

    @Test
    void waterUpFaceCulledWhenCeilingNeighborsAreOpaqueOrSameLiquid() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER_0);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                set(snap, 8 + dx, 9, 8 + dz, (dx == 1 && dz == 0) ? WATER_0 : STONE);
            }
        }

        MeshBuffers out = mesh(snap, new FluidStub());
        // The neighbour WATER_0 at (9,9,8) emits its own UP quad at y > 9; the cell at (8,8,8)
        // must not emit an UP quad (which would sit at y in [8, 9]).
        boolean lowerCellHasUp = false;
        for (int q = 0; q < out.generalCount(TRANSLUCENT); q++) {
            GeneralQuad quad = out.generalQuad(TRANSLUCENT, q);
            int nx = (byte) (quad.normalPacked() & 0xFF);
            int ny = (byte) ((quad.normalPacked() >> 8) & 0xFF);
            int nz = (byte) ((quad.normalPacked() >> 16) & 0xFF);
            if (nx == 0 && ny > 0 && nz == 0 && quad.cornerY(0) <= 9.0f) {
                lowerCellHasUp = true;
            }
        }
        assertFalse(lowerCellHasUp,
                "same-material liquid in 3x3 around opaque ceiling does not trigger underside");
    }

    // ---- Fluids logged inside blocks (Fluidlogged API) ----

    /** A host that covers none of its sides, like a fence. */
    private static final int FENCE = 3;

    private static void logWater(WorldSectionSnapshot snap, int x, int y, int z, int host) {
        int index = WorldSectionSnapshot.index(x + 1, y + 1, z + 1);
        snap.states()[index] = host;
        snap.setFluid(index, WATER_0, WorldSectionSnapshot.NO_TINT);
    }

    private static float highest(MeshBuffers out) {
        float top = 0.0f;
        for (int i = 0; i < out.generalCount(TRANSLUCENT); i++) {
            for (int c = 0; c < 4; c++) {
                top = Math.max(top, out.generalQuad(TRANSLUCENT, i).cornerY(c));
            }
        }
        return top;
    }

    @Test
    void loggedFluidDrawsTheShapeOfTheLiquidBlock() {
        WorldSectionSnapshot block = snapshot();
        block.states()[WorldSectionSnapshot.index(9, 9, 9)] = WATER_0;
        WorldSectionSnapshot logged = snapshot();
        logWater(logged, 8, 8, 8, FENCE);
        assertEquals(6, mesh(logged, new FluidStub()).generalCount(TRANSLUCENT));
        assertEquals(highest(mesh(block, new FluidStub())), highest(mesh(logged, new FluidStub())));
    }

    @Test
    void loggedFluidJoinsTheWaterAroundIt() {
        WorldSectionSnapshot snap = snapshot();
        logWater(snap, 7, 8, 8, FENCE);
        logWater(snap, 8, 8, 8, FENCE);
        snap.states()[WorldSectionSnapshot.index(10, 9, 9)] = WATER_1;
        assertEquals(14, mesh(snap, new FluidStub()).generalCount(TRANSLUCENT),
                "three cells in a row share two borders, which draw no face from either side");
    }

    @Test
    void waterJoinsAFluidLoggedAcrossTheSectionBorder() {
        WorldSectionSnapshot snap = snapshot();
        snap.states()[WorldSectionSnapshot.index(16, 9, 9)] = WATER_0;
        logWater(snap, 16, 8, 8, FENCE);
        assertEquals(5, mesh(snap, new FluidStub()).generalCount(TRANSLUCENT));
    }

    @Test
    void loggedFluidDrawsNoFaceItsHostCovers() {
        WorldSectionSnapshot snap = snapshot();
        logWater(snap, 8, 8, 8, STONE);
        assertEquals(0, mesh(snap, new FluidStub()).generalCount(TRANSLUCENT));
    }
}
