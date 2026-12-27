package org.soutalab.facet.glcompat.states;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.texture.TextureInfo;
import org.soutalab.facet.glcompat.texture.TextureInfoCache;

public class TextureBinding implements ISettableState<TextureBinding> {
     protected int binding;
     protected int target;
    protected TextureInfo info;

    public void setBinding(int binding) {
        setBinding(binding, 0);
    }

    public void setBinding(int binding, int target) {
        this.binding = binding;
        this.target = target;
        this.info = null;
    }

    public TextureInfo getOrResolveInfo() {
        TextureInfo resolved = info;
        if (resolved == null) {
            resolved = TextureInfoCache.INSTANCE.getInfo(binding);
            info = resolved;
        }
        return resolved;
    }

    @Override
    public TextureBinding set(TextureBinding state) {
        this.binding = state.binding;
        this.target = state.target;
        this.info = null;
        return this;
    }

    @Override
    public boolean sameAs(Object state) {
        if (this == state) return true;
        if (!(state instanceof TextureBinding textureBinding)) return false;
        // The target is part of the frozen state set()/copy() carry: a unit
        // unbound on one target (0, GL_TEXTURE_2D) is not the same state as
        // one cleared with no target (0, 0), and slotChanged() must see the
        // difference or a stack restore is skipped with the wrong target.
        return binding == textureBinding.binding && target == textureBinding.target;
    }
    @Override
    public TextureBinding copy() {
        return new TextureBinding().set(this);
    }

    // -- explicit accessors (delomboked during the S4 native conversion) --
    public int getBinding() { return binding; }
    public int getTarget() { return target; }
    public TextureInfo getInfo() { return info; }
}
