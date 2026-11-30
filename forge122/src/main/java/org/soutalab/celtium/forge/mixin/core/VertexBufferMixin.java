package org.soutalab.celtium.forge.mixin.core;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.vertex.VertexBuffer;
import net.minecraft.client.renderer.vertex.VertexFormat;
import org.soutalab.celtium.glcompat.GLSMBuffers;
import org.soutalab.celtium.vulkan.DrawProvenance;
import org.soutalab.celtium.vulkan.NativeGeometryBuffer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.soutalab.celtium.core.CeltiumNativeDraw;
import org.soutalab.celtium.core.CeltiumVertexFormats;

import java.nio.ByteBuffer;

/** Native ownership of the public VertexBuffer lifecycle (sky, stars, horizon, Forge clouds and API users). */
@Mixin(VertexBuffer.class)
public abstract class VertexBufferMixin {
    @Shadow @Final private VertexFormat vertexFormat;
    @Shadow private int count;
    @Shadow private int glBufferId;
    @Unique private NativeGeometryBuffer celtium$geometry;

    @Redirect(method = "<init>", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/OpenGlHelper;glGenBuffers()I"), require = 1)
    private int celtium$createNativeBuffer() {
        // The one production construction seat of a NativeGeometryBuffer: provenance is
        // captured here, off this constructor's stack, while the creator is still on it
        // (audit #37 A中-1, ruling #19233 - see DrawProvenance).
        this.celtium$geometry = new NativeGeometryBuffer(DrawProvenance.capture());
        return this.celtium$geometry.id();
    }

    @Inject(method = "bindBuffer", at = @At("HEAD"), cancellable = true, require = 1)
    private void celtium$bind(CallbackInfo callback) {
        if (this.celtium$geometry != null) {
            this.celtium$geometry.bind();
            // The cancelled vanilla bind would have carried this binding into the converter's
            // state mirrors (GLSM's boundVBO and the executor store's binding map). Without
            // the forwarding they keep naming whatever was bound before, so a draw that falls
            // through to the converter (the Fix B excursion) resolves its pointers against
            // the wrong buffer and falls at the draw gate (Lux Fix B §3-1).
            GLSMBuffers.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, this.celtium$geometry.id());
            callback.cancel();
        }
    }

    @Inject(method = "bufferData", at = @At("HEAD"), cancellable = true, require = 1)
    private void celtium$upload(ByteBuffer data, CallbackInfo callback) {
        if (this.celtium$geometry != null) {
            this.celtium$geometry.upload(data, this.vertexFormat.getSize(), CeltiumVertexFormats.id(this.vertexFormat));
            this.count = this.celtium$geometry.vertexCount();
            NativeGeometryBuffer.unbind();
            // Vanilla's bufferData leaves the array binding at zero; the mirrors follow.
            GLSMBuffers.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, 0);
            callback.cancel();
        }
    }

    @Inject(method = "drawArrays", at = @At("HEAD"), cancellable = true, require = 1)
    private void celtium$draw(int mode, CallbackInfo callback) {
        if (this.celtium$geometry != null) {
            if (CeltiumNativeDraw.vertexBuffer(this.celtium$geometry, mode)) {
                callback.cancel();
            }
            // Not cancelled: the entry refused the draw at the custom-program shutter with a frame
            // open (DP-02's exit). The vanilla body runs and its glDrawArrays enters the Lane 3
            // converter route under the program actually bound, the retained mirror of the
            // immediate path's fallthrough, where a refused batch is likewise left to the
            // vanilla body instead of being swallowed.
        }
    }

    @Inject(method = "unbindBuffer", at = @At("HEAD"), cancellable = true, require = 1)
    private void celtium$unbind(CallbackInfo callback) {
        if (this.celtium$geometry != null) {
            NativeGeometryBuffer.unbind();
            GLSMBuffers.glBindBuffer(OpenGlHelper.GL_ARRAY_BUFFER, 0);
            callback.cancel();
        }
    }

    @Inject(method = "deleteGlBuffers", at = @At("HEAD"), cancellable = true, require = 1)
    private void celtium$delete(CallbackInfo callback) {
        if (this.celtium$geometry != null) {
            this.celtium$geometry.close();
            this.glBufferId = -1;
            this.count = 0;
            callback.cancel();
        }
    }
}
