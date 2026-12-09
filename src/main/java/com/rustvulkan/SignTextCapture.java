package com.rustvulkan;

import java.util.ArrayList;
import java.util.List;

import com.rustvulkan.gl.GlStream;
import com.rustvulkan.mixin.RenderManagerAccessor;

import net.minecraft.client.Minecraft;
import net.minecraft.util.math.BlockPos;

/** World-space sign text: {@code TileEntitySignRenderer} stays authoritative —
 * its sign-face transform and line layout still run — but the glyph stream is
 * collected exactly like a nameplate's and expanded by the shared pen-space
 * machinery ({@link JavaNameplates} with width 0 — signs have no plate).
 * The root matrix snapshots lazily at the first glyph, when the sign-face
 * transform (translate + the 1/96 scale) is fully composed. */
public final class SignTextCapture {
    private record Glyph(int packed, float x, float y, int rgba, int texture) {
    }

    private static final List<Glyph> GLYPHS = new ArrayList<>();
    private static final int MAX_SIGNS = 24;
    private static boolean active;
    private static float[] root;
    private static int light;
    private static int depth;

    private SignTextCapture() {
    }

    /** A sign's glyphs are being collected. */
    static boolean collecting() {
        return active;
    }

    /** {@code TileEntitySignRenderer.render} HEAD — arms collection. */
    public static void begin(BlockPos pos) {
        if (!EntityCapture.recording() || !Minecraft.getMinecraft().isCallingFromMinecraftThread()
                || depth >= MAX_SIGNS) {
            return;
        }
        depth++;
        active = true;
        GLYPHS.clear();
        root = null;
        light = Minecraft.getMinecraft().world.getCombinedLight(pos, 0);
    }

    /** {@code TileEntitySignRenderer.render} RETURN — emits the observed
     * glyphs as one same-material run per contiguous group. */
    public static void end(double x, double y, double z) {
        if (!active) {
            return;
        }
        depth--;
        active = false;
        if (!GLYPHS.isEmpty() && root != null) {
            RenderManagerAccessor origin = (RenderManagerAccessor) Minecraft.getMinecraft().getRenderManager();
            double wx = origin.rvRenderPosX() + x;
            double wy = origin.rvRenderPosY() + y;
            double wz = origin.rvRenderPosZ() + z;
            // Same-material runs like the nameplate: unicode pages switch the
            // texture mid-string.
            int start = 0;
            while (start < GLYPHS.size()) {
                int texture = GLYPHS.get(start).texture();
                int end = start;
                while (end < GLYPHS.size() && GLYPHS.get(end).texture() == texture) {
                    end++;
                }
                int count = end - start;
                int[] flat = new int[count * 4];
                for (int i = 0; i < count; i++) {
                    Glyph g = GLYPHS.get(start + i);
                    flat[i * 4] = Float.floatToRawIntBits(g.x());
                    flat[i * 4 + 1] = Float.floatToRawIntBits(g.y());
                    flat[i * 4 + 2] = g.packed();
                    flat[i * 4 + 3] = g.rgba();
                }
                JavaNameplates.capture(wx, wy, wz, root, texture, light, 0, flat, count);
                start = end;
            }
        }
        GLYPHS.clear();
    }

    /** One glyph from {@code GuiCapture.glyph} while a sign collects. */
    public static boolean onGlyph(int packed, float x, float y) {
        if (!active) {
            return false;
        }
        if (root == null) {
            root = JavaModelCapture.currentRoot();
            if (root == null) {
                return false;
            }
        }
        EntityTextures.Binding bound = EntityTextures.capture();
        float[] color = GuiCapture.imColorValues();
        int rgba = ((int) (color[0] * 255) << 24) | ((int) (color[1] * 255) << 16)
                | ((int) (color[2] * 255) << 8) | (int) (color[3] * 255);
        GLYPHS.add(new Glyph(packed, x, y, rgba, bound.texture()));
        return true;
    }
}
