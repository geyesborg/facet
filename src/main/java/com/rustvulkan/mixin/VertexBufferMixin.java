/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import java.nio.ByteBuffer;

import com.rustvulkan.EntityCapture;
import com.rustvulkan.GuiCapture;
import com.rustvulkan.JavaTerrain;

import net.minecraft.client.renderer.vertex.VertexBuffer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(VertexBuffer.class)
public abstract class VertexBufferMixin {

    private static int id(VertexBuffer vb) {
        return ((VertexBufferAccessor) vb).rvGlBufferId();
    }

    @Inject(method = "bufferData", at = @At("TAIL"))
    private void rv$vboUpload(ByteBuffer data, CallbackInfo ci) {
        VertexBufferAccessor vb = (VertexBufferAccessor) this;
        EntityCapture.onVboUpload(vb.rvGlBufferId(), vb.rvVertexFormat(), vb.rvCount(), data);
        JavaTerrain.uploaded(vb.rvGlBufferId(), vb.rvVertexFormat(), vb.rvCount(), data);
    }

    @Inject(method = "drawArrays", at = @At("HEAD"), cancellable = true)
    private void rv$vboDrawArrays(int mode, CallbackInfo ci) {
        EntityCapture.onVboDraw(id((VertexBuffer) (Object) this), mode);
        if (GuiCapture.dropping()) {
            ci.cancel();
        }
    }

    @Inject(method = "deleteGlBuffers", at = @At("HEAD"))
    private void rv$vboDelete(CallbackInfo ci) {
        EntityCapture.onVboDelete(id((VertexBuffer) (Object) this));
        JavaTerrain.deleted(id((VertexBuffer) (Object) this));
    }
}
