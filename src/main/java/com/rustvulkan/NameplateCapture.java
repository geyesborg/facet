package com.rustvulkan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlState;
import com.rustvulkan.gl.GlStream;
import com.rustvulkan.mixin.RenderManagerAccessor;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;

/** World-space nameplates (tag 61): vanilla {@code Render.renderLivingLabel}
 * stays Java-authoritative — the distance guard, billboard transform, format
 * codes and the see-through/sneak passes all still run — but instead of
 * tessellating every frame it feeds the semantic glyph stream Rust expands
 * with the shared {@code FontMetrics}. Each glyph records its pen position,
 * colour and material; consecutive same-material runs ride one record, so
 * §-coloured names and unicode font pages split exactly like the GL draw did.
 *
 * <p>The background plate is synthesized Rust-side from {@code halfWidth} —
 * vanilla's rect is always {@code (-w-1,-1) → (w+1,8)} at 25% black. */
public final class NameplateCapture {
    /** One observed glyph: the pen position, char+flags and the material it
     * drew under (§-segments and unicode pages change it mid-string). */
    private record Glyph(int packed, float x, float y, int rgba, int texture, int sampler,
            int flags, int depth, int[] blend, int alphaFunc, float alphaRef, float[] blendColor) {
    }

    private static final List<Glyph> GLYPHS = new ArrayList<>();
    private static boolean active;
    private static Entity entity;
    private static float bgWidth;
    private static int light;
    private static boolean previousSuppression;
    private static float[] root;
    private static int diagBegins;

    private NameplateCapture() {
    }

    /** {@code renderLivingLabel} HEAD — arms collection and suppression; the
     * method still runs (its distance guard and matrix ops must execute). */
    public static void begin(Entity owner, String text) {
        if (!EntityCapture.recording() || !Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            return;
        }
        active = true;
        entity = owner;
        if (diagBegins < 3) {
            diagBegins++;
            RustVulkanMod.LOGGER.info("npdiag: begin {} text '{}'", owner.getEntityId(), text);
        }
        GLYPHS.clear();
        root = null;
        light = owner.getBrightnessForRender();
        bgWidth = Minecraft.getMinecraft().fontRenderer.getStringWidth(text) / 2.0F;
        previousSuppression = EntityCapture.nativeEntitySuppressed();
        EntityCapture.suppressNativeEntity();
    }

    /** {@code renderLivingLabel} RETURN — groups the observed glyphs by
     * material into nameplate records, first carrying the plate's half-width. */
    public static void end(Entity owner, double x, double y, double z) {
        if (!active || entity != owner) {
            return;
        }
        active = false;
        EntityCapture.restoreNativeEntity(previousSuppression);
        if (!GLYPHS.isEmpty() && root != null) {
            RenderManagerAccessor origin = (RenderManagerAccessor) Minecraft.getMinecraft().getRenderManager();
            double wx = origin.rvRenderPosX() + x;
            double wy = origin.rvRenderPosY() + y;
            double wz = origin.rvRenderPosZ() + z;
            List<Glyph> run = new ArrayList<>();
            boolean first = true;
            Glyph material = null;
            for (Glyph g : GLYPHS) {
                if (material != null && !same(material, g)) {
                    emit(wx, wy, wz, run, material, first);
                    first = false;
                    run.clear();
                }
                material = g;
                run.add(g);
            }
            emit(wx, wy, wz, run, material, first);
        }
        if (diagBegins < 6) {
            diagBegins++;
            RustVulkanMod.LOGGER.info("npdiag: end {} glyphs {} rootNull {}", owner.getEntityId(),
                    GLYPHS.size(), root == null);
        }
        GLYPHS.clear();
        entity = null;
    }

    /** One glyph from {@code GuiCapture.glyph} while a label collects — the
     * shared pen positions plus the colour and material live at this glyph.
     * The label's billboard transform is complete by the first draw, so the
     * scope root snapshots lazily here. */
    public static boolean onGlyph(int packed, float x, float y) {
        if (!active) {
            return false;
        }
        if (root == null) {
            root = JavaModelCapture.currentRoot();
        }
        GuiCapture.nameplateFontMetrics();
        EntityTextures.Binding bound = EntityTextures.capture();
        float[] color = GuiCapture.imColorValues();
        int rgba = ((int) (color[0] * 255) << 24) | ((int) (color[1] * 255) << 16)
                | ((int) (color[2] * 255) << 8) | (int) (color[3] * 255);
        if (GlStream.live()) {
            int[] m = GlState.state();
            GLYPHS.add(new Glyph(packed, x, y, rgba, bound.texture(), bound.sampler(),
                    m[0] & 8191, m[1], new int[] {m[2], m[3], m[4], m[5], m[6], m[7]}, m[8],
                    Float.intBitsToFloat(m[9]), new float[] {Float.intBitsToFloat(m[10]),
                            Float.intBitsToFloat(m[11]), Float.intBitsToFloat(m[12]),
                            Float.intBitsToFloat(m[13])}));
        } else {
            GLYPHS.add(new Glyph(packed, x, y, rgba, bound.texture(), bound.sampler(), 54, 515,
                    new int[] {770, 771, 1, 0, 32774, 32774}, 516, 0.1F, new float[4]));
        }
        return true;
    }

    private static boolean same(Glyph a, Glyph b) {
        return a.texture() == b.texture() && a.sampler() == b.sampler() && a.flags() == b.flags()
                && a.depth() == b.depth() && Arrays.equals(a.blend(), b.blend())
                && a.alphaFunc() == b.alphaFunc() && a.alphaRef() == b.alphaRef()
                && Arrays.equals(a.blendColor(), b.blendColor());
    }

    private static void emit(double wx, double wy, double wz, List<Glyph> run, Glyph material,
            boolean plate) {
        int[] flat = new int[run.size() * 4];
        for (int i = 0; i < run.size(); i++) {
            Glyph g = run.get(i);
            flat[i * 4] = Float.floatToRawIntBits(g.x());
            flat[i * 4 + 1] = Float.floatToRawIntBits(g.y());
            flat[i * 4 + 2] = g.packed();
            flat[i * 4 + 3] = g.rgba();
        }
        EntityCapture.nativeNameplate(entity.getEntityId(), wx, wy, wz, root,
                material.texture(), material.sampler(), light, material.flags(), material.depth(),
                material.blend(), material.alphaFunc(), material.alphaRef(), material.blendColor(),
                plate ? bgWidth : 0, flat);
        JavaNameplates.capture(wx, wy, wz, root, material.texture(), light,
                plate ? bgWidth : 0, flat, run.size());
    }
}
