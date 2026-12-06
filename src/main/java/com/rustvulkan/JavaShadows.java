/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * Java-renderer entity shadows. {@code NativeShadow}'s exact block scan (which
 * blocks under the entity, their tops, the faded alpha) runs here when the Java
 * probe presents; the quads are emitted into the particle pipeline — same
 * vertex layout (pos3 uv2 rgba4 lm2), same depth-test-no-write blending, the
 * same lightmap lookup vanilla's fixed pipeline applied. Positions are baked
 * camera-relative so the pipeline's rotation-only modelview applies directly,
 * matching how {@link JavaParticles} and the entity path compose.
 */
public final class JavaShadows {
    /** {@code NativeShadow.quads}: x1, x2, y, z1, z2, alpha per block, relative
     * to the entity's interpolated origin. */
    private static float[] quads = new float[6 * 64];
    private static float[][] entityQuads = new float[64][];
    private static double[] entityOrigin = new double[64 * 3];
    private static float[] entitySize = new float[64];
    private static float[] entityLm = new float[64 * 2];
    private static int[] entityCount = new int[64];
    private static int entities;
    private static boolean frameOpen;

    private static int shadowTexture;
    private static final net.minecraft.util.ResourceLocation SHADOW =
            new net.minecraft.util.ResourceLocation("textures/misc/shadow.png");

    private JavaShadows() {
    }

    /** The shadow disc's GL texture, captured into JavaTextures on first use —
     * vanilla's bind inside the cancelled draw never happens, so resolve it here. */
    public static int texture() {
        if (shadowTexture == 0) {
            Minecraft.getMinecraft().getTextureManager().bindTexture(SHADOW);
            shadowTexture = com.rustvulkan.gl.GlState.boundTexture(0);
            com.rustvulkan.javagpu.JavaTextures.captureRebinding(shadowTexture, 0);
        }
        return shadowTexture;
    }

    public static boolean active() {
        return JavaParticles.active();
    }

    public static void beginFrame() {
        entities = 0;
        frameOpen = true;
    }

    /** {@code RenderMixin}'s renderShadow HEAD, parallel to {@code NativeShadow.render}:
     * true when the Java renderer captured the shadow (vanilla's draw is then
     * suppressed — in GL-less mode it never reaches the screen anyway, so this
     * only saves the CPU tessellation). */
    public static boolean render(Entity entity, float shadowAlpha, float partialTicks, float shadowSize) {
        if (!active() || !frameOpen || entities == entityCount.length) {
            return false;
        }
        World world = Minecraft.getMinecraft().world;
        if (world == null) {
            return false;
        }
        float size = shadowSize;
        if (entity instanceof EntityLiving living) {
            size *= living.getRenderSizeModifier();
            if (living.isChild()) {
                size *= 0.5F;
            }
        }
        double ex = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partialTicks;
        double ey = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partialTicks;
        double ez = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partialTicks;
        int count = scan(world, ex, ey, ez, size, shadowAlpha);
        if (count == 0) {
            return true;
        }
        float[] copy = new float[count * 6];
        System.arraycopy(quads, 0, copy, 0, count * 6);
        entityQuads[entities] = copy;
        entityOrigin[entities * 3] = ex;
        entityOrigin[entities * 3 + 1] = ey;
        entityOrigin[entities * 3 + 2] = ez;
        entitySize[entities] = size;
        entityLm[entities * 2] = OpenGlHelper.lastBrightnessX;
        entityLm[entities * 2 + 1] = OpenGlHelper.lastBrightnessY;
        entityCount[entities] = count;
        entities++;
        return true;
    }

    /** {@code NativeShadow.scan} verbatim. */
    private static int scan(World world, double ex, double ey, double ez, float size, float shadowAlpha) {
        int count = 0;
        for (BlockPos.MutableBlockPos pos : BlockPos.getAllInBoxMutable(
                new BlockPos(MathHelper.floor(ex - size), MathHelper.floor(ey - size), MathHelper.floor(ez - size)),
                new BlockPos(MathHelper.floor(ex + size), MathHelper.floor(ey), MathHelper.floor(ez + size)))) {
            BlockPos below = pos.down();
            IBlockState state = world.getBlockState(below);
            if (state.getRenderType() == EnumBlockRenderType.INVISIBLE || world.getLightFromNeighbors(pos) <= 3
                    || !state.isFullCube()) {
                continue;
            }
            double alpha = (shadowAlpha - (ey - pos.getY()) / 2.0) * 0.5 * world.getLightBrightness(pos);
            if (alpha < 0) {
                continue;
            }
            AxisAlignedBB box = state.getBoundingBox(world, below);
            if (count * 6 + 6 > quads.length) {
                quads = java.util.Arrays.copyOf(quads, quads.length * 2);
            }
            int at = count++ * 6;
            quads[at] = (float) (pos.getX() + box.minX - ex);
            quads[at + 1] = (float) (pos.getX() + box.maxX - ex);
            quads[at + 2] = (float) (pos.getY() + box.minY - ey + 0.015625);
            quads[at + 3] = (float) (pos.getZ() + box.minZ - ez);
            quads[at + 4] = (float) (pos.getZ() + box.maxZ - ez);
            quads[at + 5] = (float) Math.min(alpha, 1.0);
        }
        return count;
    }

    public static int entities() {
        return entities;
    }

    /** Emits the frame's shadows into the particle pipeline. shadow.png is the
     * misc texture vanilla binds for shadows; its alpha disc is white-on-clear,
     * so the vertex colour carries alpha only — matching the Rust mesh, which
     * writes rgb 255 and the truncated alpha byte. */
    public static void flush(double viewX, double viewY, double viewZ, int shadowTexture) {
        com.rustvulkan.javagpu.ParticlePipeline target = JavaParticles.pipeline();
        if (target == null || entities == 0) {
            return;
        }
        for (int e = 0; e < entities; e++) {
            float size = entitySize[e];
            float lu = entityLm[e * 2];
            float lv = entityLm[e * 2 + 1];
            double ox = entityOrigin[e * 3] - viewX;
            double oy = entityOrigin[e * 3 + 1] - viewY;
            double oz = entityOrigin[e * 3 + 2] - viewZ;
            float[] q = entityQuads[e];
            for (int i = 0; i < entityCount[e]; i++) {
                int at = i * 6;
                float x1 = q[at], x2 = q[at + 1], y = q[at + 2], z1 = q[at + 3], z2 = q[at + 4];
                float a = (q[at + 5] * 255.0f);
                a = (float) ((int) a) / 255.0f;
                // uv(v) = -v / 2 / size + 0.5 with the entity at the origin.
                float u1 = -x1 / 2.0f / size + 0.5f, u2 = -x2 / 2.0f / size + 0.5f;
                float v1 = -z1 / 2.0f / size + 0.5f, v2 = -z2 / 2.0f / size + 0.5f;
                // Corners (x1,z1) (x1,z2) (x2,z2) (x2,z1), uv matched per corner.
                emit(target, shadowTexture, ox + x1, oy + y, oz + z1, u1, v1, a, lu, lv);
                emit(target, shadowTexture, ox + x1, oy + y, oz + z2, u1, v2, a, lu, lv);
                emit(target, shadowTexture, ox + x2, oy + y, oz + z2, u2, v2, a, lu, lv);
                emit(target, shadowTexture, ox + x1, oy + y, oz + z1, u1, v1, a, lu, lv);
                emit(target, shadowTexture, ox + x2, oy + y, oz + z2, u2, v2, a, lu, lv);
                emit(target, shadowTexture, ox + x2, oy + y, oz + z1, u2, v1, a, lu, lv);
            }
        }
    }

    private static void emit(com.rustvulkan.javagpu.ParticlePipeline target, int texture,
            double x, double y, double z, float u, float v, float a, float lu, float lv) {
        target.vertex(texture, (float) x, (float) y, (float) z, u, v, 1.0f, 1.0f, 1.0f, a, lu, lv);
    }
}
