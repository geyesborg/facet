package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.ScannedCtmRule;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Joined {@code ctm_overrides} pair rules live in {@code modPairRules}, not the texture-driven
 * {@code stitchedRules}/{@code modRules} tables, but their composed tiles are drawn by the same
 * terrain pass. Pair overrides are state-scoped, so a pair-only pack must report its general
 * pair rules separately from the global rule list, and a face must reach the general path only
 * when its state is bound to that pair (and then keep its original sprite for pair binding).
 */
class CtmModPairRulesGeneralContractTest {
    private static final String BASE = "chisel:blocks/andesite/tiles-large";
    private static final String SHEET = "chisel:blocks/andesite/tiles-large-ctm";
    private static final String PAIR = BASE + "|" + SHEET;
    private static final String OTHER_PAIR = "chisel:blocks/other|chisel:blocks/other-ctm";
    private static final String TILE_PATH = "assets/facet/ctm_mod/pair0/composed0.png";
    private static final String TILE_SPRITE = CtmAtlas.spriteName(
            new ResourceLocation("facet", "ctm_mod/pair0/composed0.png"));
    private static final int ATLAS_SIZE = 1024;

    /** FaceBakery's per-facing corner positions (x, y, z per corner, vertex order). */
    private static final float[][][] FACE_CORNERS = {
            {{0, 0, 1}, {0, 0, 0}, {1, 0, 0}, {1, 0, 1}}, // DOWN
            {{0, 1, 0}, {0, 1, 1}, {1, 1, 1}, {1, 1, 0}}, // UP
            {{1, 1, 0}, {1, 0, 0}, {0, 0, 0}, {0, 1, 0}}, // NORTH
            {{0, 1, 1}, {0, 0, 1}, {1, 0, 1}, {1, 1, 1}}, // SOUTH
            {{0, 1, 0}, {0, 0, 0}, {0, 0, 1}, {0, 1, 1}}, // WEST
            {{1, 1, 1}, {1, 0, 1}, {1, 0, 0}, {1, 1, 0}}, // EAST
    };

    /** The shrunk full-sprite locals in FaceBakery vertex order. */
    private static final float[][] FULL_LOCALS = {
            {0.001f, 0.001f}, {0.001f, 0.999f}, {0.999f, 0.999f}, {0.999f, 0.001f}};

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void clearRules() throws ReflectiveOperationException {
        setRules(List.of(), Map.of(), Map.of());
        statePairs().clear();
    }

    private static void setRules(List<ScannedCtmRule> stitched, Map<String, ScannedCtmRule> mods,
                                 Map<String, ScannedCtmRule> pairs) throws ReflectiveOperationException {
        setStatic("stitchedRules", stitched);
        setStatic("modRules", mods);
        setStatic("modPairRules", pairs);
    }

    private static void setStatic(String name, Object value) throws ReflectiveOperationException {
        var field = CtmAtlas.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(null, value);
    }

    @SuppressWarnings("unchecked")
    private static Map<IBlockState, Map<String, String>> statePairs() throws ReflectiveOperationException {
        var field = CtmAtlas.class.getDeclaredField("statePairs");
        field.setAccessible(true);
        return (Map<IBlockState, Map<String, String>>) field.get(null);
    }

    /** The rule the atlas builds for a joined override pair: the base sprite is its match tile. */
    private static ScannedCtmRule pairRule() {
        var texture = new ModCtmTexture(ModCtmTexture.Type.CTM, BASE, 1, 1,
                List.of(TileRef.sprite(TILE_PATH)));
        return texture.rule(List.of(TileRef.sprite(TILE_PATH)));
    }

    private static TextureAtlasSprite sprite(String name, int iconWidth, int iconHeight, int originX, int originY) {
        // Shadow-free copies: TextureAtlasSprite's own fields include names like iconWidth/height
        // and originX/Y, so a bare reference inside the anonymous subclass would read those
        // superclass fields (0) instead of the captured values.
        final int capturedW = iconWidth;
        final int capturedH = iconHeight;
        final int capturedX = originX;
        final int capturedY = originY;
        return new TextureAtlasSprite(name) {
            @Override
            public int getIconWidth() {
                return capturedW;
            }

            @Override
            public int getIconHeight() {
                return capturedH;
            }

            @Override
            public int getOriginX() {
                return capturedX;
            }

            @Override
            public int getOriginY() {
                return capturedY;
            }

            @Override
            public float getMinU() {
                return capturedX / (float) ATLAS_SIZE;
            }

            @Override
            public float getMaxU() {
                return (capturedX + capturedW) / (float) ATLAS_SIZE;
            }

            @Override
            public float getMinV() {
                return capturedY / (float) ATLAS_SIZE;
            }

            @Override
            public float getMaxV() {
                return (capturedY + capturedH) / (float) ATLAS_SIZE;
            }
        };
    }

    /** A block atlas with the pair's composed tile registered and every other name missing. */
    private static final class FakeAtlas extends TextureMap {
        private final TextureAtlasSprite missing = sprite("missingno", 16, 16, 0, 0);
        private final Map<String, TextureAtlasSprite> sprites = new HashMap<>();

        FakeAtlas(TextureAtlasSprite tile) {
            super("textures");
            sprites.put(TILE_SPRITE, tile);
        }

        @Override
        public TextureAtlasSprite getAtlasSprite(String name) {
            return sprites.getOrDefault(name, missing);
        }

        @Override
        public TextureAtlasSprite getMissingSprite() {
            return missing;
        }
    }

    private static AtlasSpriteIndex index() {
        var sprites = new AtlasSpriteIndex();
        sprites.setAtlasSize(ATLAS_SIZE, ATLAS_SIZE);
        return sprites;
    }

    private static TextureAtlasSprite atlasSprite(String name, int originX, int originY) {
        TextureAtlasSprite sprite = new TextureAtlasSprite(name) {
        };
        sprite.setIconWidth(16);
        sprite.setIconHeight(16);
        sprite.initSprite(ATLAS_SIZE, ATLAS_SIZE, originX, originY, false);
        return sprite;
    }

    private static BakedQuad fullFace(TextureAtlasSprite sprite, int dir) {
        int[] data = new int[28];
        float du = sprite.getMaxU() - sprite.getMinU();
        float dv = sprite.getMaxV() - sprite.getMinV();
        for (int c = 0; c < 4; c++) {
            int base = c * 7;
            data[base] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][0]);
            data[base + 1] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][1]);
            data[base + 2] = Float.floatToRawIntBits(FACE_CORNERS[dir][c][2]);
            data[base + 3] = -1;
            data[base + 4] = Float.floatToRawIntBits(sprite.getMinU() + FULL_LOCALS[c][0] * du);
            data[base + 5] = Float.floatToRawIntBits(sprite.getMinV() + FULL_LOCALS[c][1] * dv);
        }
        return new BakedQuad(data, -1, EnumFacing.VALUES[dir], sprite, true, DefaultVertexFormats.ITEM);
    }

    private static IBakedModel fullCubeModel(TextureAtlasSprite sprite) {
        var faces = new EnumMap<EnumFacing, List<BakedQuad>>(EnumFacing.class);
        for (EnumFacing facing : EnumFacing.VALUES) {
            faces.put(facing, List.of());
        }
        faces.put(EnumFacing.UP, List.of(fullFace(sprite, TerrainDirs.UP)));
        return new SimpleBakedModel(List.of(), faces, true, false, null, null, ItemOverrideList.NONE);
    }

    private static ForgeBlockFaceData.Tables fillFullCube(IBakedModel model, AtlasSpriteIndex sprites,
                                                          IBlockState state,
                                                          Map<String, ScannedCtmRule> generalPairRules) {
        ForgeBlockFaceData.Tables tables = new ForgeBlockFaceData.Tables();
        tables.size = 1;
        tables.allocate();
        tables.ctmGeneralPairRules = generalPairRules;
        ForgeBlockFaceData.fillRow(tables, sprites, 0, state,
                new FloatArrayList(), new IntArrayList(), new IntArrayList(), new FloatArrayList(),
                new IntArrayList(), new ByteArrayList(), new ByteArrayList(), null, unused -> model);
        return tables;
    }

    @Test
    void pairRulesRequiringGeneralReturnsAPairWhoseComposedTileIsLargerThanAnAxisCell()
            throws ReflectiveOperationException {
        var rule = pairRule();
        setRules(List.of(), Map.of(), Map.of(PAIR, rule));
        var rules = CtmAtlas.pairRulesRequiringGeneral(index(),
                () -> new FakeAtlas(sprite(TILE_SPRITE, 32, 32, 0, 0)));
        assertEquals(1, rules.size());
        assertSame(rule, rules.get(PAIR));
        assertTrue(CtmAtlas.rulesRequiringGeneral(index(), () -> {
            throw new AssertionError("pair rules stay out of the global list");
        }).isEmpty());
    }

    @Test
    void pairRulesRequiringGeneralReturnsAPairWhoseComposedTileOriginCellIsOutOfGrid()
            throws ReflectiveOperationException {
        var rule = pairRule();
        setRules(List.of(), Map.of(), Map.of(PAIR, rule));
        var rules = CtmAtlas.pairRulesRequiringGeneral(index(),
                () -> new FakeAtlas(sprite(TILE_SPRITE, 16, 16, -16, 0)));
        assertEquals(1, rules.size());
        assertSame(rule, rules.get(PAIR));
    }

    @Test
    void anAxisAddressablePairStaysOnTheAxisPath() throws ReflectiveOperationException {
        var rule = pairRule();
        setRules(List.of(), Map.of(), Map.of(PAIR, rule));
        var rules = CtmAtlas.pairRulesRequiringGeneral(index(),
                () -> new FakeAtlas(sprite(TILE_SPRITE, 16, 16, 16, 32)));
        assertTrue(rules.isEmpty());
        assertTrue(CtmAtlas.rulesRequiringGeneral(index(),
                () -> new FakeAtlas(sprite(TILE_SPRITE, 16, 16, 16, 32))).isEmpty());
    }

    @Test
    void emptyRuleTablesSkipTheAtlasLookup() throws ReflectiveOperationException {
        setRules(List.of(), Map.of(), Map.of());
        var rules = CtmAtlas.rulesRequiringGeneral(index(), () -> {
            throw new AssertionError("atlas should not be looked up with no rules");
        });
        assertTrue(rules.isEmpty());
        var pairRules = CtmAtlas.pairRulesRequiringGeneral(index(), () -> {
            throw new AssertionError("atlas should not be looked up with no pair rules");
        });
        assertTrue(pairRules.isEmpty());
    }

    @Test
    void pairLookupIgnoresNonPairRulesWithoutTouchingTheAtlas() throws ReflectiveOperationException {
        setRules(List.of(pairRule()), Map.of(), Map.of());
        assertTrue(CtmAtlas.pairRulesRequiringGeneral(index(), () -> {
            throw new AssertionError("atlas should not be looked up with no pair rules");
        }).isEmpty());
    }

    @Test
    void requiresGeneralForStateAppliesAGeneralPairOnlyToTheStateBoundToIt()
            throws ReflectiveOperationException {
        var rule = pairRule();
        Map<String, ScannedCtmRule> pairRules = Map.of(PAIR, rule);
        IBlockState paired = Blocks.STONE.getDefaultState();
        IBlockState plain = Blocks.DIRT.getDefaultState();
        IBlockState otherPair = Blocks.COBBLESTONE.getDefaultState();
        statePairs().put(paired, Map.of(BASE, PAIR));
        statePairs().put(otherPair, Map.of(BASE, OTHER_PAIR));

        assertTrue(CtmAtlas.requiresGeneralForState(List.of(), pairRules, paired,
                "minecraft:stone", BASE, 2));
        assertFalse(CtmAtlas.requiresGeneralForState(List.of(), pairRules, plain,
                "minecraft:dirt", BASE, 2));
        assertFalse(CtmAtlas.requiresGeneralForState(List.of(), pairRules, otherPair,
                "minecraft:cobblestone", BASE, 2));
        assertFalse(CtmAtlas.requiresGeneralForState(List.of(), pairRules, paired,
                "minecraft:stone", "chisel:blocks/other", 2));
    }

    @Test
    void aFullCubeFaceRoutedGeneralByItsBoundPairRecordsItsOriginalSprite()
            throws ReflectiveOperationException {
        var rule = pairRule();
        TextureAtlasSprite base = atlasSprite(BASE, 256, 512);
        IBlockState state = Blocks.STONE.getDefaultState();
        statePairs().put(state, Map.of(BASE, PAIR));
        AtlasSpriteIndex sprites = index();
        IBakedModel model = fullCubeModel(base);

        ForgeBlockFaceData.Tables tables = fillFullCube(model, sprites, state, Map.of(PAIR, rule));

        assertTrue(tables.fullCube[0]);
        assertTrue(tables.faceGeneral[TerrainDirs.UP],
                "the state's bound general pair routes the face to the general pool");
        assertEquals(sprites.indexFor(base), tables.faceTexture[TerrainDirs.UP],
                "the escaping face keeps its original sprite for populateStateRow's pair binding");
        assertEquals(sprites.cellFor(base), tables.faceCell[TerrainDirs.UP]);
        assertEquals(1, tables.generalCount[0]);
    }

    @Test
    void aFullCubeFaceWithAnotherPairStaysOnTheAxisPath() throws ReflectiveOperationException {
        var rule = pairRule();
        TextureAtlasSprite base = atlasSprite(BASE, 256, 512);
        IBlockState state = Blocks.STONE.getDefaultState();
        statePairs().put(state, Map.of(BASE, OTHER_PAIR));
        AtlasSpriteIndex sprites = index();
        IBakedModel model = fullCubeModel(base);

        ForgeBlockFaceData.Tables tables = fillFullCube(model, sprites, state, Map.of(PAIR, rule));

        assertTrue(tables.fullCube[0]);
        assertFalse(tables.faceGeneral[TerrainDirs.UP],
                "another pair on the same base sprite keeps the face on the axis path");
        assertEquals(sprites.indexFor(base), tables.faceTexture[TerrainDirs.UP]);
        assertEquals(0, tables.generalCount[0]);
    }
}
