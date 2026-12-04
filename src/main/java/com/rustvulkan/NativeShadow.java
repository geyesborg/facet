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
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;

/**
 * Native entity shadows (tag 55): {@code Render.renderShadow}'s placement — which
 * blocks under the entity get a shadow, their top and the faded alpha — resolved
 * exactly as vanilla does, then sent as one compact record. Rust builds the quads
 * and UVs; no BufferBuilder, Tessellator or GL capture runs for the shadow.
 */
public final class NativeShadow {

    private static final ResourceLocation TEXTURE = new ResourceLocation("textures/misc/shadow.png");
    private static float[] quads = new float[6 * 64];

    private NativeShadow() {
    }

    /** HEAD of {@code renderShadow}: true when the shadow went out natively (cancel vanilla's). */
    public static boolean render(Entity entity, float shadowAlpha, float partialTicks, float shadowSize) {
        FeedBuffer feed = EntityCapture.feed();
        if (feed == null || !EntityCapture.vanillaOff("entities") || !EntityCapture.recording()
                || !com.rustvulkan.gl.GlStream.live()) {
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
        int frame = EntityCapture.frameIndex();
        Cached cached = CACHE.get(entity.getEntityId());
        if (cached == null || cached.x != ex || cached.y != ey || cached.z != ez || cached.size != size
                || cached.alpha != shadowAlpha || frame - cached.frame >= REFRESH_FRAMES) {
            if (CACHE.size() >= 4096) {
                CACHE.clear();
            }
            int count = scan(world, ex, ey, ez, size, shadowAlpha);
            cached = new Cached(ex, ey, ez, size, shadowAlpha, java.util.Arrays.copyOf(quads, count * 6), count, frame);
            CACHE.put(entity.getEntityId(), cached);
        }
        return emit(feed, entity, ex, ey, ez, size, cached.quads, cached.count);
    }

    /** A stationary entity's shadow is unchanged frame to frame: reuse the scan
     * while position, size and alpha match, refreshing every 20 frames so block
     * and light changes under it still land. */
    private static final int REFRESH_FRAMES = 20;

    private record Cached(double x, double y, double z, float size, float alpha, float[] quads, int count, int frame) {
    }

    private static final java.util.Map<Integer, Cached> CACHE = new java.util.HashMap<>();

    /** World reset or feed recovery: cached scan state and Rust's retained shadows
     * both belong to the old stream. */
    public static void reset() {
        CACHE.clear();
    }

    /** {@code renderShadow}'s block scan into {@link #quads}; returns the quad count. */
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
            // renderShadowSingle: alpha fades with the drop below the entity and the block's light.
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

    /** Writes the tag-55 record for one entity's shadow quads. */
    private static boolean emit(FeedBuffer feed, Entity entity, double ex, double ey, double ez, float size,
            float[] quads, int count) {
        int texture = EntityModels.resourceTexture(TEXTURE);
        // renderShadow enables blending and turns depth writes off around its draw.
        int flags = (com.rustvulkan.gl.GlState.state()[0] | 8) & ~4;
        float lightX = OpenGlHelper.lastBrightnessX;
        float lightY = OpenGlHelper.lastBrightnessY;
        int entityId = entity.getEntityId();
        // tag + entity + origin[3] + size + texture + lightmap[2] + flags + count = 56, then 24 per quad.
        feed.begin(FeedBuffer.TAG_ENTITY_SHADOW, 56L + 24L * count).putInt(entityId)
                .putLongs(new long[] {Double.doubleToRawLongBits(ex), Double.doubleToRawLongBits(ey), Double.doubleToRawLongBits(ez)})
                .putInt(Float.floatToRawIntBits(size)).putInt(texture)
                .putInt(Float.floatToRawIntBits(lightX))
                .putInt(Float.floatToRawIntBits(lightY))
                .putInt(flags).putInt(count);
        for (int i = 0; i < count * 6; i++) {
            feed.putInt(Float.floatToRawIntBits(quads[i]));
        }
        // The state vanilla's renderShadow leaves behind, which later draws may rely on.
        net.minecraft.client.renderer.GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
        net.minecraft.client.renderer.GlStateManager.disableBlend();
        net.minecraft.client.renderer.GlStateManager.depthMask(true);
        return true;
    }
}
