package org.soutalab.celtium.forge.mixin.core.terrain;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.soutalab.celtium.forge.terrain.CeltiumTerrainDriver;
import org.soutalab.celtium.forge.terrain.RenderGlobalDriverHolder;
import org.soutalab.celtium.impl.render.entity.EntityGatherer;
import org.soutalab.celtium.vulkan.SelectionMatrixDump;

import java.util.List;
import java.util.Set;

// Priority far above the default 1000, as in every mixin class whose body anchors sit in a
// method other mods overwrite: a foreign @Overwrite only spares a body-anchor injection when
// the injector's priority is strictly greater than the priority the overwrite merged with
// (Mixin's merged-priority gate), so the anchors into loadRenderers, renderEntities and
// updateClouds sit high - the mirror image of the low seat the overwriting mixins take.
//
// The anchors live in their own class, apart from RenderGlobalMixin, because priority is a
// class property: RenderGlobalMixin carries RenderGlobal's @Overwrite set and must stay at
// 100, so its anchors were the lowest gate position in the tree. The boundary injections
// (HEAD/RETURN points) stayed with RenderGlobalMixin - the gate exempts them, so moving
// them would have bought nothing but a changed callback order against other mods. The
// shape is pinned by InjectorPriorityContractTest; the per-case reasoning is in
// COMPAT-FP2-INJECTOR-TRIAGE-2026-11-30.
@Mixin(value = RenderGlobal.class, priority = 2000)
public abstract class RenderGlobalAnchorMixin {

    /** How often the renderEntities injection ran; see the note in sodium$renderTileEntities. */
    private int celtium$renderEntitiesInjections;

    @Shadow
    @Final
    private Minecraft mc;

    @Shadow
    @Final
    private RenderManager renderManager;

    @WrapMethod(method = {"drawSelectionBox", "func_72731_b"}, require = 1)
    private void facet$observeSelection(EntityPlayer player, RayTraceResult hit, int mode, float partialTicks,
                                        Operation<Void> original) {
        if (!SelectionMatrixDump.enabled() || mode != 0 || hit == null
                || hit.typeOfHit != RayTraceResult.Type.BLOCK) {
            original.call(player, hit, mode, partialTicks);
            return;
        }
        BlockPos pos = hit.getBlockPos();
        if (pos == null) {
            original.call(player, hit, mode, partialTicks);
            return;
        }
        // RenderGlobal offsets the line by the interpolated player position at feet height.
        double x = player.lastTickPosX + (player.posX - player.lastTickPosX) * partialTicks;
        double y = player.lastTickPosY + (player.posY - player.lastTickPosY) * partialTicks;
        double z = player.lastTickPosZ + (player.posZ - player.lastTickPosZ) * partialTicks;
        SelectionMatrixDump.aroundSelection(pos.getX(), pos.getY(), pos.getZ(), x, y, z,
                () -> original.call(player, hit, mode, partialTicks));
    }

    @Shadow
    protected abstract boolean isOutlineActive(Entity entityIn, Entity viewer, ICamera camera);

    @Shadow
    private WorldClient world;

    @Shadow
    @Final
    private Set<TileEntity> setTileEntities;

    /** This RenderGlobal's terrain driver, owned by RenderGlobalMixin; see RenderGlobalDriverHolder. */
    private CeltiumTerrainDriver celtium$driver() {
        return ((RenderGlobalDriverHolder) (Object) this).celtium$terrainDriver();
    }

    @Redirect(method = {"loadRenderers", "func_72712_a"}, at = @At(value = "FIELD", target = "Lnet/minecraft/client/settings/GameSettings;field_151451_c:I", ordinal = 1))
    private int nullifyBuiltChunkStorage(GameSettings settings) {
        // Do not allow any resources to be allocated
        return 0;
    }

    /**
     * Vanilla's chunk dispatcher with one render builder instead of ten per core.
     * <p>
     * This renderer builds chunks with its own builder, but {@code RenderGlobal} still constructs and polls the vanilla
     * dispatcher, and its default sizing allocates a {@code RegionRenderCacheBuilder} - about 10 MB of direct buffers -
     * per builder: 61 of them on a six-core machine with a 2 GB heap, ~610 MB allocated and zeroed on the client
     * thread while the world is being joined (JFR, world leg: 137 ms in {@code Unsafe.setMemory} under
     * {@code ChunkRenderDispatcher.<init>}). Nothing ever takes a builder from it here, so one is enough.
     */
    @Redirect(method = {"loadRenderers", "func_72712_a"}, at = @At(value = "NEW",
            target = "()Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher;"), require = 1)
    private ChunkRenderDispatcher celtium$smallDispatcher() {
        return new ChunkRenderDispatcher(1);
    }

    @Inject(method = {"renderEntities", "func_180446_a"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/RenderHelper;func_74519_b()V", shift = At.Shift.AFTER, ordinal = 1), cancellable = true, require = 0)
    public void sodium$renderTileEntities(Entity entity, ICamera camera, float partialTicks, CallbackInfo ci, @Local(ordinal = 0) int pass) {
        // Whether this injection runs at all is an open question in the runtime we target: Cleanroom's Kirino
        // replaces EntityRenderer.renderWorld and calls its own renderEntities, and the only callers of
        // RenderGlobal.renderEntities in the sources are inside the replaced method. One bounded line decides it,
        // because removing a hook on the strength of "it cannot run" is how coverage quietly disappears.
        celtium$renderEntitiesInjections++;
        if (celtium$renderEntitiesInjections <= 3) {
            System.out.println("[Celtium] CELTIUM_RENDERENTITIES pass=" + pass
                    + " calls=" + celtium$renderEntitiesInjections);
        }
        // RenderGlobalMixin's celtium$isGameRenderGlobal, inlined: only the game's own
        // RenderGlobal drives the renderer (a mod may build one of its own).
        if ((Object) this != Minecraft.getMinecraft().renderGlobal) {
            return;
        }
        org.soutalab.celtium.vulkan.FramePassTimings.begin("entBlockEntities");
        celtium$driver().renderBlockEntities(camera, partialTicks);
        org.soutalab.celtium.vulkan.FramePassTimings.end("entBlockEntities");

        /*
         * Normally, setTileEntities will be empty because we suppress vanilla chunk rendering. However, some mods
         * inject a custom renderer into the set. So we render any TE we find in it.
         * https://github.com/pau101/Fairy-Lights/blob/8a92f770d69be6fa164d24d7a023d828249423bb/src/main/java/com/pau101/fairylights/client/ClientProxy.java#L203
         */
        org.soutalab.celtium.vulkan.FramePassTimings.begin("entSetTile");
        synchronized(this.setTileEntities) {
            if (!this.setTileEntities.isEmpty()) {
                TileEntityRendererDispatcher.instance.preDrawBatch();
                for (var te : this.setTileEntities) {
                    if (te.shouldRenderInPass(pass)) {
                        TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
                    }
                }
                TileEntityRendererDispatcher.instance.drawBatch(pass);
            }
        }
        org.soutalab.celtium.vulkan.FramePassTimings.end("entSetTile");

        this.mc.entityRenderer.disableLightmap();
        this.mc.profiler.endSection();
        // Cancelling returns before the method's own RETURN, so the "entities" bracket opened at HEAD would never close
        // and the entity pass would land in the world pass's unnamed remainder.
        org.soutalab.celtium.vulkan.FramePassTimings.end("entities");
        ci.cancel();
    }

    private final EntityGatherer celeritas$entityGatherer = new EntityGatherer();

    private List<Entity>[] celeritas$collectedEntities;

    /**
     * @author embeddedt
     * @reason reimplement entity render loop because vanilla's relies on the renderInfos list
     */
    @Inject(method = {"renderEntities", "func_180446_a"}, at = @At(value = "FIELD", target = "Lnet/minecraft/client/renderer/RenderGlobal;field_72755_R:Ljava/util/List;", ordinal = 0))
    private void renderEntities(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci,
                                @Local(ordinal = 1) List<Entity> outlineEntityList,
                                @Local(ordinal = 2) List<Entity> multipassEntityList,
                                @Local(ordinal = 0) double renderViewX,
                                @Local(ordinal = 1) double renderViewY,
                                @Local(ordinal = 2) double renderViewZ) {
        int pass = net.minecraftforge.client.MinecraftForgeClient.getRenderPass();
        // Cache the expensive chunk-membership walk, not a mod's pass predicate: it is evaluated
        // with Forge's actual pass active, and chunk mutation can invalidate membership within the same tick.
        org.soutalab.celtium.vulkan.FramePassTimings.begin("entGather");
        celeritas$collectedEntities = celeritas$entityGatherer.getLoadedEntityList(world, pass);
        org.soutalab.celtium.vulkan.FramePassTimings.end("entGather");
        EntityPlayerSP player = this.mc.player;
        BlockPos.MutableBlockPos entityBlockPos = new BlockPos.MutableBlockPos();
        // Apply entity distance scaling
        Entity.setRenderDistanceWeight(MathHelper.clamp((double)this.mc.gameSettings.renderDistanceChunks / 8.0D, 1.0D, 2.5D) * 1);

        // The entity pass' own split, because `entities` is 54-56 % of the p99 frame's excess and the bracket
        // cannot say which of its four parts owns it: the membership gather (tick-gated), the per-entity cull
        // (every entity, every pass), the draw itself (the model replays), and the block entities that the
        // second injection renders inside the same bracket. Each is a different owner and a different fix.
        // The upstream arrival census (item 727) counts the item frames this pass carries before any culling,
        // pass 0 only, so its gathered number is the total every later stage is compared against.
        if (org.soutalab.celtium.vulkan.UpstreamArrivalCensus.ENABLED && pass == 0) {
            int celtium$gatheredFrames = 0;
            for (Entity celtium$listed : celeritas$collectedEntities[pass]) {
                if (celtium$listed instanceof net.minecraft.entity.item.EntityItemFrame) {
                    celtium$gatheredFrames++;
                }
            }
            org.soutalab.celtium.vulkan.UpstreamArrivalCensus.noteGathered(celtium$gatheredFrames,
                    this.world == null ? 0L : this.world.getTotalWorldTime());
        }
        CeltiumTerrainDriver renderer = celtium$driver();
        org.soutalab.celtium.vulkan.FramePassTimings.begin("entCull");
        for(Entity entity : celeritas$collectedEntities[pass]) {
            boolean celtium$isItemFrame = org.soutalab.celtium.vulkan.UpstreamArrivalCensus.ENABLED
                    && entity instanceof net.minecraft.entity.item.EntityItemFrame;
            // Do regular vanilla checks for visibility
            if(!this.renderManager.shouldRender(entity, camera, renderViewX, renderViewY, renderViewZ) && !entity.isRidingOrBeingRiddenBy(player)) {
                if (celtium$isItemFrame) {
                    org.soutalab.celtium.vulkan.UpstreamArrivalCensus.noteCullShould();
                }
                continue;
            }

            // Check if any corners of the bounding box are in a visible subchunk
            if(!renderer.isEntityVisible(entity)) {
                if (celtium$isItemFrame) {
                    org.soutalab.celtium.vulkan.UpstreamArrivalCensus.noteCullVisible();
                }
                continue;
            }

            boolean isSleeping = renderViewEntity instanceof EntityLivingBase && ((EntityLivingBase) renderViewEntity).isPlayerSleeping();

            if ((entity != renderViewEntity || this.mc.gameSettings.thirdPersonView != 0 || isSleeping)
                    && (entity.posY < 0.0D || entity.posY >= 256.0D || this.world.isBlockLoaded(entityBlockPos.setPos(entity))))
            {
                if (celtium$isItemFrame) {
                    org.soutalab.celtium.vulkan.UpstreamArrivalCensus.noteDispatch();
                }
                org.soutalab.celtium.vulkan.FramePassTimings.begin("entDraw");
                this.renderManager.renderEntityStatic(entity, partialTicks, false);
                org.soutalab.celtium.vulkan.FramePassTimings.end("entDraw");

                if (this.isOutlineActive(entity, renderViewEntity, camera))
                {
                    outlineEntityList.add(entity);
                }

                if (this.renderManager.isRenderMultipass(entity)) {
                    multipassEntityList.add(entity);
                }
            } else if (celtium$isItemFrame) {
                org.soutalab.celtium.vulkan.UpstreamArrivalCensus.noteCullGate();
            }
        }
        org.soutalab.celtium.vulkan.FramePassTimings.end("entCull");
    }

    // The following two redirects force light updates to trigger chunk updates and not check vanilla's chunk renderer
    // flags
    @Redirect(method = {"updateClouds", "func_72734_e"}, at = @At(value = "INVOKE", target = "Lnet/minecraft/client/renderer/chunk/ChunkRenderDispatcher;hasNoFreeRenderBuilders()Z"))
    private boolean alwaysHaveBuilders(ChunkRenderDispatcher instance) {
        return false;
    }

    @Redirect(method = {"updateClouds", "func_72734_e"}, at = @At(value = "INVOKE", target = "Ljava/util/Set;isEmpty()Z", ordinal = 1))
    private boolean alwaysHaveNoTasks(Set instance) {
        return true;
    }
}
