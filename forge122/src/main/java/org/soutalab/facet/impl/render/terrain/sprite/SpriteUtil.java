package org.soutalab.facet.impl.render.terrain.sprite;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.soutalab.facet.impl.extensions.SpriteExtension;

public class SpriteUtil {
    public static void markSpriteActive(TextureAtlasSprite sprite) {
        ((SpriteExtension)sprite).celeritas$markActive();
    }
}
