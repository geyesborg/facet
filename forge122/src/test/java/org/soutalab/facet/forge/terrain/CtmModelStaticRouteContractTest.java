package org.soutalab.facet.forge.terrain;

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
 * Which CTM mod models Facet draws on the static route ({@link CtmAtlas#staticCtmParent}). A
 * weighted model's position picks any of its variants, so every variant's textures must be ones
 * Facet draws, not only the first variant's.
 */
class CtmModelStaticRouteContractTest {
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
    }

    /** A model with one quad of the given sprite on its top face. */
    private static IBakedModel top(String sprite) {
        var faces = new EnumMap<EnumFacing, List<BakedQuad>>(EnumFacing.class);
        for (EnumFacing facing : EnumFacing.VALUES) {
            faces.put(facing, new ArrayList<>());
        }
        faces.get(EnumFacing.UP).add(new BakedQuad(new int[28], -1, EnumFacing.UP, new TextureAtlasSprite(sprite) {
        }, true, DefaultVertexFormats.ITEM));
        return new SimpleBakedModel(List.of(), faces, true, false, null, null, ItemOverrideList.NONE);
    }

    private static IBlockState state() {
        return new Block(Material.ROCK) {
        }.getDefaultState();
    }

    @Test
    void aWeightedModelIsDrawnWhenEveryVariantsTexturesAre() throws ReflectiveOperationException {
        modTextures(Map.of(RUNE, true, OTHER_RUNE, true));
        IBakedModel plain = new WeightedBakedModel.Builder().add(top(RUNE), 1).add(top(OTHER_RUNE), 1).build();
        var ctm = new ModelCTM().texture(RUNE, new TextureNormal()).texture(OTHER_RUNE, new TextureNormal());
        assertSame(plain, CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, plain), state()));
    }

    @Test
    void aVariantWhoseTextureFacetLeavesToTheModKeepsTheModel() throws ReflectiveOperationException {
        modTextures(Map.of(RUNE, true, OTHER_RUNE, false));
        IBakedModel plain = new WeightedBakedModel.Builder().add(top(RUNE), 1).add(top(OTHER_RUNE), 1).build();
        var ctm = new ModelCTM().texture(RUNE, new TextureNormal()).texture(OTHER_RUNE, new TextureNormal());
        assertNull(CtmAtlas.staticCtmParent(new AbstractCTMBakedModel(ctm, plain), state()));
    }
}
