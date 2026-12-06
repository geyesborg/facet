/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.Iterator;
import java.util.Map;

import com.rustvulkan.javagpu.ParticlePipeline;
import com.rustvulkan.mixin.RenderGlobalAccessor;

import net.minecraft.block.state.IBlockState;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockEnderChest;
import net.minecraft.block.BlockSign;
import net.minecraft.block.BlockSkull;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Java-renderer dig-crack overlay. Same hook point and block scan as
 * {@link NativeDamage}, but instead of shipping a semantic record it resolves
 * the geometry itself: Forge's {@code getDamageModel} retextures the state's
 * baked quads into the destroy-stage sprite exactly the way vanilla's own
 * {@code renderBlockDamage} consumes them, and the quads stream into the
 * crack variant of the particle pipeline (multiply blend, depth bias).
 * Positions bake {@code blockPos - eye} like every other Java path.
 */
public final class JavaDamage {
    private static ParticlePipeline pipeline;
    private static int atlasId;
    private static int quads;
    private static long totalQuads;
    private static long passes;

    private JavaDamage() {
    }

    public static void attach(ParticlePipeline target) {
        pipeline = target;
    }

    public static boolean active() {
        return pipeline != null && JavaTerrain.enabled();
    }

    public static int quads() {
        return quads;
    }

    public static long totalQuads() {
        return totalQuads;
    }

    public static long passes() {
        return passes;
    }

    /** {@code JavaTerrain.beginLayer}: the atlas texture is stable across the
     * frame; capture it once so the pipeline's run binds a live view. */
    public static void beginFrame(float[] proj, float[] mv, float[] fog) {
        quads = 0;
        net.minecraft.client.renderer.texture.TextureMap map = Minecraft.getMinecraft().getTextureMapBlocks();
        atlasId = map == null ? 0 : map.getGlTextureId();
        if (atlasId > 0) {
            com.rustvulkan.javagpu.JavaTextures.captureAtEmission(atlasId);
        }
        ParticlePipeline target = pipeline;
        if (target != null) {
            target.beginFrame(mv, proj, fog);
        }
    }

    /** HEAD of {@code drawBlockDamageTexture}: true when the overlay was
     * emitted into the crack pipeline (the caller cancels vanilla's pass). */
    public static boolean render(RenderGlobal rg, Entity entity, float partialTicks) {
        ParticlePipeline target = pipeline;
        if (target == null || !JavaTerrain.enabled() || atlasId <= 0) {
            return false;
        }
        World world = Minecraft.getMinecraft().world;
        if (world == null) {
            return false;
        }
        Map<Integer, DestroyBlockProgress> damaged = ((RenderGlobalAccessor) rg).rvDamagedBlocks();
        if (damaged.isEmpty()) {
            return true;
        }
        passes++;
        double ex = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partialTicks;
        double ey = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partialTicks;
        double ez = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partialTicks;
        net.minecraft.client.renderer.BlockRendererDispatcher dispatcher = Minecraft.getMinecraft()
                .getBlockRendererDispatcher();
        for (Iterator<DestroyBlockProgress> it = damaged.values().iterator(); it.hasNext();) {
            DestroyBlockProgress progress = it.next();
            BlockPos pos = progress.getPosition();
            double dx = pos.getX() - ex, dy = pos.getY() - ey, dz = pos.getZ() - ez;
            if (dx * dx + dy * dy + dz * dz > 1024.0) {
                it.remove();
                continue;
            }
            IBlockState state = world.getBlockState(pos);
            if (state.getMaterial() == net.minecraft.block.material.Material.AIR) {
                continue;
            }
            // Vanilla skips blocks whose damage renders through the tile entity.
            net.minecraft.block.Block block = state.getBlock();
            TileEntity te = world.getTileEntity(pos);
            boolean hasBreak = block instanceof BlockChest || block instanceof BlockEnderChest
                    || block instanceof BlockSign || block instanceof BlockSkull
                    || te != null && te.canRenderBreaking();
            if (hasBreak) {
                continue;
            }
            int stage = progress.getPartialBlockDamage();
            if (stage < 0) {
                continue;
            }
            TextureAtlasSprite sprite = Minecraft.getMinecraft().getTextureMapBlocks()
                    .getAtlasSprite("minecraft:blocks/destroy_stage_" + Math.min(stage, 9));
            IBlockState actual = state.getActualState(world, pos);
            IBakedModel model = dispatcher.getModelForState(actual);
            IBakedModel damageModel = net.minecraftforge.client.ForgeHooksClient.getDamageModel(model, sprite,
                    actual, world, pos);
            float bx = (float) (pos.getX() - ex);
            float by = (float) (pos.getY() - ey);
            float bz = (float) (pos.getZ() - ez);
            emit(target, damageModel, actual, null, bx, by, bz, world, pos);
            for (EnumFacing side : EnumFacing.VALUES) {
                if (actual.shouldSideBeRendered(world, pos, side)) {
                    emit(target, damageModel, actual, side, bx, by, bz, world, pos);
                }
            }
        }
        return true;
    }

    /** One face's quads: vanilla's baked-quad layout is seven ints per vertex
     * (pos3f, packed color, uv2f, normal) — the retextured damage model already
     * carries destroy-stage UVs, so emission is a straight decode. */
    private static void emit(ParticlePipeline target, IBakedModel model, IBlockState state, EnumFacing side,
            float bx, float by, float bz, World world, BlockPos pos) {
        java.util.List<BakedQuad> list = model.getQuads(state, side, 0L);
        for (BakedQuad quad : list) {
            int[] data = quad.getVertexData();
            if (data == null || data.length < 28) {
                continue;
            }
            // Vanilla's block lighter pulls each quad's light from the block
            // adjacent in the quad's own facing direction.
            int light = state.getPackedLightmapCoords(world, pos.offset(quad.getFace()));
            float lu = light & 0xffff;
            float lv = (light >>> 16) & 0xffff;
            quads++;
            totalQuads++;
            for (int tri = 0; tri < 6; tri++) {
                int vi = tri == 0 || tri == 3 ? 0 : tri == 1 ? 1 : tri == 2 || tri == 4 ? 2 : 3;
                int at = vi * 7;
                float x = Float.intBitsToFloat(data[at]) + bx;
                float y = Float.intBitsToFloat(data[at + 1]) + by;
                float z = Float.intBitsToFloat(data[at + 2]) + bz;
                int color = data[at + 3];
                float r = (color & 0xff) / 255.0f;
                float g = (color >>> 8 & 0xff) / 255.0f;
                float b = (color >>> 16 & 0xff) / 255.0f;
                // Vanilla draws with GlStateManager.color(1,1,1,0.5): the
                // multiply blend ignores source alpha, so this only feeds the
                // alpha test — halved here to match exactly.
                float a = (color >>> 24 & 0xff) / 510.0f;
                float u = Float.intBitsToFloat(data[at + 4]);
                float v = Float.intBitsToFloat(data[at + 5]);
                target.vertex(atlasId, x, y, z, u, v, r, g, b, a, lu, lv);
            }
        }
    }

    /** {@code JavaTerrain.draw}: draws the accumulated overlay after the opaque
     * world, where vanilla's pass sits. */
    public static void draw(java.lang.foreign.MemorySegment pass, java.lang.foreign.MemorySegment lightView) {
        ParticlePipeline target = pipeline;
        if (target != null) {
            target.draw(pass, lightView);
        }
    }
}
