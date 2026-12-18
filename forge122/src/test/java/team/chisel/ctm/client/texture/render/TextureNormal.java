package team.chisel.ctm.client.texture.render;

/** Stands in for the CTM mod's {@code normal} texture. */
public class TextureNormal extends AbstractTexture {
    public TextureNormal() {
        super(false, 0, 0);
    }

    public TextureNormal(int blocklight, int skylight) {
        super(true, blocklight, skylight);
    }
}
