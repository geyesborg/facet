package team.chisel.ctm.client.model;

import java.util.HashMap;
import java.util.Map;

/**
 * Stands in for the CTM mod's model: like CTM 1.0.2.31, it holds a texture for every sprite of the
 * model, a {@code TextureNormal} for a sprite without a CTM section.
 */
public class ModelCTM {
    private final Map<Integer, Object> spriteOverrides = new HashMap<>();
    private final Map<String, Object> textures = new HashMap<>();

    public ModelCTM texture(String sprite, Object texture) {
        textures.put(sprite, texture);
        return this;
    }

    public Object getTexture(String sprite) {
        return textures.get(sprite);
    }

    public Object getOverrideTexture(int tintIndex, String sprite) {
        return null;
    }
}
