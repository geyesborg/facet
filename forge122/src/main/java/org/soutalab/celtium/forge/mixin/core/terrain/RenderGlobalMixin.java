package org.soutalab.celtium.forge.mixin.core.terrain;

import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import org.soutalab.celtium.harness.HarnessConfig;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.soutalab.celtium.FacetMod;
import org.soutalab.celtium.impl.render.entity.EntityGatherer;
import org.soutalab.celtium.forge.terrain.CeltiumTerrainDriver;

import java.util.*;

// Priority far below the default 1000, as in every mixin class that carries an
// @Overwrite: a foreign body-anchor injection into an overwritten method only
// prepares when the injector's priority is strictly greater than the priority
// the overwrite merged with (Mixin's merged-priority gate), so overwriting
// mixins sit low and default-priority mods keep their injection points. The
// shape is pinned by OverwritePriorityContractTest; the reasoning is in
// COMPAT-FP2-MIXIN-DESIGN-2026-11-30.
@Mixin(value = RenderGlobal.class, priority = 100)
public abstract class RenderGlobalMixin {

    /** How often the renderEntities injection ran; see the note in sodium$renderTileEntities. */
    private int celtium$renderEntitiesInjections;

    /** How often the chunk-layer entry point ran; see the note on renderBlockLayer. */
    private int celtium$blockLayerCalls;

    /**
     * The layers this entry point has been asked for, by name, in first-seen order.
     * <p>
     * The four vanilla layers are not the whole set: GTCEu adds a {@code BLOOM} constant to
     * {@code BlockRenderLayer} ({@code EnumHelper.addEnum}) and renders it by calling back into
     * {@code RenderGlobal.renderBlockLayer} from its own hook in {@code EntityRenderer.renderWorldPass}. A layer that
     * never reaches this method is a layer the native renderer cannot draw, and the log line is what separates "the
     * mod never asked" from "the renderer dropped it".
     */
    private final java.util.Set<String> celtium$blockLayersSeen = new java.util.LinkedHashSet<String>();

    @Shadow
    @Final
    private Map<Integer, DestroyBlockProgress> damagedBlocks;

    @Shadow @Final private Minecraft mc;
    @Shadow
    @Final
    private RenderManager renderManager;

    @Shadow
    protected abstract boolean isOutlineActive(Entity entityIn, Entity viewer, ICamera camera);

    @Shadow
    private WorldClient world;
    @Shadow
    @Final
    private Set<TileEntity> setTileEntities;
    private CeltiumTerrainDriver renderer;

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

    /** Clouds, timed for the frame's pass split (plan §0.227). */
    @Inject(method = "func_180447_b", at = @At("HEAD"), require = 0)
    private void celtium$cloudsTimedBegin(float partialTicks, int pass, double x, double y, double z,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.begin("clouds");
    }

    @Inject(method = "func_180447_b", at = @At("RETURN"), require = 0)
    private void celtium$cloudsTimedEnd(float partialTicks, int pass, double x, double y, double z,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.end("clouds");
    }

    /**
     * Chunk updates, timed inside the world pass (pack-tail-2). renderWorldPass calls updateChunks between
     * setupTerrain and the terrain layers (passes 0 and 2): this is where the game's chunk machinery digests
     * the frame's chunk events, and in a flight scene it is the world pass' largest unnamed span - it sat
     * inside worldRest with the glue.
     */
    @Inject(method = "func_174967_a", at = @At("HEAD"), require = 0)
    private void celtium$wpChunksTimedBegin(long finishTimeNano,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.begin("wpChunks");
    }

    @Inject(method = "func_174967_a", at = @At("RETURN"), require = 0)
    private void celtium$wpChunksTimedEnd(long finishTimeNano,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.end("wpChunks");
    }

    /** Entities, measured inside the world pass and reported but never subtracted from the frame's residual. */
    @Inject(method = {"renderEntities", "func_180446_a"}, at = @At("HEAD"), require = 0)
    private void celtium$entitiesTimedBegin(net.minecraft.entity.Entity entityIn,
            net.minecraft.client.renderer.culling.ICamera camera, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.begin("entities");
    }

    @Inject(method = {"renderEntities", "func_180446_a"}, at = @At("RETURN"), require = 0)
    private void celtium$entitiesTimedEnd(net.minecraft.entity.Entity entityIn,
            net.minecraft.client.renderer.culling.ICamera camera, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.end("entities");
    }

    /**
     * The chunk-visibility traversal, and the sky, timed for the frame's pass split.
     *
     * <p>Both are the largest parts of the {@code world} bracket that had no bracket of their own: the tax-free legs
     * (round 33) put the render bracket at 15-40 ms while {@code terrain} and {@code flush} inside it were single
     * digits, so the remainder - which is this traversal plus the sky - had to be named before anything could be
     * optimised. The descriptors are spelled because {@code renderSky} has two overloads and an overloaded target
     * without one aborts the class define (AGENTS.md).
     */
    @Inject(method = "func_174970_a(Lnet/minecraft/entity/Entity;DLnet/minecraft/client/renderer/culling/ICamera;IZ)V",
            at = @At("HEAD"), require = 0)
    private void celtium$setupTerrainTimedBegin(net.minecraft.entity.Entity viewEntity, double partialTicks,
            net.minecraft.client.renderer.culling.ICamera camera, int frameCount, boolean playerSpectator,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.begin("setupTerrain");
    }

    @Inject(method = "func_174970_a(Lnet/minecraft/entity/Entity;DLnet/minecraft/client/renderer/culling/ICamera;IZ)V",
            at = @At("RETURN"), require = 0)
    private void celtium$setupTerrainTimedEnd(net.minecraft.entity.Entity viewEntity, double partialTicks,
            net.minecraft.client.renderer.culling.ICamera camera, int frameCount, boolean playerSpectator,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.end("setupTerrain");
    }

    @Inject(method = "func_174976_a(FI)V", at = @At("HEAD"), require = 0)
    private void celtium$skyTimedBegin(float partialTicks, int pass,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.begin("sky");
    }

    @Inject(method = "func_174976_a(FI)V", at = @At("RETURN"), require = 0)
    private void celtium$skyTimedEnd(float partialTicks, int pass,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.celtium.vulkan.FramePassTimings.end("sky");
    }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void init(Minecraft minecraft, CallbackInfo ci) {
        this.renderer = new CeltiumTerrainDriver();
    }

    /**
     * Whether this is the game's own RenderGlobal. Celtium has one device and one texture registry, so only that one
     * drives the renderer: a mod that builds a RenderGlobal of its own (ATM3 has several) used to give it a world, which
     * created a second terrain backend that replaced the installed one - and with it the registry holding the block
     * atlas, which is too large to be refilled from the stub's capture. The game's terrain then drew black.
     */
    @Unique
    private boolean celtium$isGameRenderGlobal() {
        return (Object) this == Minecraft.getMinecraft().renderGlobal;
    }

    @Inject(method = "setWorldAndLoadRenderers", at = @At("RETURN"))
    private void onWorldChanged(WorldClient world, CallbackInfo ci) {
        if (!celtium$isGameRenderGlobal()) {
            return;
        }
        this.renderer.setWorld(world);
    }

    /**
     * @reason Redirect to our renderer
     * @author JellySquid
     */
    @Overwrite
    public int getRenderedChunks() {
        if (!celtium$isGameRenderGlobal()) {
            return 0;
        }
        return this.renderer.getVisibleChunkCount();
    }

    /**
     * @reason Redirect the check to our renderer
     * @author JellySquid
     */
    @Overwrite
    public boolean hasNoChunkUpdates() {
        if (!celtium$isGameRenderGlobal()) {
            return true;
        }
        return this.renderer.isTerrainRenderComplete();
    }

    /**
     * @reason Redirect the chunk layer render passes to our renderer
     * @author JellySquid
     */
    @Overwrite
    public int renderBlockLayer(BlockRenderLayer blockLayerIn, double partialTicks, int pass, Entity entityIn) {
        if (!celtium$isGameRenderGlobal()) {
            return 0;
        }
        // One counter, because whether this method runs at all is an open question in the runtime we target:
        // Cleanroom's Kirino replaces EntityRenderer.renderWorld, its classes reference neither renderWorldPass nor
        // renderBlockLayer by name, and yet the terrain draws. Either this entry point is alive (and only the entity
        // and TESR injections are dead) or the terrain comes in somewhere else - and one number settles which.
        celtium$blockLayerCalls++;
        if (celtium$blockLayersSeen.add(String.valueOf(blockLayerIn))) {
            System.out.println("[Celtium] CELTIUM_BLOCKLAYER layer=" + blockLayerIn
                    + " name=" + blockLayerIn.name() + " pass=" + pass
                    + " calls=" + celtium$blockLayerCalls + " layers=" + celtium$blockLayersSeen.size());
        }
        RenderHelper.disableStandardItemLighting();

        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.bindTexture(this.mc.getTextureMapBlocks().getGlTextureId());
        GlStateManager.enableTexture2D();

        this.mc.entityRenderer.enableLightmap();

        double d3 = entityIn.lastTickPosX + (entityIn.posX - entityIn.lastTickPosX) * partialTicks;
        // The terrain draw's camera Y is the eye position, not vanilla's feet Y: the backend
        // strips the model-view translation (whose only content, relative to this feet origin,
        // is the eye-height offset) and re-derives vertex positions from this pose, so a feet
        // pose would displace the terrain one eye height up against the entities and the
        // selection box. See CeltiumTerrainDriver.interpolatedEyeY.
        double d4 = CeltiumTerrainDriver.interpolatedEyeY(
                entityIn.lastTickPosY, entityIn.posY, partialTicks, entityIn.getEyeHeight());
        double d5 = entityIn.lastTickPosZ + (entityIn.posZ - entityIn.lastTickPosZ) * partialTicks;

        this.renderer.drawChunkLayer(blockLayerIn, d3, d4, d5);

        this.mc.entityRenderer.disableLightmap();

        return 1;
    }

    /**
     * @reason Redirect the terrain setup phase to our renderer
     * @author JellySquid
     */
    @Overwrite
    public void setupTerrain(Entity entity, double tick, ICamera camera, int frame, boolean spectator) {
        if (!celtium$isGameRenderGlobal()) {
            return;
        }
        double x = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * tick;
        double y = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * tick;
        double z = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * tick;
        this.renderer.setupTerrain(x, y, z);
    }

    /**
     * @reason Redirect chunk updates to our renderer
     * @author JellySquid
     */
    @Overwrite
    private void markBlocksForUpdate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean important) {
        if (!celtium$isGameRenderGlobal()) {
            return;
        }
        if (celtium$MARK_TRACE) {
            celtium$noteMark(minX, minY, minZ, maxX, maxY, maxZ, important);
        }
        this.renderer.scheduleRebuildForBlockArea(minX, minY, minZ, maxX, maxY, maxZ, important);
    }

    /**
     * The harness's {@code markTrace=true}: how often sections are marked for rebuild, per five seconds. Enigmatica 2
     * Expert keeps ~240 sections pending for a whole run while builds flow; this says whether something re-marks them.
     */
    @Unique
    private static final boolean celtium$MARK_TRACE = HarnessConfig.bool("markTrace", false);
    @Unique
    private static long celtium$markWindowStart;
    @Unique
    private static int celtium$markCalls, celtium$markImportant, celtium$markLines;
    @Unique
    private static final it.unimi.dsi.fastutil.longs.LongOpenHashSet celtium$markSections =
            new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    @Unique
    private static void celtium$noteMark(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean important) {
        celtium$markCalls++;
        if (celtium$markCalls == 50_000 && celtium$markLines < 6) {
            StackTraceElement[] stack = Thread.currentThread().getStackTrace();
            StringBuilder callers = new StringBuilder();
            for (int i = 2; i < Math.min(stack.length, 14); i++) {
                callers.append(" < ").append(stack[i].getClassName()).append('.').append(stack[i].getMethodName());
            }
            System.out.println("[Celtium] CELTIUM_MARK_CALLER box=" + minX + "," + minY + "," + minZ + ".." + maxX + ","
                    + maxY + "," + maxZ + callers);
        }
        if (important) {
            celtium$markImportant++;
        }
        for (int x = minX >> 4; x <= maxX >> 4; x++) {
            for (int y = Math.max(0, minY >> 4); y <= Math.min(15, maxY >> 4); y++) {
                for (int z = minZ >> 4; z <= maxZ >> 4; z++) {
                    celtium$markSections.add(((long) (x & 0x3FFFFF) << 26) | ((long) (z & 0x3FFFFF) << 4) | (y & 0xF));
                }
            }
        }
        long now = System.nanoTime();
        if (celtium$markWindowStart == 0L) {
            celtium$markWindowStart = now;
        } else if (now - celtium$markWindowStart > 5_000_000_000L && celtium$markLines < 30) {
            celtium$markLines++;
            System.out.println("[Celtium] CELTIUM_MARK_TRACE calls=" + celtium$markCalls + " important="
                    + celtium$markImportant + " distinctSections=" + celtium$markSections.size() + " meshed="
                    + 0
                    + " in 5s");
            celtium$markWindowStart = now;
            celtium$markCalls = 0;
            celtium$markImportant = 0;
            celtium$markSections.clear();
        }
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

    @Inject(method = {"loadRenderers", "func_72712_a"}, at = @At("RETURN"))
    private void onReload(CallbackInfo ci) {
        if (!celtium$isGameRenderGlobal()) {
            return;
        }
        this.renderer.reload();
    }

    /**
     * The leaves quality option, applied at the seam vanilla itself uses.
     * <p>
     * The body of {@code loadRenderers} is the one place vanilla drives {@code BlockLeaves.leavesFancy}
     * (for {@code Blocks.LEAVES} and {@code Blocks.LEAVES2}), always from the raw vanilla graphics
     * mode. That flag is what the mesher ultimately reads: it gates same-block face culling in
     * {@code BlockLeaves.shouldSideBeRendered} and picks the render layer in
     * {@code BlockLeaves.getRenderLayer}. Rewriting it here with the option resolved against the
     * vanilla mode gives the celtium leaves-quality setting its consumer; with the option at
     * DEFAULT the value written is exactly vanilla's, and because culling and layer selection read
     * the same flag they cannot disagree when FAST/FANCY pin it. The rewrite is unconditional
     * (vanilla's own calls are), so no later {@code loadRenderers} on any instance can restore the
     * raw value behind the option's back. An inject at RETURN is used rather than a redirect of
     * the {@code setGraphicsLevel} calls because the refmap is empty: a single-name INVOKE target
     * would silently match in only one of the MCP/SRG runtimes.
     */
    @Inject(method = {"loadRenderers", "func_72712_a"}, at = @At("RETURN"))
    private void celtium$applyLeavesQuality(CallbackInfo ci) {
        boolean fancy = FacetMod.options().quality.leavesQuality.isFancy(this.mc.gameSettings.fancyGraphics);
        Blocks.LEAVES.setGraphicsLevel(fancy);
        Blocks.LEAVES2.setGraphicsLevel(fancy);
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
        if (!celtium$isGameRenderGlobal()) {
            return;
        }
        org.soutalab.celtium.vulkan.FramePassTimings.begin("entBlockEntities");
        this.renderer.renderBlockEntities(camera, partialTicks);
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

    /**
     * @reason Replace the debug string
     * @author JellySquid
     */
    @Overwrite
    public String getDebugInfoRenders() {
        // The objective requires the F3 overlay to show which Vulkan device and driver the frame was drawn with, and
        // this line is the overlay's own render-info slot - appending keeps the vanilla chunk counts readable while
        // naming the renderer. Both accessors are static and return "unavailable" before a device exists, so the
        // line is honest on a run that never selected Vulkan.
        String base = celtium$isGameRenderGlobal() ? this.renderer.getChunksDebugString() : "";
        String device = org.soutalab.celtium.vulkan.VulkanContext.deviceSummary();
        String driver = org.soutalab.celtium.vulkan.VulkanContext.driverSummary();
        if (device == null || device.isEmpty()) {
            return base;
        }
        return base + " | Vulkan: " + device + (driver == null || driver.isEmpty() ? "" : " / " + driver);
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
            if(!this.renderer.isEntityVisible(entity)) {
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
}

