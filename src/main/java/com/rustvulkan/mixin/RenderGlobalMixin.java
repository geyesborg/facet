/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.EntityCapture;
import com.rustvulkan.EntityRenderCache;
import com.rustvulkan.EntityRepeat;
import com.rustvulkan.EntitySectionIndex;
import com.rustvulkan.FogCapture;
import com.rustvulkan.GuiCapture;
import com.rustvulkan.TileEntityLists;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.client.renderer.culling.ICamera;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraftforge.client.MinecraftForgeClient;

import java.util.List;

import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.Slice;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Brackets the entity + tile-entity pass so the capture knows which draws belong to it. */
@Mixin(RenderGlobal.class)
public abstract class RenderGlobalMixin {

    @Inject(method = "renderEntities", at = @At("HEAD"))
    private void rustvulkan$beginEntities(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        EntitySectionIndex.refresh((RenderGlobal) (Object) this);
        EntityRenderCache.refresh(Minecraft.getMinecraft().getRenderManager().entityRenderMap);
        EntityCapture.beginEntityPass();
    }

    // Each loop walks every visible section to find the few holding entities or
    // renderable tile entities; the prebuilt filtered lists keep the original
    // order and hand them only the occupied ones.
    @Redirect(method = "renderEntities", at = @At(value = "FIELD", ordinal = 0,
            target = "Lnet/minecraft/client/renderer/RenderGlobal;renderInfos:Ljava/util/List;",
            opcode = Opcodes.GETFIELD))
    private List<?> rustvulkan$entityInfos(RenderGlobal self) {
        return EntitySectionIndex.entityInfos();
    }

    // The tile-entity loop: the first renderInfos read after the "blockentities"
    // profiler section (an anchor that doesn't depend on counting field reads).
    @Redirect(method = "renderEntities", require = 0,
            slice = @Slice(from = @At(value = "CONSTANT", args = "stringValue=blockentities")),
            at = @At(value = "FIELD", ordinal = 0,
                    target = "Lnet/minecraft/client/renderer/RenderGlobal;renderInfos:Ljava/util/List;",
                    opcode = Opcodes.GETFIELD))
    private List<?> rustvulkan$tileInfos(RenderGlobal self) {
        return EntitySectionIndex.tileInfos();
    }

    @Redirect(method = "renderEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/RenderChunk;getCompiledChunk()Lnet/minecraft/client/renderer/chunk/CompiledChunk;"))
    private CompiledChunk rustvulkan$tileCompiled(RenderChunk chunk) {
        return EntitySectionIndex.tileCompiled(chunk);
    }

    @Inject(method = "renderEntities", at = @At("RETURN"))
    private void rustvulkan$endEntities(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        EntityCapture.endEntityPass();
    }

    // Dig-crack overlay: runs between the block layers and renderEntities. The
    // semantic record (position, stage, state id, packed light, side mask) goes
    // out first — Rust rebuilds the retextured quads from state defs it owns.
    // Only when the record can't run does the GUI scope capture the pass's
    // finished buffer instead (its uv1 carries the per-vertex lightmap).
    @Inject(method = "drawBlockDamageTexture", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$damagedBegin(Tessellator tessellator, BufferBuilder buffer, Entity entity,
            float partialTicks, CallbackInfo ci) {
        if (com.rustvulkan.JavaDamage.active()
                && com.rustvulkan.JavaDamage.render((RenderGlobal) (Object) this, entity, partialTicks)) {
            ci.cancel();
        } else if (com.rustvulkan.NativeDamage.render((RenderGlobal) (Object) this, entity, partialTicks)) {
            ci.cancel();
        } else {
            GuiCapture.open(GuiCapture.Scope.CRACK);
        }
    }

    @Inject(method = "drawBlockDamageTexture", at = @At("RETURN"))
    private void rustvulkan$damagedEnd(Tessellator tessellator, BufferBuilder buffer, Entity entity,
            float partialTicks, CallbackInfo ci) {
        GuiCapture.close();
    }

    // Glowing entities: vanilla replays them into entityOutlineFramebuffer inside
    // renderEntities (between setRenderOutlines(true/false)) and blurs that mask
    // over the scene in renderEntityOutlineFramebuffer. Scope the replay so its
    // draws emit with the outline flag; the composite is a framebuffer blit that
    // the FBO-blit gate already drops.
    @Inject(method = "renderEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderManager;setRenderOutlines(Z)V", ordinal = 0))
    private void rustvulkan$outlineBegin(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        EntityCapture.outline(true);
    }

    @Inject(method = "renderEntities", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/RenderManager;setRenderOutlines(Z)V", ordinal = 1))
    private void rustvulkan$outlineEnd(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        EntityCapture.outline(false);
    }

    /** Crosshair block outline: emit the expanded selection AABB (world space)
     * whenever vanilla decides to draw it — Forge's onDrawBlockHighlight runs
     * first, so a mod that cancels vanilla's draw never reaches this method. */
    @Inject(method = "drawSelectionBox", at = @At("HEAD"))
    private void rustvulkan$selectionBox(EntityPlayer player, RayTraceResult hit, int execute,
            float partialTicks, CallbackInfo ci) {
        EntityCapture.selectionBox(Minecraft.getMinecraft().world, hit, execute);
    }

    /** HEAD of every block layer: world fog on SOLID and the actual atlas sampler
     *  state vanilla draws each layer with are captured first (Rust needs both);
     *  then, while Rust presents terrain ({@code terrain}, on by default), vanilla's
     *  chunk draw is skipped — it only fed the hidden GL window. */
    @Inject(method = "renderBlockLayer(Lnet/minecraft/util/BlockRenderLayer;DILnet/minecraft/entity/Entity;)I",
            at = @At("HEAD"), cancellable = true)
    private void rustvulkan$blockLayer(BlockRenderLayer layer, double partialTicks, int pass, Entity entity,
            CallbackInfoReturnable<Integer> cir) {
        rvLayerStart = System.nanoTime();
        if (layer == BlockRenderLayer.SOLID) {
            FogCapture.capture(false);
        }
        com.rustvulkan.TerrainSamplingCapture.capture(layer);
        com.rustvulkan.JavaTerrain.beginLayer(layer);
        if (EntityCapture.vanillaOff("terrain")) {
            cir.setReturnValue(0);
        }
    }

    @org.spongepowered.asm.mixin.Unique
    private long rvLayerStart;

    /** Client-thread time vanilla's visible-chunk loop (and our hook in it)
     * takes per frame, for the perf line. */
    @Inject(method = "renderBlockLayer(Lnet/minecraft/util/BlockRenderLayer;DILnet/minecraft/entity/Entity;)I",
            at = @At("RETURN"))
    private void rvLayerEnd(BlockRenderLayer layer, double partialTicks, int pass, Entity entity,
            CallbackInfoReturnable<Integer> cir) {
        com.rustvulkan.JavaPerf.phase(5, System.nanoTime() - rvLayerStart);
    }

    @Inject(method = "loadRenderers", at = @At("TAIL"))
    private void rvLoadRenderers(CallbackInfo ci) {
        net.minecraft.client.renderer.chunk.JavaMesher.invalidateStateCaches();
    }

    @Inject(method = "updateChunks", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$skipChunkUploads(long finishTimeNano, CallbackInfo ci) {
        if (EntityCapture.vanillaOff("terrain")) {
            ci.cancel();
        }
    }

    /** The terrain token, read once per {@code setupTerrain}: its redirects below run
     * per render chunk and per face pair, far too often for a token lookup each. */
    @Unique
    private boolean rustvulkan$terrainOff;

    @Inject(method = "setupTerrain", at = @At("HEAD"))
    private void rustvulkan$readTerrainToken(Entity view, double partialTicks, ICamera camera, int frameCount,
            boolean playerSpectator, CallbackInfo ci) {
        rustvulkan$terrainOff = EntityCapture.vanillaOff("terrain");
        // Chunks queued before the token went live (or by anything else) would never
        // drain — updateChunks is cancelled — and a non-empty queue marks the view
        // dirty every frame: the full visible-chunk search, a copy of the queue and a
        // lookup per visible section, every frame, for nothing.
        if (rustvulkan$terrainOff) {
            java.util.Set<?> queued = ((RenderGlobalAccessor) (Object) this).rvChunksToUpdate();
            if (!queued.isEmpty()) {
                queued.clear();
            }
        }
    }

    // The render cache holds entity references: release them as entities leave the
    // client world, and all of them when the world changes.
    @Inject(method = "onEntityRemoved", at = @At("HEAD"))
    private void rustvulkan$forgetEntity(Entity entity, CallbackInfo ci) {
        EntityRenderCache.remove(entity);
        EntityRepeat.remove(entity);
        com.rustvulkan.JavaModelCapture.forgetOwner(entity);
    }

    @Inject(method = "setWorldAndLoadRenderers", at = @At("HEAD"))
    private void rustvulkan$forgetWorld(net.minecraft.client.multiplayer.WorldClient world, CallbackInfo ci) {
        EntityRenderCache.clear();
        EntityRepeat.clear();
        com.rustvulkan.JavaModelCapture.forgetOwnerMaterials();
    }

    // The "rebuildNear" loop walks every visible section each frame only to schedule
    // chunk compiles; with Rust meshing every iteration is a no-op — skip the walk.
    @Redirect(method = "setupTerrain", require = 0,
            slice = @Slice(from = @At(value = "CONSTANT", args = "stringValue=rebuildNear")),
            at = @At(value = "FIELD", ordinal = 0,
                    target = "Lnet/minecraft/client/renderer/RenderGlobal;renderInfos:Ljava/util/List;",
                    opcode = Opcodes.GETFIELD))
    private List<?> rustvulkan$noRebuildNear(RenderGlobal self) {
        return rustvulkan$terrainOff ? java.util.Collections.emptyList()
                : ((RenderGlobalAccessor) self).rvRenderInfos();
    }

    // The "rebuildNear" loop asks the (always empty, see above) compile queue about
    // every visible section each frame; with Rust meshing there is nothing to find.
    @Redirect(method = "setupTerrain", require = 0,
            slice = @Slice(from = @At(value = "CONSTANT", args = "stringValue=rebuildNear")),
            at = @At(value = "INVOKE", ordinal = 0, target = "Ljava/util/Set;contains(Ljava/lang/Object;)Z"))
    private boolean rustvulkan$noQueuedChunk(java.util.Set<?> queued, Object chunk) {
        return !rustvulkan$terrainOff && queued.contains(chunk);
    }

    // Rust meshes terrain, so Java's chunk compilation (synchronous rebuilds near
    // the camera on this thread, the rest on the Chunk Batcher workers) is wasted
    // work competing with Rust's meshing threads: no chunk is ever scheduled.
    @Redirect(method = "setupTerrain", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/RenderChunk;needsUpdate()Z"))
    private boolean rustvulkan$noChunkCompile(RenderChunk chunk) {
        return !rustvulkan$terrainOff && chunk.needsUpdate();
    }

    // Uncompiled chunks have no visibility graph: every face counts as open, so
    // the visible-chunk search (which picks the entities to render) covers the view.
    @Redirect(method = "setupTerrain", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/chunk/CompiledChunk;isVisible(Lnet/minecraft/util/EnumFacing;Lnet/minecraft/util/EnumFacing;)Z"))
    private boolean rustvulkan$openVisibility(CompiledChunk compiled, EnumFacing from, EnumFacing to) {
        return rustvulkan$terrainOff || compiled.isVisible(from, to);
    }

    // With every face open, the search would cover the whole render distance;
    // it only needs to reach the largest entity/tile-entity render range.
    @Inject(method = "getRenderChunkOffset", at = @At("RETURN"), cancellable = true)
    private void rustvulkan$searchRange(BlockPos playerPos, RenderChunk base, EnumFacing facing,
            CallbackInfoReturnable<RenderChunk> cir) {
        RenderChunk next = cir.getReturnValue();
        if (next != null && rustvulkan$terrainOff) {
            BlockPos at = next.getPosition();
            int radius = TileEntityLists.searchRadius() * 16;
            if (Math.abs(at.getX() - playerPos.getX()) > radius || Math.abs(at.getY() - playerPos.getY()) > radius
                    || Math.abs(at.getZ() - playerPos.getZ()) > radius) {
                cir.setReturnValue(null);
            }
        }
    }

    // Tile entities come from the world rather than the (skipped) compile:
    // TileEntityLists puts each section's list on its render chunk once a frame.
    @Inject(method = "renderEntities", at = @At("HEAD"))
    private void rustvulkan$globalTileEntities(Entity view, ICamera camera, float partialTicks, CallbackInfo ci) {
        if (EntityCapture.vanillaOff("terrain") && MinecraftForgeClient.getRenderPass() == 0) {
            TileEntityLists.refresh((RenderGlobal) (Object) this);
        }
    }

    /** HEAD of renderSky: the caller already ran setupFog(-1) incl. Forge callbacks.
     * One dispatch, two implementations: the vanilla surface sky is native in
     * Rust (cancel the method); a provider-installed sky renderer and
     * non-surface skies (the End) are arbitrary GL — the SKY scope emits them
     * through the world-immediate lane and suppresses the hidden draw. */
    @Inject(method = "renderSky(FI)V", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$captureSkyFog(float partialTicks, int pass, CallbackInfo ci) {
        FogCapture.capture(true);
        if (Minecraft.getMinecraft().world.provider.isSurfaceWorld()
                && Minecraft.getMinecraft().world.provider.getSkyRenderer() == null
                && com.rustvulkan.JavaTerrain.replaceSky(partialTicks, pass)) {
            ci.cancel();
            return;
        }
        if (EntityCapture.vanillaOff("sky")
                && Minecraft.getMinecraft().world.provider.isSurfaceWorld()
                && Minecraft.getMinecraft().world.provider.getSkyRenderer() == null) {
            ci.cancel();
            return;
        }
        GuiCapture.open(GuiCapture.Scope.SKY);
    }

    @Inject(method = "renderSky(FI)V", at = @At("RETURN"))
    private void rustvulkan$skyEnd(float partialTicks, int pass, CallbackInfo ci) {
        GuiCapture.close();
    }

    // Vanilla's cloud field: rebuilt and drawn every frame into the hidden
    // framebuffer — Rust draws it from the camera-block cloud state. Same gate
    // as the sky flag the feed publishes (surface world, no custom renderer);
    // a provider-installed cloud renderer goes through the generic lane.
    @Inject(method = "renderClouds(FIDDD)V", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$skipClouds(float partialTicks, int pass, double x, double y, double z,
            CallbackInfo ci) {
        if (Minecraft.getMinecraft().world.provider.isSurfaceWorld()
                && Minecraft.getMinecraft().world.provider.getCloudRenderer() == null
                && com.rustvulkan.JavaTerrain.replaceClouds(partialTicks, pass, x, y, z,
                        ((RenderGlobalAccessor) (Object) this).getRvCloudTickCounter())) {
            ci.cancel();
            return;
        }
        if (EntityCapture.vanillaOff("clouds")
                && Minecraft.getMinecraft().world.provider.isSurfaceWorld()
                && Minecraft.getMinecraft().world.provider.getCloudRenderer() == null) {
            ci.cancel();
            return;
        }
        GuiCapture.open(GuiCapture.Scope.CLOUDS);
    }

    @Inject(method = "renderClouds(FIDDD)V", at = @At("RETURN"))
    private void rustvulkan$cloudsEnd(float partialTicks, int pass, double x, double y, double z,
            CallbackInfo ci) {
        GuiCapture.close();
    }

}
