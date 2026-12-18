package team.chisel.ctm.client.model;

import java.util.List;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;

/** Stands in for the CTM mod's baked model: the CTM model it was baked from and the plain model under it. */
public class AbstractCTMBakedModel implements IBakedModel {
    private final ModelCTM model;
    private final IBakedModel parent;

    public AbstractCTMBakedModel(ModelCTM model, IBakedModel parent) {
        this.model = model;
        this.parent = parent;
    }

    public ModelCTM getModel() {
        return model;
    }

    public IBakedModel getParent() {
        return parent;
    }

    @Override
    public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
        return parent.getQuads(state, side, rand);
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
