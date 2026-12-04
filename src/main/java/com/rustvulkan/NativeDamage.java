/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.Iterator;
import java.util.Map;

import com.rustvulkan.mixin.RenderGlobalAccessor;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Native dig-crack overlay (tag 69): {@code drawBlockDamageTexture}'s work minus the
 * geometry — per damaged block its position, destroy stage, the state id Rust knows
 * the baked quads by, the packed light vanilla would write into the buffer and the
 * {@code shouldSideBeRendered} bits its {@code checkSides} pass computes. Rust
 * rebuilds the retextured crack quads (the {@code BakedQuadRetextured} UV remap)
 * from the state defs and atlas layout it owns; no BufferBuilder, Tessellator or
 * GL capture runs for it.
 */
public final class NativeDamage {

    private static WorldFeed owner;
    /** {@code x, y, z, stage, stateId, light, sides} per damaged block. */
    private static int[] entries = new int[7 * 64];
    /** Bound matching the decoder's per-record cap. */
    private static final int MAX_DAMAGE = 256;

    private NativeDamage() {
    }

    static void attach(WorldFeed feed) {
        owner = feed;
    }

    /** HEAD of {@code drawBlockDamageTexture}: true when the overlay went out
     * natively (the caller cancels vanilla's whole pass, GL state included). */
    public static boolean render(RenderGlobal rg, Entity entity, float partialTicks) {
        FeedBuffer feed = EntityCapture.feed();
        WorldFeed wf = owner;
        if (feed == null || wf == null || !EntityCapture.vanillaOff("crack") || !EntityCapture.recording()
                || !com.rustvulkan.gl.GlStream.live()) {
            return false;
        }
        World world = Minecraft.getMinecraft().world;
        if (world == null) {
            return false;
        }
        Map<Integer, DestroyBlockProgress> damaged = ((RenderGlobalAccessor) rg).rvDamagedBlocks();
        if (damaged.isEmpty()) {
            return true; // vanilla draws nothing either
        }
        double d0 = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partialTicks;
        double d1 = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partialTicks;
        double d2 = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partialTicks;
        int n = 0;
        // Entries are collected before the record opens: stateId may write
        // state definitions into the same feed, and records can't nest.
        for (Iterator<DestroyBlockProgress> it = damaged.values().iterator(); it.hasNext() && n < MAX_DAMAGE;) {
            DestroyBlockProgress progress = it.next();
            BlockPos pos = progress.getPosition();
            double dx = pos.getX() - d0, dy = pos.getY() - d1, dz = pos.getZ() - d2;
            if (dx * dx + dy * dy + dz * dz > 1024.0) {
                it.remove();
                continue;
            }
            IBlockState state = world.getBlockState(pos);
            if (!state.getBlock().canRenderInLayer(state, BlockRenderLayer.CUTOUT)) {
                continue;
            }
            int stage = progress.getPartialBlockDamage();
            if (stage < 0) {
                continue;
            }
            // Vanilla's renderBlockDamage resolves the actual state first; the
            // id, light and side bits all describe that state.
            IBlockState actual = wf.stateActual(state, world, pos);
            int id = wf.stateId(actual, world, pos);
            int light = actual.getPackedLightmapCoords(world, pos);
            int sides = 0;
            for (EnumFacing side : EnumFacing.VALUES) {
                if (actual.shouldSideBeRendered(world, pos, side)) {
                    sides |= 1 << side.getIndex();
                }
            }
            if (n * 7 + 7 > entries.length) {
                entries = java.util.Arrays.copyOf(entries, entries.length * 2);
            }
            int at = n++ * 7;
            entries[at] = pos.getX();
            entries[at + 1] = pos.getY();
            entries[at + 2] = pos.getZ();
            entries[at + 3] = Math.min(stage, 9);
            entries[at + 4] = id;
            entries[at + 5] = light;
            entries[at + 6] = sides;
        }
        feed.begin(FeedBuffer.TAG_BLOCK_DAMAGE, 12L + 28L * n).putInt(n);
        for (int i = 0; i < n * 7; i++) {
            feed.putInt(entries[i]);
        }
        return true;
    }
}
