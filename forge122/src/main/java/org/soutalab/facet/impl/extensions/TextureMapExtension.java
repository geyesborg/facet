package org.soutalab.facet.impl.extensions;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.soutalab.facet.forge.util.QuadTree;

public interface TextureMapExtension {
    QuadTree<TextureAtlasSprite> celeritas$getQuadTree();

    TextureAtlasSprite celeritas$findFromUV(float u, float v);
}
