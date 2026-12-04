/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.RustVulkanMod;

import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Client relight checks wait out a join flood. {@code World.playMoodSoundAndCheckLight}
 * (client-only; {@code WorldClient} adds the mood sound after the super call) is just
 * {@code Chunk.enqueueRelightChecks}: re-verifying server-sent light, 8 columns of a
 * chunk per call via a per-chunk 0..4096 cursor. During a Nether join it was ~14 % of
 * the client thread, and every correction it makes re-sends section light mid-stream.
 * Skipping it while the section backlog is deep only postpones it: the cursor resumes
 * where it stopped once the stream settles.
 */
@Mixin(World.class)
public abstract class WorldRelightMixin {

    @Inject(method = "playMoodSoundAndCheckLight", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$deferRelight(int x, int z, Chunk chunk, CallbackInfo ci) {
        if (RustVulkanMod.deepBacklog()) {
            ci.cancel();
        }
    }
}
