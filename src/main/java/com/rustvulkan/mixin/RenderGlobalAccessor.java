/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.DestroyBlockProgress;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.shader.Framebuffer;

import java.util.List;
import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only views into RenderGlobal: vanilla's cloud scroll counter, so Rust's clouds
 * sit exactly where the game's do, the render-chunk frustum ({@code TileEntityLists}),
 * and the glowing-entity mask FBO (kept off the generic FBO-replay lane — its draws
 * already emit as outline-flagged calls for the dedicated composite). */
@Mixin(RenderGlobal.class)
public interface RenderGlobalAccessor {

    @Accessor("cloudTickCounter")
    int getRvCloudTickCounter();

    @Accessor("viewFrustum")
    ViewFrustum rvViewFrustum();

    @Accessor("renderInfos")
    List<?> rvRenderInfos();

    /** Vanilla's compile queue; never drained while Rust meshes terrain. */
    @Accessor("chunksToUpdate")
    java.util.Set<?> rvChunksToUpdate();

    @Accessor("entityOutlineFramebuffer")
    Framebuffer rvEntityOutlineFramebuffer();

    /** The in-progress block damage entries the crack overlay draws. */
    @Accessor("damagedBlocks")
    Map<Integer, DestroyBlockProgress> rvDamagedBlocks();

}
