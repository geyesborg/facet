package org.soutalab.facet.forge;

import net.minecraft.client.renderer.GlStateManager;

/**
 * Keeps Minecraft's own record of the drawing state current when Facet handles the call.
 * <p>
 * {@code GlStateManager}'s setters do two things: they remember the new value in a static field and
 * they call OpenGL. Facet's hooks cancel the whole body because the OpenGL call must not run, so
 * without this class the remembered values stay at what they were when the game started: alpha function
 * {@code GL_ALWAYS}, blending off. Mods read those fields to save the state around their own drawing
 * and write them back through the same setters - CodeChickenLib does it around every custom item
 * ({@code GlStateTracker.pushState/popState}) - and Facet then takes the outdated values as a real change.
 * <p>
 * Each method leaves the fields exactly as the cancelled vanilla body would have. State that reaches Facet
 * without going through {@code GlStateManager} is not recorded here, because vanilla does not record it either;
 * the one exception is the texture name, see {@link VanillaTextureMirrorSync}. Facet itself never draws from
 * these fields. The methods run for every state call of a frame, so they are plain field writes.
 */
public final class VanillaStateRecord {
    private VanillaStateRecord() {
    }

    public static void alphaTest(boolean enabled) {
        GlStateManager.alphaState.alphaTest.currentState = enabled;
    }

    public static void alphaFunc(int func, float ref) {
        GlStateManager.alphaState.func = func;
        GlStateManager.alphaState.ref = ref;
    }

    public static void blend(boolean enabled) {
        GlStateManager.blendState.blend.currentState = enabled;
    }

    /** The two-factor form. Vanilla leaves the alpha factors as they were, and so does this. */
    public static void blendFunc(int src, int dst) {
        GlStateManager.blendState.srcFactor = src;
        GlStateManager.blendState.dstFactor = dst;
    }

    public static void blendFuncSeparate(int src, int dst, int srcAlpha, int dstAlpha) {
        GlStateManager.blendState.srcFactor = src;
        GlStateManager.blendState.dstFactor = dst;
        GlStateManager.blendState.srcFactorAlpha = srcAlpha;
        GlStateManager.blendState.dstFactorAlpha = dstAlpha;
    }

    public static void depthTest(boolean enabled) {
        GlStateManager.depthState.depthTest.currentState = enabled;
    }

    public static void depthMask(boolean enabled) {
        GlStateManager.depthState.maskEnabled = enabled;
    }

    public static void depthFunc(int func) {
        GlStateManager.depthState.depthFunc = func;
    }

    public static void cull(boolean enabled) {
        GlStateManager.cullState.cullFace.currentState = enabled;
    }

    public static void cullFace(int mode) {
        GlStateManager.cullState.mode = mode;
    }

    public static void lighting(boolean enabled) {
        GlStateManager.lightingState.currentState = enabled;
    }

    public static void light(int index, boolean enabled) {
        if (index >= 0 && index < GlStateManager.lightState.length) {
            GlStateManager.lightState[index].currentState = enabled;
        }
    }

    public static void shadeModel(int mode) {
        GlStateManager.activeShadeModel = mode;
    }

    public static void color(float red, float green, float blue, float alpha) {
        final GlStateManager.Color color = GlStateManager.colorState;
        color.red = red;
        color.green = green;
        color.blue = blue;
        color.alpha = alpha;
    }

    public static void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        final GlStateManager.ColorMask mask = GlStateManager.colorMaskState;
        mask.red = red;
        mask.green = green;
        mask.blue = blue;
        mask.alpha = alpha;
    }

    public static void activeTextureUnit(int unit) {
        GlStateManager.activeTextureUnit = unit;
    }

    /** Lands on the active unit, as in vanilla. */
    public static void texture2d(boolean enabled) {
        final GlStateManager.TextureState state = activeTexture();
        if (state != null) {
            state.texture2DState.currentState = enabled;
        }
    }

    /** Lands on the active unit, as in vanilla. */
    public static void textureName(int name) {
        final GlStateManager.TextureState state = activeTexture();
        if (state != null) {
            state.textureName = name;
        }
    }

    public static void fog(boolean enabled) {
        GlStateManager.fogState.fog.currentState = enabled;
    }

    public static void fogMode(int mode) {
        GlStateManager.fogState.mode = mode;
    }

    public static void fogDensity(float density) {
        GlStateManager.fogState.density = density;
    }

    public static void fogStart(float start) {
        GlStateManager.fogState.start = start;
    }

    public static void fogEnd(float end) {
        GlStateManager.fogState.end = end;
    }

    /** Facet's table knows more texture units than vanilla's array; a unit vanilla has no slot for has no record. */
    private static GlStateManager.TextureState activeTexture() {
        final int unit = GlStateManager.activeTextureUnit;
        final GlStateManager.TextureState[] units = GlStateManager.textureState;
        return unit >= 0 && unit < units.length ? units[unit] : null;
    }
}
