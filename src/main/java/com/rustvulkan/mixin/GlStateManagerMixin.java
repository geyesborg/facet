/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import java.nio.IntBuffer;
import java.nio.FloatBuffer;

import com.rustvulkan.EntityCapture;
import com.rustvulkan.EntityTextures;
import com.rustvulkan.GuiCapture;

import net.minecraft.client.renderer.GlStateManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observes display-list replays (compiled model boxes). The camera matrix is
 * no longer mirrored here — {@link com.rustvulkan.gl.GlMirror} already tracks
 * every matrix op through the GL stream, and the camera pose reads it. */
@Mixin(GlStateManager.class)
public abstract class GlStateManagerMixin {

    @Inject(method = "callList", at = @At("HEAD"), cancellable = true)
    private static void rustvulkan$onCallList(int list, CallbackInfo ci) {
        if (!GuiCapture.onCallList(list)) {
            EntityCapture.onCallList(list);
        }
        // The capture records above carry the draw; inside a masked scope the
        // real replay only rasterizes into a framebuffer nobody presents.
        if (GuiCapture.dropping()) {
            ci.cancel();
        }
    }

    @Inject(method = "glNewList", at = @At("HEAD"))
    private static void rustvulkan$onNewList(int list, int mode, CallbackInfo ci) {
        EntityCapture.beginCompile(list);
    }

    @Inject(method = "glEndList", at = @At("RETURN"))
    private static void rustvulkan$onEndList(CallbackInfo ci) {
        EntityCapture.endCompile();
    }

    @Inject(method = "clear", at = @At("HEAD"))
    private static void rustvulkan$onClear(int mask, CallbackInfo ci) {
        GuiCapture.onClear(mask);
    }

    @Inject(method = "clearColor", at = @At("HEAD"))
    private static void rustvulkan$onClearColor(float r, float g, float b, float a, CallbackInfo ci) {
        GuiCapture.clearColor(r, g, b, a);
    }

    @Inject(method = "clearDepth", at = @At("HEAD"))
    private static void rustvulkan$onClearDepth(double depth, CallbackInfo ci) {
        GuiCapture.clearDepth(depth);
    }

    // Immediate-mode streams (FontRenderer glyphs draw via glBegin/glEnd, not Tessellator).
    @Inject(method = "glBegin", at = @At("HEAD"))
    private static void rustvulkan$glBegin(int mode, CallbackInfo ci) {
        GuiCapture.imBegin(mode);
    }

    // RETURN not HEAD: at HEAD the begin/end block is still open and every GL query
    // writeDraw does would raise GL_INVALID_OPERATION and capture garbage state.
    @Inject(method = "glEnd", at = @At("RETURN"))
    private static void rustvulkan$glEnd(CallbackInfo ci) {
        GuiCapture.imEnd();
    }

    @Inject(method = "glVertex3f", at = @At("HEAD"))
    private static void rustvulkan$glVertex(float x, float y, float z, CallbackInfo ci) {
        GuiCapture.imVertex(x, y, z);
    }

    @Inject(method = "glTexCoord2f", at = @At("HEAD"))
    private static void rustvulkan$glTexCoord(float s, float t, CallbackInfo ci) {
        GuiCapture.imTexCoord(s, t);
    }

    @Inject(method = "glNormal3f", at = @At("HEAD"))
    private static void rustvulkan$glNormal(float x, float y, float z, CallbackInfo ci) {
        GuiCapture.imNormal(x, y, z);
    }

    @Inject(method = "color(FFFF)V", at = @At("HEAD"))
    private static void rustvulkan$imColor(float red, float green, float blue, float alpha, CallbackInfo ci) {
        GuiCapture.imColor(red, green, blue, alpha);
    }

    @Inject(method = "glDeleteLists", at = @At("HEAD"))
    private static void rustvulkan$onDeleteLists(int list, int range, CallbackInfo ci) {
        EntityCapture.deleteLists(list, range);
    }

    @Inject(method = "deleteTexture", at = @At("HEAD"))
    private static void rustvulkan$onDeleteTexture(int texture, CallbackInfo ci) {
        EntityTextures.deleted(texture);
    }

    @Inject(method = "glTexImage2D", at = @At("RETURN"))
    private static void rustvulkan$onTextureImage(int target, int level, int internalFormat, int width, int height,
            int border, int format, int type, IntBuffer pixels, CallbackInfo ci) {
        EntityTextures.imageSpecified(target, level, width, height, format, type, pixels);
    }

    @Inject(method = "glTexSubImage2D", at = @At("RETURN"))
    private static void rustvulkan$onTextureSubImage(int target, int level, int x, int y, int width, int height,
            int format, int type, IntBuffer pixels, CallbackInfo ci) {
        EntityTextures.subImage(target, level, x, y, width, height, format, type, pixels);
    }

    @Inject(method = "glTexParameteri", at = @At("RETURN"))
    private static void rustvulkan$onTextureParameter(int target, int name, int value, CallbackInfo ci) {
        EntityTextures.parameterChanged(target, name, value);
    }

    @Inject(method = "glTexParameterf", at = @At("RETURN"))
    private static void rustvulkan$onTextureParameterFloat(int target, int name, float value, CallbackInfo ci) {
        EntityTextures.parameterChanged(target, name, (int) value);
    }

    // Fixed-function fog: every vanilla write funnels through these GlStateManager
    // methods — shadowed so FogCapture never has to query the driver.

    @Inject(method = "enableFog", at = @At("HEAD"))
    private static void rustvulkan$enableFog(CallbackInfo ci) {
        com.rustvulkan.FogCapture.enabled(true);
    }

    @Inject(method = "disableFog", at = @At("HEAD"))
    private static void rustvulkan$disableFog(CallbackInfo ci) {
        com.rustvulkan.FogCapture.enabled(false);
    }

    @Inject(method = "setFog", at = @At("HEAD"))
    private static void rustvulkan$setFog(GlStateManager.FogMode mode, CallbackInfo ci) {
        com.rustvulkan.FogCapture.mode(mode.capabilityId);
    }

    @Inject(method = "setFogDensity", at = @At("HEAD"))
    private static void rustvulkan$setFogDensity(float param, CallbackInfo ci) {
        com.rustvulkan.FogCapture.density(param);
    }

    @Inject(method = "setFogStart", at = @At("HEAD"))
    private static void rustvulkan$setFogStart(float param, CallbackInfo ci) {
        com.rustvulkan.FogCapture.start(param);
    }

    @Inject(method = "setFogEnd", at = @At("HEAD"))
    private static void rustvulkan$setFogEnd(float param, CallbackInfo ci) {
        com.rustvulkan.FogCapture.end(param);
    }

    @Inject(method = "glFog", at = @At("HEAD"))
    private static void rustvulkan$glFog(int pname, FloatBuffer params, CallbackInfo ci) {
        com.rustvulkan.FogCapture.fogParams(pname, params);
    }

    @Inject(method = "glFogi", at = @At("HEAD"))
    private static void rustvulkan$glFogi(int pname, int param, CallbackInfo ci) {
        com.rustvulkan.FogCapture.fogParam(pname, param);
    }

}
