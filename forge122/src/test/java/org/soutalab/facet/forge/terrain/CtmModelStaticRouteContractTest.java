package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.block.model.WeightedBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import team.chisel.ctm.client.model.AbstractCTMBakedModel;
import team.chisel.ctm.client.model.ModelCTM;
import team.chisel.ctm.client.texture.render.TextureNormal;

/**
 * Which CTM mod models Facet draws on the static route, and with what light
 * ({@link CtmAtlas#staticCtmParent}). CTM 1.0.2.31 keeps a texture for every sprite of its model,
 * a {@code TextureNormal} for a sprite without a CTM section, and draws that sprite unchanged; a
 * glowing texture bakes its light into the quads. Twilight Forest's castle rune brick is such a
 * model: a plain brick under a glowing rune.
 */
class CtmModelStaticRouteContractTest {
    private static final String BRICK = "twilightforest:blocks/castleblock_brick";
    private static final String RUNE = "twilightforest:blocks/castleblock_magic_0";
    private static final String OTHER_RUNE = "twilightforest:blocks/castleblock_magic_1";

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void clear() throws ReflectiveOperationException {
        modTextures(Map.of());
    }

    private static void modTextures(Map<String, Boolean> known) throws ReflectiveOperationException {
        var field = CtmAtlas.class.getDeclaredField("modTextures");
        field.setAccessible(true);
        field.set(null, known);
        boundMods(known.entrySet().stream().filter(Map.Entry::getValue)
                .map(Map.Entry::getKey).collect(java.util.stream.Collectors.toSet()));
    }

    private static void boundMods(java.util.Set<String> bound) throws ReflectiveOperationException {
        var field = CtmAtlas.class.getDeclaredField("boundMods");
        field.setAccessible(true);
        field.set(null, bound);
    }

    private static BakedQuad quad(String sprite) {
        return new BakedQuad(new int[28], -1, EnumFacing.UP, new TextureAtlasSprite(sprite) {
        }, true, DefaultVertexFormats.ITEM);
    }

    /** A model with one brick quad and one rune quad on its top face. */
    private static IBakedModel twoLayers() {
        return twoLayers(RUNE);
    }

    /** A model with one brick quad and one quad of the given rune on its top face. */
    private static IBakedModel twoLayers(String rune) {
        var faces = new EnumMap<EnumFacing, List<BakedQuad>>(EnumFacing.class);
        for (EnumFacing facing : EnumFacing.VALUES) {
            faces.put(facing, new ArrayList<>());
        }
        faces.get(EnumFacing.UP).add(quad(BRICK));
        faces.get(EnumFacing.UP).add(quad(rune));
        return new SimpleBakedModel(List.of(), faces, true, false, null, null, ItemOverrideList.NONE);
    }

    private static IBlockState state() {
        return new Block(Material.ROCK) {
        }.getDefaultState();
    }

    @Test
    void aPlainSpriteUnderAGlowingTextureIsDrawnWithTheModsLight() throws ReflectiveOperationException {
        modTextures(Map.of(RUNE, true));
        IBakedModel plain = twoLayers();
        var ctm = new ModelCTM().texture(BRICK, new TextureNormal()).texture(RUNE, new TextureNormal(15, 15));
        IBlockState state = state();
        IBakedModel drawn = CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, plain), state);
        assertNotNull(drawn, "a sprite without a CTM section is drawn unchanged by the mod");
        List<BakedQuad> top = drawn.getQuads(state, EnumFacing.UP, 0L);
        assertSame(plain.getQuads(state, EnumFacing.UP, 0L).get(0), top.get(0), "the brick is left as it is");
        assertEquals(BlockFaceData.packBakedLight(15, 15), ForgeBlockFaceData.bakedLight(top.get(1)));
        assertEquals(RUNE, top.get(1).getSprite().getIconName());
    }

    @Test
    void aWeightedModelKeepsItsVariantsWithTheLightInEach() throws ReflectiveOperationException {
        modTextures(Map.of(RUNE, true, OTHER_RUNE, true));
        IBakedModel first = twoLayers();
        IBakedModel second = twoLayers(OTHER_RUNE);
        IBakedModel plain = new WeightedBakedModel.Builder().add(first, 3).add(second, 2).build();
        var ctm = new ModelCTM().texture(BRICK, new TextureNormal()).texture(RUNE, new TextureNormal(15, 15))
                .texture(OTHER_RUNE, new TextureNormal(15, 15));
        IBlockState state = state();
        IBakedModel drawn = CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, plain), state);
        // The mesher picks a variant per position only from a weighted model.
        WeightedBakedModel weighted = assertInstanceOf(WeightedBakedModel.class, drawn);
        assertEquals(5, weighted.totalWeight);
        assertEquals(2, weighted.models.size());
        for (int k = 0; k < weighted.totalWeight; k++) {
            List<BakedQuad> top = drawn.getQuads(state, EnumFacing.UP, (long) k << 16);
            IBakedModel variant = k < 3 ? first : second;
            assertSame(variant.getQuads(state, EnumFacing.UP, 0L).get(0), top.get(0), "pick " + k);
            assertEquals(BlockFaceData.packBakedLight(15, 15), ForgeBlockFaceData.bakedLight(top.get(1)), "pick " + k);
            assertEquals(k < 3 ? RUNE : OTHER_RUNE, top.get(1).getSprite().getIconName(), "pick " + k);
        }
    }

    @Test
    void everyWeightedVariantsTexturesMustBeOnesFacetDraws() throws ReflectiveOperationException {
        modTextures(Map.of(RUNE, true, OTHER_RUNE, false));
        IBakedModel plain = new WeightedBakedModel.Builder().add(twoLayers(), 1).add(twoLayers(OTHER_RUNE), 1).build();
        var ctm = new ModelCTM().texture(BRICK, new TextureNormal()).texture(RUNE, new TextureNormal(15, 15))
                .texture(OTHER_RUNE, new TextureNormal(15, 15));
        assertNull(CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, plain), state()));
    }

    @Test
    void withoutLightThePlainModelIsDrawn() throws ReflectiveOperationException {
        modTextures(Map.of(RUNE, true));
        IBakedModel plain = twoLayers();
        var ctm = new ModelCTM().texture(BRICK, new TextureNormal()).texture(RUNE, new TextureNormal());
        assertSame(plain, CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, plain), state()));
    }

    @Test
    void aTextureFacetLeavesToTheModKeepsTheModel() throws ReflectiveOperationException {
        modTextures(Map.of(RUNE, false));
        var ctm = new ModelCTM().texture(BRICK, new TextureNormal()).texture(RUNE, new TextureNormal(15, 15));
        assertNull(CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, twoLayers()), state()));
    }

    @Test
    void aTextureBindDroppedKeepsTheModelWithTheMod() throws ReflectiveOperationException {
        // Known-drawn at registration, but bind found a missing sprite and
        // dropped it: the state must keep the CTM mod's quads (#2099).
        modTextures(Map.of(RUNE, true));
        boundMods(java.util.Set.of());
        var ctm = new ModelCTM().texture(BRICK, new TextureNormal()).texture(RUNE, new TextureNormal());
        assertNull(CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, twoLayers()), state()));
    }

    @Test
    void aModelWithNoCtmSectionStaysWithTheMod() throws ReflectiveOperationException {
        modTextures(Map.of("chisel:blocks/other", true));
        var ctm = new ModelCTM().texture(BRICK, new TextureNormal()).texture(RUNE, new TextureNormal());
        assertNull(CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, twoLayers()), state()));
    }
}
