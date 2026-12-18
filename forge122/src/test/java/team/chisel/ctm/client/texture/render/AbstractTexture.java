package team.chisel.ctm.client.texture.render;

/** Stands in for the CTM mod's texture: the light fields CTM 1.0.2.31 bakes into its quads. */
public abstract class AbstractTexture {
    protected boolean hasLight;
    protected int blocklight;
    protected int skylight;

    protected AbstractTexture(boolean hasLight, int blocklight, int skylight) {
        this.hasLight = hasLight;
        this.blocklight = blocklight;
        this.skylight = skylight;
    }
}
