package net.minecraftforge.client.model;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * A test double shaped like Forge's {@code ModelLoader.VanillaModelWrapper$1}: a plain baked
 * model whose synthetic outer link reaches the unbaked model it came from, and through that the
 * model loader holding every other model of the game - CTM mod models included. None of those
 * renders this model. It bakes nothing.
 */
public final class LoaderLinkedModelStub implements IBakedModel {

    /** Mirrors the unbaked VanillaModelWrapper, whose outer link is the ModelLoader. */
    static final class Unbaked implements IModel {
        final Map<String, Object> loaderModels;

        Unbaked(Map<String, Object> loaderModels) {
            this.loaderModels = loaderModels;
        }

        @Override
        public IBakedModel bake(net.minecraftforge.common.model.IModelState state,
                                net.minecraft.client.renderer.vertex.VertexFormat format,
                                java.util.function.Function<net.minecraft.util.ResourceLocation, TextureAtlasSprite> textures) {
            throw new UnsupportedOperationException("A test double bakes nothing.");
        }
    }

    private final Unbaked source;

    public LoaderLinkedModelStub(Map<String, Object> loaderModels) {
        this.source = new Unbaked(loaderModels);
    }

    @Override
    public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
        return Collections.emptyList();
    }

    @Override
    public boolean isAmbientOcclusion() {
        return true;
    }

    @Override
    public boolean isGui3d() {
        return false;
    }

    @Override
    public boolean isBuiltInRenderer() {
        return false;
    }

    @Override
    public TextureAtlasSprite getParticleTexture() {
        return null;
    }

    @Override
    public ItemOverrideList getOverrides() {
        return ItemOverrideList.NONE;
    }
}
