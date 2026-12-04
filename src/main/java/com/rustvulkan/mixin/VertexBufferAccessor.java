/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraft.client.renderer.vertex.VertexFormat;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** 1.12.2's {@code VertexBuffer} exposes no getters for these. */
@Mixin(VertexBuffer.class)
public interface VertexBufferAccessor {

    @Accessor("glBufferId")
    int rvGlBufferId();

    @Accessor("vertexFormat")
    VertexFormat rvVertexFormat();

    @Accessor("count")
    int rvCount();
}
