package org.soutalab.facet.forge.terrain;

import com.google.common.base.Predicate;
import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.MultipartBakedModel;
import net.minecraft.client.renderer.block.model.WeightedBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.block.state.IBlockState;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.FaceVariants;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The D11-a candidate A-4 contract for the canonical full-sprite check (candidate A-1):
 * a quad shaped exactly like vanilla FaceBakery's output for a full-cube face - the
 * per-facing corner positions of {@code EnumFaceDirection}'s vertex tables, the
 * {@code BlockFaceUV} vertex assignment {@code (u1,v1), (u1,v2), (u2,v2), (u2,v1)} over
 * the full default rectangle of {@code BlockPart}, and FaceBakery's 0.1% corner pull-in
 * ({@code storeVertexData} interpolates each corner 0.999 toward itself and 0.001 toward
 * the opposite corner, so the baked locals are 0.001 / 0.999, never 0 / 1) - classifies
 * as canonical (axis path) on every facing, while partial rectangles and rotated
 * assignments escape to the general pool per the UV ruling's section 5.3 invariant.
 */
class ForgeBlockFaceDataCanonicalUvTest {

    @BeforeAll
    static void bootstrapRegistries() {
        Bootstrap.register();
    }

    /** FaceBakery's per-facing corner positions (x, y, z per corner, vertex order). */
    private static final float[][][] FACE_CORNERS = {
            {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}}, // DOWN
            {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, // UP
            {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}}, // NORTH
            {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}}, // SOUTH
            {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}}, // WEST
            {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}}, // EAST
    };

    /** The shrunk full-sprite locals in FaceBakery vertex order: (0,0), (0,1), (1,1), (1,0) pulled in by 0.1%. */
    private static final float[][] FULL_LOCALS = {
            {0.001f, 0.001f}, {0.001f, 0.999f}, {0.999f, 0.999f}, {0.999f, 0.001f}};

    /** A 16x16 sprite at atlas offset (256, 512) of a 1024x1024 atlas. */
    private static TextureAtlasSprite sprite() {
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/stone") {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(1024, 1024, 256, 512, false);
        return sprite;
    }

    /** A 256x256 sprite at atlas offset (256, 512) of a 1024x1024 atlas. */
    private static TextureAtlasSprite largeSprite() {
        TextureAtlasSprite sprite = new TextureAtlasSprite("minecraft:blocks/large") {
        };
        sprite.setIconWidth(256);
        sprite.setIconHeight(256);
        sprite.initSprite(1024, 1024, 256, 512, false);
        return sprite;
    }

    /** Builds one quad in FaceBakery's ITEM-format layout: position, shade, UV per corner (7 ints). */
    private static BakedQuad quad(TextureAtlasSprite sprite, int dir, float[][] locals) {
        int[] data = new int[28];
        float du = sprite.getMaxU() - sprite.getMinU();
        float dv = sprite.getMaxV() - sprite.getMinV();
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][0]);
            data[base + 1] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][1]);
            data[base + 2] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][2]);
            data[base + 3] = -1;
            data[base + 4] = Float.floatToRawIntBits(sprite.getMinU() + locals[c][0] * du);
            data[base + 5] = Float.floatToRawIntBits(sprite.getMinV() + locals[c][1] * dv);
        }
        return new BakedQuad(data, -1, EnumFacing.VALUES[dir], sprite, true,
                DefaultVertexFormats.ITEM);
    }

    @Test
    void vanillaFaceBakeryFullCubeFacesClassifyCanonicalOnEveryFacing() {
        TextureAtlasSprite sprite = sprite();
        for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
            assertTrue(ForgeBlockFaceData.hasCanonicalFullSpriteUv(quad(sprite, dir, FULL_LOCALS), dir),
                    "vanilla standard face must stay on the axis path: dir " + dir);
        }
    }

    @Test
    void partialRectangleEscapesToGeneral() {
        TextureAtlasSprite sprite = sprite();
        // The left half of the sprite only (u2 at half width): a partial rectangle.
        float[][] half = {
                {0.001f, 0.001f}, {0.001f, 0.999f}, {0.499f, 0.999f}, {0.499f, 0.001f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, half), TerrainDirs.SOUTH));
        // A rectangle missing one texel at the far edge (15/16 of the sprite).
        float fifteenSixteenths = 15.0f / 16.0f;
        float[][] missing = {
                {0.001f, 0.001f}, {0.001f, 0.999f},
                {fifteenSixteenths, 0.999f}, {fifteenSixteenths, 0.001f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, missing), TerrainDirs.SOUTH),
                "a one-texel defect is far outside the 2e-3 ruling tolerance");
    }

    @Test
    void largeSpriteKeepsTheRulingToleranceEdges() {
        TextureAtlasSprite sprite = largeSprite();
        // The ruling's flat 2e-3 tolerance (orientation ruling section 3.2) is in
        // sprite-normalised units at every sprite size: the 0.001 pull-in of a genuine
        // full face still classifies canonical on a 256px sprite...
        assertTrue(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, FULL_LOCALS), TerrainDirs.SOUTH),
                "a shrunk full face on a 256px sprite stays on the axis path");
        // ...while a rectangle missing exactly one texel at the far edge (a deviation of
        // 1/256 = 0.00391) still escapes. A size-scaled tolerance of the form
        // 0.5/iconSize + 0.002 would reach 0.00395 here and wrongly absorb it - the
        // corner overall audit #29 low-1 caught, and the reason the constant is flat.
        float missingOneTexel = 255.0f / 256.0f;
        float[][] missing = {
                {0.001f, 0.001f}, {0.001f, 0.999f},
                {missingOneTexel, 0.999f}, {missingOneTexel, 0.001f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, missing), TerrainDirs.SOUTH),
                "a one-texel defect on a 256px sprite escapes to the general pool");
    }

    @Test
    void oneTexelInsetEscapesToGeneral() {
        TextureAtlasSprite sprite = sprite();
        // Inset by a full texel on every edge (1/16 in local units): far beyond the
        // ruling's flat 2e-3 tolerance, so the routing invariant still rejects it.
        float inset = 1.0f / 16.0f;
        float[][] insetLocals = {
                {inset, inset}, {inset, 1 - inset}, {1 - inset, 1 - inset}, {1 - inset, inset}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.UP, insetLocals), TerrainDirs.UP));
    }

    @Test
    void rotatedAssignmentEscapesToGeneral() {
        TextureAtlasSprite sprite = sprite();
        // The full-sprite locals rotated one vertex step against the standard assignment.
        float[][] rotated = {
                {0.001f, 0.001f}, {0.999f, 0.001f}, {0.999f, 0.999f}, {0.001f, 0.999f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, rotated), TerrainDirs.SOUTH));
    }

    @Test
    void axisParametrisationAssignmentIsNotTheVanillaStandard() {
        TextureAtlasSprite sprite = sprite();
        // The raw (u = uAxis coord, v = vAxis coord) assignment on the SOUTH face: vanilla's
        // standard runs V backwards there (BlockPart's default rectangle against the
        // EnumFaceDirection corner order), so this form must NOT classify canonical - it is
        // the sideways-log class of non-standard assignment, not the standard form.
        float[][] raw = {
                {0.001f, 0.999f}, {0.001f, 0.001f}, {0.999f, 0.001f}, {0.999f, 0.999f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, raw), TerrainDirs.SOUTH));
        // The same class on UP: the standard there is (a, b), so (a, 1 - b) is a
        // non-standard flip and escapes as well (the ruling's section 4.1 negatives).
        float[][] upFlipped = {
                {0.001f, 0.999f}, {0.001f, 0.001f}, {0.999f, 0.001f}, {0.999f, 0.999f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.UP, upFlipped), TerrainDirs.UP));
    }

    @Test
    void halfTurnRotationEscapesToGeneral() {
        TextureAtlasSprite sprite = sprite();
        // The standard assignment rotated 180 degrees (the glazed-terracotta class).
        float[][] halfTurn = {
                {0.999f, 0.999f}, {0.999f, 0.001f}, {0.001f, 0.001f}, {0.001f, 0.999f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, halfTurn), TerrainDirs.SOUTH));
    }

    @Test
    void threeQuarterTurnRotationEscapesToGeneral() {
        TextureAtlasSprite sprite = sprite();
        // The standard assignment rotated 270 degrees: each corner's (u, v) mapped by
        // (u, v) -> (1 - v, u). Added by name under the D11-a conformance audit's
        // finding low-1 - the 90- and 180-degree pins alone left this rotation unnamed
        // even though the classifier's per-corner check rejects it by the same path.
        float[][] threeQuarterTurn = {
                {0.999f, 0.001f}, {0.001f, 0.001f}, {0.001f, 0.999f}, {0.999f, 0.999f}};
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(
                quad(sprite, TerrainDirs.SOUTH, threeQuarterTurn), TerrainDirs.SOUTH),
                "a 270-degree rotated assignment escapes to the general pool");
    }

    @Test
    void multiQuadFaceEscapesToGeneralAtTheFillRowGate() {
        TextureAtlasSprite sprite = sprite();
        // The routing invariant's fourth category (UV ruling section 5.3): the gate
        // fillRow applies per face. One canonical quad routes to the axis path...
        BakedQuad canonical = quad(sprite, TerrainDirs.SOUTH, FULL_LOCALS);
        assertTrue(ForgeBlockFaceData.faceRoutesToAxis(
                List.of(canonical), TerrainDirs.SOUTH),
                "a single canonical quad face stays on the axis path");
        // ...but a face baked as two quads escapes unconditionally, even when every
        // quad is individually canonical - the packed axis form holds one face.
        assertFalse(ForgeBlockFaceData.faceRoutesToAxis(
                List.of(canonical, canonical), TerrainDirs.SOUTH),
                "a two-quad face escapes to the general pool");
        assertFalse(ForgeBlockFaceData.faceRoutesToAxis(
                List.of(), TerrainDirs.SOUTH),
                "an empty face routes nowhere");
    }

    @Test
    void quadWithoutReadableUvElementEscapesToGeneral() {
        TextureAtlasSprite sprite = sprite();
        net.minecraft.client.renderer.vertex.VertexFormat noUvFormat =
                new net.minecraft.client.renderer.vertex.VertexFormat()
                        .addElement(DefaultVertexFormats.POSITION_3F)
                        .addElement(DefaultVertexFormats.COLOR_4UB)
                        .addElement(DefaultVertexFormats.NORMAL_3B)
                        .addElement(DefaultVertexFormats.PADDING_1B);
        int[] data = new int[20];
        for (int c = 0; c < 4; c++) {
            int base = c * 5;
            data[base] = Float.floatToRawIntBits(FACE_CORNERS[TerrainDirs.SOUTH][c][0]);
            data[base + 1] = Float.floatToRawIntBits(FACE_CORNERS[TerrainDirs.SOUTH][c][1]);
            data[base + 2] = Float.floatToRawIntBits(FACE_CORNERS[TerrainDirs.SOUTH][c][2]);
            data[base + 3] = -1;
            data[base + 4] = 127 << 8;
        }
        BakedQuad noUv = new BakedQuad(data, -1, EnumFacing.SOUTH, sprite, true, noUvFormat);
        assertFalse(ForgeBlockFaceData.hasCanonicalFullSpriteUv(noUv, TerrainDirs.SOUTH),
                "a quad whose UVs cannot be read must escape to the general pool");
    }

    /** A cube whose every face shows the full sprite under one orientation. */
    private static IBakedModel cube(TextureAtlasSprite sprite, int sideOrientation, int horizontalOrientation) {
        // Baked once, as vanilla does: the same quad objects answer every call.
        List<List<BakedQuad>> faces = new ArrayList<>();
        for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
            int orientation = TerrainDirs.axis(dir) == 1 ? horizontalOrientation : sideOrientation;
            float[][] locals = new float[4][2];
            for (int c = 0; c < 4; c++) {
                FaceVariants.orient(orientation, FULL_LOCALS[c][0], FULL_LOCALS[c][1], locals[c]);
            }
            faces.add(List.of(quad(sprite, dir, locals)));
        }
        return new IBakedModel() {
            @Override
            public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
                return side == null ? List.of() : faces.get(side.getIndex());
            }

            @Override
            public ItemCameraTransforms getItemCameraTransforms() {
                return null;
            }

            @Override
            public boolean isAmbientOcclusion() {
                return true;
            }

            @Override
            public boolean isGui3d() {
                return true;
            }

            @Override
            public boolean isBuiltInRenderer() {
                return false;
            }

            @Override
            public TextureAtlasSprite getParticleTexture() {
                return sprite;
            }

            @Override
            public ItemOverrideList getOverrides() {
                return ItemOverrideList.NONE;
            }
        };
    }

    private static int classOf(IBakedModel model, int dir) {
        IBlockState state = new Block(Material.ROCK) {}.getDefaultState();
        return ForgeBlockFaceData.variantClassOf(model, state, dir);
    }

    @Test
    void stoneStyleVariantsAreMirroredOnEveryFace() {
        TextureAtlasSprite sprite = sprite();
        WeightedBakedModel stone = new WeightedBakedModel.Builder()
                .add(cube(sprite, 0, 0), 1).add(cube(sprite, 1, 1), 1)
                .add(cube(sprite, 0, 3), 1).add(cube(sprite, 1, 2), 1).build();
        for (int dir = 0; dir < TerrainDirs.COUNT; dir++) {
            assertEquals(FaceVariants.MIRRORED, classOf(stone, dir), "dir " + dir);
        }
    }

    @Test
    void dirtStyleVariantsTurnTheHorizontalFacesOnly() {
        TextureAtlasSprite sprite = sprite();
        WeightedBakedModel dirt = new WeightedBakedModel.Builder()
                .add(cube(sprite, 0, 0), 1).add(cube(sprite, 0, 5), 1)
                .add(cube(sprite, 0, 3), 1).add(cube(sprite, 0, 6), 1).build();
        assertEquals(FaceVariants.TURNED, classOf(dirt, TerrainDirs.UP));
        assertEquals(FaceVariants.NONE, classOf(dirt, TerrainDirs.SOUTH));
    }

    @Test
    void variantsTheRecordCannotExpressKeepTheFirstVariant() {
        TextureAtlasSprite sprite = sprite();
        WeightedBakedModel uneven = new WeightedBakedModel.Builder()
                .add(cube(sprite, 0, 0), 2).add(cube(sprite, 1, 1), 1)
                .add(cube(sprite, 0, 3), 1).add(cube(sprite, 1, 2), 1).build();
        assertEquals(FaceVariants.NONE, classOf(uneven, TerrainDirs.SOUTH));
        WeightedBakedModel otherSprite = new WeightedBakedModel.Builder()
                .add(cube(sprite, 0, 0), 1).add(cube(largeSprite(), 1, 1), 1)
                .add(cube(sprite, 0, 3), 1).add(cube(sprite, 1, 2), 1).build();
        assertEquals(FaceVariants.NONE, classOf(otherSprite, TerrainDirs.SOUTH));
        assertEquals(FaceVariants.NONE, classOf(cube(sprite, 0, 0), TerrainDirs.SOUTH));
    }

    @Test
    void sixteenTurnsAreOneClass() {
        TextureAtlasSprite sprite = sprite();
        WeightedBakedModel.Builder netherrack = new WeightedBakedModel.Builder();
        for (int v = 0; v < 16; v++) {
            netherrack.add(cube(sprite, FaceVariants.orientation(FaceVariants.TUMBLED, TerrainDirs.SOUTH, v),
                    FaceVariants.orientation(FaceVariants.TUMBLED, TerrainDirs.UP, v)), 1);
        }
        IBakedModel model = netherrack.build();
        assertEquals(FaceVariants.TUMBLED, classOf(model, TerrainDirs.SOUTH));
        assertEquals(FaceVariants.TUMBLED, classOf(model, TerrainDirs.UP));
    }

    private static BlockFaceData.FaceLook[] looksOf(IBakedModel model, int dir) {
        return ForgeBlockFaceData.faceLooksOf(new ForgeBlockFaceData.Tables(), new AtlasSpriteIndex(), model,
                new Block(Material.ROCK) {}.getDefaultState(), dir, ForgeBlockFaceData.variantCount(model));
    }

    @Test
    void weightsSpritesAndTurnsAreListedPerPick() {
        TextureAtlasSprite sprite = sprite();
        TextureAtlasSprite other = new TextureAtlasSprite("minecraft:blocks/other") {
        };
        other.setIconWidth(16);
        other.setIconHeight(16);
        other.initSprite(1024, 1024, 512, 256, false);
        WeightedBakedModel bricks = new WeightedBakedModel.Builder()
                .add(cube(sprite, 0, 0), 2).add(cube(other, 3, 5), 1).build();
        BlockFaceData.FaceLook[] looks = looksOf(bricks, TerrainDirs.SOUTH);
        assertEquals(3, looks.length);
        assertEquals(looks[0], looks[1]);
        assertEquals(0, looks[0].orientation());
        assertEquals(3, looks[2].orientation());
        assertNotEquals(looks[0].texture(), looks[2].texture());
        assertEquals(5, looksOf(bricks, TerrainDirs.UP)[2].orientation());
    }

    @Test
    void variantsThatLookTheSameNeedNoList() {
        TextureAtlasSprite sprite = sprite();
        WeightedBakedModel dirt = new WeightedBakedModel.Builder()
                .add(cube(sprite, 0, 0), 1).add(cube(sprite, 0, 5), 1).build();
        assertSame(ForgeBlockFaceData.ONE_LOOK, looksOf(dirt, TerrainDirs.SOUTH));
        assertEquals(2, looksOf(dirt, TerrainDirs.UP).length);
    }

    @Test
    void multipartModelsRepeatAfterAllTheirParts() {
        TextureAtlasSprite sprite = sprite();
        IBakedModel plain = cube(sprite, 0, 0);
        IBakedModel four = new WeightedBakedModel.Builder().add(plain, 3).add(cube(sprite, 1, 1), 1).build();
        IBakedModel six = new WeightedBakedModel.Builder().add(plain, 5).add(cube(sprite, 1, 1), 1).build();
        Map<Predicate<IBlockState>, IBakedModel> parts = new LinkedHashMap<>();
        parts.put(state -> true, plain);
        parts.put(state -> true, four);
        parts.put(state -> true, six);
        assertEquals(12, ForgeBlockFaceData.variantCount(new MultipartBakedModel(parts)));
        assertEquals(1, ForgeBlockFaceData.variantCount(plain));
        assertEquals(1, ForgeBlockFaceData.variantCount(
                new WeightedBakedModel.Builder().add(plain, 999).add(four, 1).build()));
    }

    @Test
    void generalVariantsShareTheQuadsTheyRepeat() {
        TextureAtlasSprite sprite = sprite();
        IBakedModel a = cube(sprite, 0, 0);
        IBakedModel b = cube(sprite, 1, 1);
        WeightedBakedModel model = new WeightedBakedModel.Builder().add(a, 3).add(b, 2).build();
        IBlockState state = new Block(Material.PLANTS) {}.getDefaultState();
        ForgeBlockFaceData.Tables tables = new ForgeBlockFaceData.Tables();
        tables.size = 1;
        tables.allocate();
        AtlasSpriteIndex sprites = new AtlasSpriteIndex();
        FloatArrayList positions = new FloatArrayList();
        IntArrayList meta = new IntArrayList();
        int first = ForgeBlockFaceData.appendModelQuads(a, state, 0L, sprites, positions, meta, new IntArrayList(),
                new FloatArrayList(), new IntArrayList(), new ByteArrayList(), new ByteArrayList());
        int total = ForgeBlockFaceData.appendOtherVariants(tables, 0, model, state, 5, true, 0x3F, first, sprites,
                positions, meta, new IntArrayList(), new FloatArrayList(), new IntArrayList(),
                new ByteArrayList(), new ByteArrayList());
        assertEquals(12, total, "two different cubes, whatever their weights");
        assertEquals(12 * 12, positions.size());
        assertArrayEquals(new int[]{0, 6, 0, 6, 0, 6, 6, 6, 6, 6}, tables.generalVariants[0]);
    }
}
