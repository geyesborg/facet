package org.soutalab.facet.forge.mixin.features.render.tileentity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityPiston;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The dispatcher's {@code World#getCombinedLight} call in {@code render} is deliberately not
 * wrapped here (item 378, addon connection surface ledger II-4): the per-tick light cache answers
 * inside {@code getCombinedLight} itself (the funnel), so wrapping the call site only made this an
 * instruction point addons could no longer reliably inject on.
 */
@Mixin(TileEntityRendererDispatcher.class)
public class TileEntityRenderDispatcherMixin {
    /**
     * The element toggle for block entities (issue #429 section 13): with the setting off, no TESR body runs.
     * <p>
     * Declared ahead of this class's own bracket pair so a skipped pass cancels before opening the
     * {@code blockEntities} bracket it would then fail to close - the bracket's begin and end stay a pair
     * whether the pass draws or not.
     */
    @Inject(method = {"render(Lnet/minecraft/tileentity/TileEntity;FI)V",
            "func_180546_a(Lnet/minecraft/tileentity/TileEntity;FI)V"},
            at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$blockEntityElementToggle(TileEntity tileEntity, float partialTicks,
            int destroyStage, CallbackInfo info) {
        if (!org.soutalab.facet.impl.render.FacetRenderSettings.blockEntitiesEnabled()) {
            info.cancel();
        }
    }
    /**
     * The {@code blockEntities} world section (diagnosis T1-1 (1e)): every batch a
     * special renderer submits is a block entity draw, whether the renderer draws
     * immediately inside {@code render} or buffers into the batch {@code drawBatch}
     * flushes - so both seats carry the bracket, and the Lane 2 capture seat can
     * classify the draw as a TESR instead of an entity. The bracket is a depth
     * counter beside the timed passes, answerable with the timings off, on the
     * same rule as the other world sections. {@code render}'s SRG name is
     * resolved from the SRG table (func_180546_a); {@code drawBatch} is a Forge
     * method and keeps its name in both environments.
     */
    @Inject(method = {"render(Lnet/minecraft/tileentity/TileEntity;FI)V",
            "func_180546_a(Lnet/minecraft/tileentity/TileEntity;FI)V"}, at = @At("HEAD"), require = 0)
    private void facet$blockEntitiesBegin(TileEntity tileEntity, float partialTicks,
            int destroyStage, CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.begin("blockEntities");
        if (tileEntity instanceof net.minecraft.tileentity.TileEntityBeacon) {
            // The beacon beam bracket (issue #429): inside the blockEntities
            // bracket, so the capture seat can tell the beam's batches apart
            // from the beacon block's own TESR draws and route them to
            // gbuffers_beaconbeam. Closed by the matching end inject below.
            org.soutalab.facet.vulkan.FramePassTimings.begin("beaconBeam");
        }
        facet$pushBlockEntityId(tileEntity);
    }

    @Inject(method = {"render(Lnet/minecraft/tileentity/TileEntity;FI)V",
            "func_180546_a(Lnet/minecraft/tileentity/TileEntity;FI)V"}, at = @At("RETURN"), require = 0)
    private void facet$blockEntitiesEnd(TileEntity tileEntity, float partialTicks,
            int destroyStage, CallbackInfo info) {
        facet$popBlockEntityId();
        if (tileEntity instanceof net.minecraft.tileentity.TileEntityBeacon) {
            org.soutalab.facet.vulkan.FramePassTimings.end("beaconBeam");
        }
        org.soutalab.facet.vulkan.FramePassTimings.end("blockEntities");
    }

    /**
     * The block-entity bracket for one block entity's draws (hunt L-E D-5):
     * the id the active pack's block.properties assigns to the tile entity's
     * block at its metadata, resolved through the same settings seat the face
     * table reads. It rides the block-entity channel, not the entity stack:
     * the capture stamps it as {@code iris_Entity.y} / the
     * {@code blockEntityId} seat while the draw's entity id stays -1 (a TESR
     * renders no entity) - the pre-split form pushed the block id onto the
     * entity stack, which conflated the two id families and left
     * {@code blockEntityId} reading -1 forever. No pack, no registry name or
     * an unmapped block resolves to -1, the repack's "no entity" value. A
     * failure is swallowed like every other capture in this package: the
     * bracket degrades to "no id", never to a broken frame.
     */
    @Unique
    private static void facet$pushBlockEntityId(TileEntity tileEntity) {
        try {
            org.soutalab.facet.vulkan.FacetBackend backend =
                    org.soutalab.facet.vulkan.FacetBackends.current();
            if (backend != null) {
                backend.pushCurrentBlockEntityId(facet$resolveBlockEntityId(tileEntity));
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A capture must never break the frame the game is drawing.
        }
    }

    @Unique
    private static void facet$popBlockEntityId() {
        try {
            org.soutalab.facet.vulkan.FacetBackend backend =
                    org.soutalab.facet.vulkan.FacetBackends.current();
            if (backend != null) {
                backend.popCurrentBlockEntityId();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A capture must never break the frame the game is drawing.
        }
    }

    /**
     * Memo of the last settings instance's per-(block, metadata) resolutions.
     * A block's registry name is fixed for the block's lifetime, so the
     * resolved id is a pure function of (block identity, metadata) under one
     * settings instance - a memo hit is the identical int, including the -1
     * unmapped path. A different settings instance (pack load/unload) drops
     * the memo.
     */
    @Unique
    private static org.soutalab.facet.shader.block_rendering.BlockRenderingSettings facet$idMemoSettings;

    // The inner table is primitive: the memo is probed for every tile entity rendered while a
    // pack's block settings are installed, so a boxed HashMap<Integer, Integer> paid a hash-node
    // probe and an Integer unbox per tile entity per frame. Int2IntOpenHashMap's absent answer
    // is 0, and 0 is a resolvable block id, so a 0 answer is confirmed with containsKey - the
    // only case that pays the second probe; -1 (unmapped) and every other id answer in one.
    @Unique
    private static final java.util.Map<net.minecraft.block.Block,
            it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap>
            facet$idMemoByBlockMeta = new java.util.IdentityHashMap<>();

    @Unique
    private static int facet$resolveBlockEntityId(TileEntity tileEntity) {
        try {
            org.soutalab.facet.shader.block_rendering.BlockRenderingSettings settings =
                    org.soutalab.facet.forge.terrain.FacetTerrainDriver.packBlockSettings();
            if (settings == null || tileEntity == null) {
                return -1;
            }
            net.minecraft.block.Block block = tileEntity.getBlockType();
            if (block == null) {
                return -1;
            }
            int meta = tileEntity.getBlockMetadata();
            if (settings != facet$idMemoSettings) {
                facet$idMemoByBlockMeta.clear();
                facet$idMemoSettings = settings;
            } else {
                it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap byMeta =
                        facet$idMemoByBlockMeta.get(block);
                if (byMeta != null) {
                    int memo = byMeta.get(meta);
                    if (memo != 0 || byMeta.containsKey(meta)) {
                        return memo;
                    }
                }
            }
            net.minecraft.util.ResourceLocation name = block.getRegistryName();
            int resolved = name == null ? -1 : settings.resolveBlockId(
                    new org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId(
                            name.getNamespace(), name.getPath()),
                    meta);
            it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap byMeta =
                    facet$idMemoByBlockMeta.get(block);
            if (byMeta == null) {
                byMeta = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
                facet$idMemoByBlockMeta.put(block, byMeta);
            }
            byMeta.put(meta, resolved);
            return resolved;
        } catch (RuntimeException | LinkageError ignored) {
            return -1;
        }
    }

    @Inject(method = "drawBatch(I)V", at = @At("HEAD"), require = 0)
    private void facet$blockEntitiesBatchBegin(int pass, CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.begin("blockEntities");
    }

    @Inject(method = "drawBatch(I)V", at = @At("RETURN"), require = 0)
    private void facet$blockEntitiesBatchEnd(int pass, CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.end("blockEntities");
    }

    /**
     * @author embeddedt
     * @reason Allow some invalid TEs to still be rendered. Modern vanilla
     * versions do this for all TEs, but we cannot do that here as mods may rely on their TESR not being invoked
     * when the TE is invalid.
     */
    @WrapOperation(method = "getRenderer(Lnet/minecraft/tileentity/TileEntity;)Lnet/minecraft/client/renderer/tileentity/TileEntitySpecialRenderer;", at = @At(value = "INVOKE", target = "Lnet/minecraft/tileentity/TileEntity;isInvalid()Z"))
    private boolean allowSomeInvalidTESRs(TileEntity te, Operation<Boolean> original) {
        if (te instanceof TileEntityPiston) {
            // Pistons invalidate their TE before the chunk renderer has finished the chunk update
            return false;
        }
        return original.call(te);
    }
}
