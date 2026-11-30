package org.soutalab.facet.forge.terrain;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.soutalab.facet.vulkan.terrain.lane1.SectionGeometryRaw;
import org.soutalab.facet.FacetMod;
import org.soutalab.facet.forge.mixin.core.terrain.ActiveRenderInfoAccessor;
import org.soutalab.facet.forge.mixin.core.terrain.ChunkProviderClientAccessor;
import org.soutalab.facet.impl.compat.littletiles.LittleTilesTerrainAdapter;
import org.soutalab.facet.impl.render.terrain.sprite.SpriteUtil;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * The Lane 1 terrain driver (S2-b): facet's own replacement for the retired Celeritas world
 * renderer at the {@code RenderGlobal} seats. It polls the client's loaded-chunk set each tick
 * (no chunk tracker), snapshots changed sections on the render thread, meshes them on the S2-a
 * build scheduler, and uploads the finished geometry to the backend's Lane 1 store; the layer
 * draws themselves are one backend call per vanilla layer.
 * <p>
 * Residency is diffed, not event-driven: a section exists when its chunk is loaded and its
 * storage is non-empty. Block edits arrive through {@link #scheduleRebuildForBlockArea} (the
 * {@code markBlocksForUpdate} seat); everything else - chunk load, chunk unload, world change -
 * falls out of the per-tick diff.
 */
public final class FacetTerrainDriver {

    /** Builds allowed in flight at once; the initial load streams in instead of hitching. */
    private static final int MAX_PENDING_BUILDS = 96;
    /**
     * Snapshots taken per frame at most. The snapshot is render-thread work (a direct
     * chunk-storage read since the Gate G1 fix, ~0.3-0.5 ms per section), and filling the
     * whole pending cap every frame made tick frames cost ~46 ms in the flight scene
     * while the backlog lasted. The flight's steady-state demand is ~3 sections/frame;
     * a budget of 12 drains a load backlog over a second or two without hitching frames.
     */
    private static final int MAX_SNAPSHOTS_PER_FRAME = 12;
    /** Finished builds uploaded per frame at most. */
    private static final int MAX_UPLOADS_PER_FRAME = 160;

    /** The live driver, for the F3 panel and the validation fixture's renderer evidence reads. */
    private static volatile FacetTerrainDriver instance;

    // ---- the video settings seat ----------------------------------------------------------------
    // Pushed by EngineSettingsBridge at config load and whenever the settings screen
    // applies a terrain value. Until the first push the driver behaves exactly as it did
    // before the seat existed: automatic thread count, property-driven build options.
    private static volatile int configuredMeshThreads;
    private static volatile MesherOptions configuredBuildOptions;

    /** Records the settings' mesh-builder values (threads: 0 = automatic). */
    public static void setMeshBuilderSettings(int meshThreads, MesherOptions buildOptions) {
        configuredMeshThreads = Math.max(0, meshThreads);
        configuredBuildOptions = buildOptions;
    }

    // ---- the pack block-settings seat (diagnosis T1-2f) -----------------------------------------
    // Pushed by ShaderPackAccess when a pack activates and cleared when it deactivates:
    // the pack's block.properties settings decide how the face table's mc_Entity column
    // is packed. Until the first push the column keeps the raw registry id.
    private static volatile org.soutalab.facet.shader.block_rendering.BlockRenderingSettings
            configuredPackBlockSettings;
    /** The settings the current face table was built with (identity-compared). */
    private org.soutalab.facet.shader.block_rendering.BlockRenderingSettings faceDataPackSettings;

    /** Records the active pack's block rendering settings (null when no pack is active). */
    public static void setPackBlockSettings(
            org.soutalab.facet.shader.block_rendering.BlockRenderingSettings settings) {
        configuredPackBlockSettings = settings;
    }

    // ---- the pack vertex-requirements seat (diagnosis T1-2) ------------------------------------
    // Pushed by ShaderPackAccess at the same three seats as the block settings:
    // the compiled pack's terrain vertex requirements. They steer both sides of
    // the auxiliary columns - the mesher emits them (through buildOptions) and
    // the resident store arms them (through the backend seat, applied in
    // ensureBuildSide). Until this seat existed the compiled requirements had
    // no production consumer: the mesher always ran with NONE and the store
    // was never told, so the columns were never generated.
    private static volatile org.soutalab.facet.core.shader.TerrainVertexRequirements
            configuredPackVertexRequirements;
    /** The requirements the backend store was last handed (NONE until the first hand-off). */
    private org.soutalab.facet.core.shader.TerrainVertexRequirements appliedPackVertexRequirements =
            org.soutalab.facet.core.shader.TerrainVertexRequirements.NONE;

    /** Records the active pack's terrain vertex requirements (null when no pack is active). */
    public static void setPackVertexRequirements(
            org.soutalab.facet.core.shader.TerrainVertexRequirements requirements) {
        configuredPackVertexRequirements = requirements;
    }

    /** The build options for the next mesh: the settings' ask, with the K2 leg arm's last word. */
    private MesherOptions buildOptions() {
        MesherOptions configured = configuredBuildOptions;
        MesherOptions base = configured == null
                ? MesherOptions.packOffFromProperty()
                : configured;
        if ("false".equals(System.getProperty("facet.terrain.greedy"))) {
            base = base.withGreedyEnabled(false);
        }
        // The pack seat's overlay: while a pack is active its requirements -
        // and packInUse itself, the switch the options document as "a shader
        // pack is in use" - come from the compiled pack, not from the
        // settings' pack-OFF shape. The settings keep the leaf mode and the
        // greedy switch.
        org.soutalab.facet.core.shader.TerrainVertexRequirements packRequirements =
                configuredPackVertexRequirements;
        if (packRequirements != null) {
            base = new MesherOptions(base.leafMode(), true, packRequirements,
                    base.greedyEnabled());
        }
        return base;
    }

    /** The thread count a scheduler created now would use. */
    private static int resolvedMeshThreads() {
        int configured = configuredMeshThreads;
        return configured > 0 ? Math.max(2, configured)
                : Math.max(2, Runtime.getRuntime().availableProcessors() - 2);
    }

    private WorldClient world;
    private TerrainBuildScheduler scheduler;
    private ForgeBlockFaceData faceData;
    private AtlasSpriteIndex spriteIndex;
    /** Face-data build generation (R-125 instruments 1 and 4): 0 until the first build. */
    private int faceDataGeneration;
    private int pushedTextureCellCount = -1;
    private FluidloggedProbe fluids;
    /** LittleTiles form-A seat: inert (one cached boolean per call site) when LT is absent. */
    private final LittleTilesTerrainAdapter littleTiles = new LittleTilesTerrainAdapter();

    /** Section keys (packed) whose geometry is in the backend store. */
    private final LongOpenHashSet resident = new LongOpenHashSet();
    /** Section keys the world currently has, recomputed by the per-tick diff. */
    private final LongOpenHashSet present = new LongOpenHashSet();
    /** Section keys waiting for a (re)build. */
    private final LongOpenHashSet dirty = new LongOpenHashSet();
    /** Sections built while their chunk's light was not yet populated; rebuilt once it is. */
    private final LongOpenHashSet awaitingLight = new LongOpenHashSet();

    /** Light-array fingerprint per resident section, taken when its mesh was built. */
    private final Long2IntOpenHashMap lightFingerprints = new Long2IntOpenHashMap();
    private int lightSweepCursor;

    /**
     * The animated textures of the resident sections, registered per accepted build and
     * re-marked every tick for the visible-only animation gate (see
     * {@link AnimatedTextureActivity}): residency is the gate's set maintenance, so a
     * sprite stays in the set exactly while a section sampling it is in the store.
     */
    private final AnimatedTextureActivity animatedTextures = new AnimatedTextureActivity();

    /** Scratch for one section's animated texture indices, refilled per accepted build. */
    private int[] animatedScratch = new int[64];
    /** The resident keys as one flat array for the sweep, rebuilt only when residency changed. */
    private long[] sweepKeys;
    private boolean sweepKeysDirty = true;
    /** Gates the per-tick bookkeeping (diff, light promotion, fingerprint sweep) to client ticks. */
    private final TickGate tickGate = new TickGate();
    private final Map<Long, CompletableFuture<MeshBuffers>> pending = new HashMap<>();
    /** Frame-counter stamp of each dirty key's current stay in {@link #dirty} (R-124 oldest-age readout). */
    private final Long2LongOpenHashMap dirtySinceFrame = new Long2LongOpenHashMap();
    /** Wall-clock stamp (millis) of each pending key's build issue (R-124 oldest-age readout). */
    private final Long2LongOpenHashMap pendingSinceMillis = new Long2LongOpenHashMap();
    /** setupTerrain calls so far, counted at entry (R-124 layer (i): pairs with the harness's worldFrames). */
    private long setupTerrainCalls;
    /** Builds the drain dropped as failures so far, split by completion shape (R-124 path 3). */
    private long buildFailuresExceptional;
    private long buildFailuresCancelled;
    /** What the dropped exception-completed builds actually threw (R-124 path 3 surface). */
    private final BuildFailureSurface buildFailureSurface = new BuildFailureSurface();

    private int visibleSectionCount;

    /** Sections whose upload the store refused, with the frame at which a retry is due. */
    private final Map<Long, Long> starvedUntil = new HashMap<>();

    /**
     * The block-entity index the per-tick diff maintains for {@link #renderBlockEntities}:
     * tile entities that have a renderer, grouped by the section their render box is
     * contained in, so a frame can skip a whole section the camera cannot see instead of
     * walking every loaded tile entity twice per frame. Tile entities whose render box
     * escapes their section (an infinite box included) sit in
     * {@link #unsectionedTileEntities} and are always tested individually, exactly as the
     * old full walk tested everything.
     */
    private final Map<Long, List<TileEntity>> tileEntitiesBySection = new HashMap<>();
    /** The frustum box of each indexed section, built with the index (never per frame). */
    private final Map<Long, net.minecraft.util.math.AxisAlignedBB> tileEntitySectionBoxes =
            new HashMap<>();
    /** Tile entities the section index cannot early-out (see {@link #tileEntitiesBySection}). */
    private final List<TileEntity> unsectionedTileEntities = new ArrayList<>();
    /** Every tile entity the last index build saw, renderer or not; the freshness check. */
    private int tileEntityPopulation;
    /** Whether the index describes the current world at all (cleared on a world change). */
    private boolean tileEntityIndexBuilt;
    /** setupTerrain calls so far; the refusal cooldown's clock. */
    private long frameCounter;

    /** The G2-30 setup-statistics window; fed only while the pass split is on. */
    private final SetupStats setupStats = new SetupStats();
    /** The pass-split report window the setup statistics last drained beside. */
    private long lastStatsWindow;
    /** Whether the current frame's setup work feeds {@link #setupStats}. */
    private boolean statsActive;
    /** This frame's snapshot / upload / refusal counts, filled by the sub-steps. */
    private int frameSnapshots;
    private int frameUploads;
    private int frameRefusals;

    /** The top-K window {@link #scheduleBuilds} fills per frame: the nearest schedulable sections. */
    private final long[] buildPickKeys = new long[MAX_SNAPSHOTS_PER_FRAME];
    private final double[] buildPickDistances = new double[MAX_SNAPSHOTS_PER_FRAME];

    public FacetTerrainDriver() {
        instance = this;
    }

    /** The live driver, or null before the world renderer exists. */
    public static FacetTerrainDriver instanceNullable() {
        return instance;
    }

    /** The live terrain backend description (same text as the /facet report). */
    public String getTerrainBackendDescription() {
        return org.soutalab.facet.forge.TerrainBackendStatus.describe();
    }

    /** Renderer evidence lines for the validation fixture and the F3 panel. */
    public java.util.List<String> getDebugStrings() {
        java.util.List<String> lines = new java.util.ArrayList<>();
        lines.add("Facet terrain driver (lane1): " + getTerrainBackendDescription());
        lines.add(getChunksDebugString());
        FacetBackend backend = FacetBackends.current();
        if (backend != null) {
            String diagnostics = backend.facet$lane1DiagnosticsSummary();
            if (!diagnostics.isEmpty()) {
                lines.add(diagnostics);
            }
        }
        lines.add(censusLine());
        lines.addAll(buildFailureSurface.detailLines());
        return lines;
    }

    /**
     * The driver's census line: set sizes plus the R-124 terminal readouts - the
     * awaiting-light population no census used to print, the setupTerrain call count
     * (read against the harness's world-frame count to tell a stopped world renderer
     * from a stopped call path), the cumulative build-failure split, and the oldest
     * queue ages (tail starvation and the pending reading's cross-check). When
     * LittleTiles is loaded, the form A adapter's census rides at the end (its
     * fragment is empty otherwise, keeping the line byte-identical without the mod).
     */
    String censusLine() {
        return "driver resident=" + resident.size() + " present=" + present.size()
                + " pending=" + pending.size() + " dirty=" + dirty.size()
                + " visible=" + visibleSectionCount
                + " awaitingLight=" + awaitingLight.size()
                + " terrainSetupCalls=" + setupTerrainCalls
                + " buildFailures=" + (buildFailuresExceptional + buildFailuresCancelled)
                + " buildFailuresExceptional=" + buildFailuresExceptional
                + " buildFailuresCancelled=" + buildFailuresCancelled
                + buildFailureSurface.censusFragment()
                + " oldestDirtyAgeFrames=" + oldestDirtyAgeFrames()
                + " oldestPendingAgeMs=" + oldestPendingAgeMillis()
                + littleTiles.censusFragment();
    }


    private static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFF) << 42) | ((long) (z & 0x3FFFFF) << 20) | (y & 0xFFFFF);
    }

    private static int keyX(long key) {
        int v = (int) (key >> 42) & 0x3FFFFF;
        return v >= 0x200000 ? v - 0x400000 : v;
    }

    private static int keyZ(long key) {
        int v = (int) (key >> 20) & 0x3FFFFF;
        return v >= 0x200000 ? v - 0x400000 : v;
    }

    private static int keyY(long key) {
        return (int) (key & 0xFFFFF);
    }

    /**
     * Queues a section for (re)build, stamping the start of its current stay in
     * {@link #dirty} for the oldest-age readout.
     *
     * @return true when the section was newly queued (a supply event for the caller's census)
     */
    private boolean markDirty(long k) {
        boolean added = dirty.add(k);
        if (added) {
            dirtySinceFrame.put(k, frameCounter);
        }
        return added;
    }

    /** Removes a section from the build queue and from the age stamps with it. */
    private void unmarkDirty(long k) {
        dirty.remove(k);
        dirtySinceFrame.remove(k);
    }

    /** Frames since the longest-waiting dirty section entered the queue; 0 when the queue is empty. */
    long oldestDirtyAgeFrames() {
        if (dirtySinceFrame.isEmpty()) {
            return 0L;
        }
        long oldest = Long.MAX_VALUE;
        for (long stamp : dirtySinceFrame.values()) {
            oldest = Math.min(oldest, stamp);
        }
        return Math.max(0L, frameCounter - oldest);
    }

    /** Milliseconds since the oldest in-flight build was issued; 0 when nothing is in flight. */
    long oldestPendingAgeMillis() {
        if (pendingSinceMillis.isEmpty()) {
            return 0L;
        }
        long oldest = Long.MAX_VALUE;
        for (long stamp : pendingSinceMillis.values()) {
            oldest = Math.min(oldest, stamp);
        }
        return Math.max(0L, System.currentTimeMillis() - oldest);
    }

    /** Counts one build the drain is dropping, split by how its future completed. */
    private void noteBuildFailure(boolean exceptional) {
        if (exceptional) {
            buildFailuresExceptional++;
        } else {
            buildFailuresCancelled++;
        }
        if (statsActive) {
            setupStats.noteBuildFailure(exceptional);
        }
    }

    /**
     * The tick gate for the driver's per-tick bookkeeping: chunk loads, unloads and relights
     * land on client ticks, so the loaded-set diff and the light sweep are due only when the
     * world time actually advances - not on every render frame (ruling section 1.3, CPU-1/2).
     * While time is frozen (pause, lag) nothing is due; a world switch resets the gate so the
     * first frame of the new world always syncs.
     */
    static final class TickGate {
        private long lastAccepted = Long.MIN_VALUE;

        /** {@return true} exactly when {@code worldTime} differs from the last accepted value. */
        boolean advance(long worldTime) {
            if (worldTime == lastAccepted) {
                return false;
            }
            lastAccepted = worldTime;
            return true;
        }

        void reset() {
            lastAccepted = Long.MIN_VALUE;
        }
    }

    /**
     * The window counters behind {@code FACET_LANE1_SETUP_STATS} (G2-30's added
     * instruments): primitive counts the driver feeds only while the pass split is on,
     * drained into one line per pass-split report window. The line is the observation
     * seat for the P0 fixes - {@code markArea*} for the block-area expansion,
     * {@code terrainUpdateAllCalls} for the all-sections reload (the vanilla
     * notification path that used to trigger it was cut by P0-1, so the count
     * now reads only genuine reloads),
     * {@code refusedUploads} for the slab completion currency - and {@code tint*} carries
     * the scanner's tint share, accumulated there without brackets. The R-124 additions
     * split the dirty queue's supply by source ({@code dirtyAddedByDiff} for the loaded-set
     * diff, {@code dirtyAddedBySweep} for the light-fingerprint sweep; {@code markAreaAdded}
     * was already here) against the window's {@code snapshots} outflow, and count the builds
     * the drain dropped ({@code buildFailures*}) that used to leave no trace at all.
     */
    static final class SetupStats {
        private long frames;
        private long tickFrames;
        private long snapshots;
        private long snapshotsMax;
        private long dirtySum;
        private long dirtyMax;
        private long pendingSum;
        private long uploads;
        private long uploadsMax;
        private long refusedUploads;
        private long markAreaCalls;
        private long markAreaAdded;
        private long dirtyAddedByDiff;
        private long dirtyAddedBySweep;
        private long buildFailuresExceptional;
        private long buildFailuresCancelled;
        private long terrainUpdateAllCalls;

        void noteFrame(boolean tick, int frameSnapshots, int frameUploads, int frameRefusals,
                       int dirtySize, int pendingSize) {
            frames++;
            if (tick) {
                tickFrames++;
            }
            snapshots += frameSnapshots;
            snapshotsMax = Math.max(snapshotsMax, frameSnapshots);
            dirtySum += dirtySize;
            dirtyMax = Math.max(dirtyMax, dirtySize);
            pendingSum += pendingSize;
            uploads += frameUploads;
            uploadsMax = Math.max(uploadsMax, frameUploads);
            refusedUploads += frameRefusals;
        }

        void noteMarkArea(int added) {
            markAreaCalls++;
            markAreaAdded += added;
        }

        void noteDirtyAddedByDiff(int added) {
            dirtyAddedByDiff += added;
        }

        void noteDirtyAddedBySweep(int added) {
            dirtyAddedBySweep += added;
        }

        void noteBuildFailure(boolean exceptional) {
            if (exceptional) {
                buildFailuresExceptional++;
            } else {
                buildFailuresCancelled++;
            }
        }

        void noteTerrainUpdateAll() {
            terrainUpdateAllCalls++;
        }

        /** {@return the window's one line, resetting every counter}; null when no frame was counted. */
        String drainLine(long tintCells, long tintNanos) {
            if (frames == 0L) {
                return null;
            }
            String line = "frames=" + frames
                    + " tickFrames=" + tickFrames
                    + " snapshots=" + snapshots
                    + " snapshotsMax=" + snapshotsMax
                    + " dirtyAvg=" + (dirtySum / frames)
                    + " dirtyMax=" + dirtyMax
                    + " pendingAvg=" + (pendingSum / frames)
                    + " uploads=" + uploads
                    + " uploadsMax=" + uploadsMax
                    + " refusedUploads=" + refusedUploads
                    + " markAreaCalls=" + markAreaCalls
                    + " markAreaAdded=" + markAreaAdded
                    + " dirtyAddedByDiff=" + dirtyAddedByDiff
                    + " dirtyAddedBySweep=" + dirtyAddedBySweep
                    + " buildFailures=" + (buildFailuresExceptional + buildFailuresCancelled)
                    + " buildFailuresExceptional=" + buildFailuresExceptional
                    + " buildFailuresCancelled=" + buildFailuresCancelled
                    + " terrainUpdateAllCalls=" + terrainUpdateAllCalls
                    + " tintCells=" + tintCells
                    + " tintMs=" + String.format(java.util.Locale.ROOT, "%.3f", tintNanos / 1_000_000.0);
            frames = 0L;
            tickFrames = 0L;
            snapshots = 0L;
            snapshotsMax = 0L;
            dirtySum = 0L;
            dirtyMax = 0L;
            pendingSum = 0L;
            uploads = 0L;
            uploadsMax = 0L;
            refusedUploads = 0L;
            markAreaCalls = 0L;
            markAreaAdded = 0L;
            dirtyAddedByDiff = 0L;
            dirtyAddedBySweep = 0L;
            buildFailuresExceptional = 0L;
            buildFailuresCancelled = 0L;
            terrainUpdateAllCalls = 0L;
            return line;
        }
    }

    // ------------------------------------------------------------------
    // Lifecycle (RenderGlobalMixin seats)
    // ------------------------------------------------------------------

    public void setWorld(WorldClient world) {
        if (this.world == world) {
            return;
        }
        FacetBackend backend = FacetBackends.current();
        if (backend != null) {
            for (long k : resident) {
                backend.facet$lane1RemoveSection(keyX(k), keyY(k), keyZ(k));
            }
        }
        resident.clear();
        animatedTextures.clear();
        lightFingerprints.clear();
        present.clear();
        tileEntitiesBySection.clear();
        tileEntitySectionBoxes.clear();
        unsectionedTileEntities.clear();
        tileEntityPopulation = 0;
        tileEntityIndexBuilt = false;
        dirty.clear();
        dirtySinceFrame.clear();
        tickGate.reset();
        sweepKeysDirty = true;
        for (CompletableFuture<MeshBuffers> future : pending.values()) {
            future.cancel(false);
        }
        pending.clear();
        pendingSinceMillis.clear();
        littleTiles.reset();
        this.world = world;
    }

    /** Resource reload: the atlas changed, so every resident section is stale. */
    public void reload() {
        if (org.soutalab.facet.vulkan.FramePassTimings.passSplitEnabled()) {
            setupStats.noteTerrainUpdateAll();
        }
        if (scheduler != null && scheduler.meshThreads() != resolvedMeshThreads()) {
            // The settings' thread count changed since this scheduler was built: retire
            // it (in-flight builds finish on the old pools) so the next build recreates
            // it at the new size in ensureBuildSide.
            scheduler.close();
            scheduler = null;
        }
        faceData = null;
        dirty.addAll(resident);
        for (long k : resident) {
            if (!dirtySinceFrame.containsKey(k)) {
                dirtySinceFrame.put(k, frameCounter);
            }
        }
    }

    public void scheduleRebuildForBlockArea(int minX, int minY, int minZ,
                                            int maxX, int maxY, int maxZ, boolean important) {
        boolean stats = org.soutalab.facet.vulkan.FramePassTimings.passSplitEnabled();
        int added = 0;
        // A neighbor section joins only on an axis where the area actually touches
        // the shared face: a block on the low edge ((coord & 15) == 0) can change the
        // face the low neighbor shows, one on the high edge (== 15) the high
        // neighbor's. The old form expanded by one section on every axis
        // unconditionally, queueing up to 26 neighbors for a one-block change (P0-2).
        int x0 = minX >> 4, x1 = maxX >> 4;
        int y0 = minY >> 4, y1 = maxY >> 4;
        int z0 = minZ >> 4, z1 = maxZ >> 4;
        if ((minX & 15) == 0) x0--;
        if ((maxX & 15) == 15) x1++;
        if ((minY & 15) == 0) y0--;
        if ((maxY & 15) == 15) y1++;
        if ((minZ & 15) == 0) z0--;
        if ((maxZ & 15) == 15) z1++;
        for (int x = x0; x <= x1; x++) {
            for (int y = Math.max(0, y0); y <= Math.min(15, y1); y++) {
                for (int z = z0; z <= z1; z++) {
                    long k = key(x, y, z);
                    // A section already queued - in dirty, or with its build in
                    // flight in pending - is not re-queued: the queued build is
                    // the rebuild.
                    if (present.contains(k) && !pending.containsKey(k) && markDirty(k)) {
                        added++;
                    }
                }
            }
        }
        if (stats) {
            setupStats.noteMarkArea(added);
        }
    }

    /**
     * The entity-culling seat: an entity is culled only when its section exists in the world
     * but has no geometry yet and none is coming - residency, not frustum visibility (the draw
     * stage frustum-culls terrain itself; an entity culled on a stale visibility set would pop).
     */
    public boolean isEntityVisible(net.minecraft.entity.Entity entity) {
        int sx = net.minecraft.util.math.MathHelper.floor(entity.posX) >> 4;
        int sy = net.minecraft.util.math.MathHelper.floor(entity.posY) >> 4;
        int sz = net.minecraft.util.math.MathHelper.floor(entity.posZ) >> 4;
        long k = key(sx, sy, sz);
        return resident.contains(k) || pending.containsKey(k) || dirty.contains(k)
                || !present.contains(k);
    }

    public int getVisibleChunkCount() {
        return visibleSectionCount;
    }

    public boolean isTerrainRenderComplete() {
        return pending.isEmpty() && dirty.isEmpty();
    }

    public String getChunksDebugString() {
        FacetBackend backend = FacetBackends.current();
        int sections = backend == null ? 0 : backend.facet$lane1SectionCount();
        return "C: " + visibleSectionCount + "/" + sections
                + " (lane1 pending=" + pending.size() + " dirty=" + dirty.size() + ")";
    }

    // ------------------------------------------------------------------
    // Per-frame work
    // ------------------------------------------------------------------

    /**
     * The setupTerrain seat: diff the loaded sections, schedule builds for what changed, and
     * upload what finished. Runs on the render thread before the layer draws.
     */
    public void setupTerrain(double cameraX, double cameraY, double cameraZ) {
        setupTerrainCalls++;
        if (world == null) {
            return;
        }
        // The setup statistics print on the pass split's own report cadence: when its
        // closed-window count moves, the accumulated window drains beside its line.
        long windows = org.soutalab.facet.vulkan.FramePassTimings.reportWindows();
        if (windows != lastStatsWindow) {
            lastStatsWindow = windows;
            String line = setupStats.drainLine(ForgeSectionScanner.drainTintCells(),
                    ForgeSectionScanner.drainTintNanos());
            if (line != null) {
                // The slab segment rides the same line (D11-a instrument): resident count,
                // per-slab occupancy and the refusal split, read live at the drain.
                FacetBackend backend = FacetBackends.current();
                String slab = backend == null ? "" : backend.facet$lane1SlabSummary();
                if (!slab.isEmpty()) {
                    line += " " + slab;
                }
                System.out.println("[Facet] FACET_LANE1_SETUP_STATS " + line);
            }
        }
        statsActive = org.soutalab.facet.vulkan.FramePassTimings.passSplitEnabled();
        frameSnapshots = 0;
        frameUploads = 0;
        frameRefusals = 0;
        ensureBuildSide();
        // Per-tick bookkeeping: the loaded-set diff, the light promotion and the fingerprint
        // sweep only have new information when a client tick lands, so they run on tick
        // boundaries instead of re-scanning the whole resident set every render frame.
        // Drains and build scheduling stay per-frame (they are budgeted and event-shaped).
        // The st* brackets are the G2-30 rewiring of the pass split's dead slots onto these
        // real boundaries: inclusive and report-only, they never steer the work.
        boolean tick = tickGate.advance(world.getTotalWorldTime());
        if (tick) {
            org.soutalab.facet.vulkan.FramePassTimings.begin("stEvents");
            try {
                diffLoadedSections();
                promoteAwaitingLight();
            } finally {
                org.soutalab.facet.vulkan.FramePassTimings.end("stEvents");
            }
            org.soutalab.facet.vulkan.FramePassTimings.begin("stUpdate");
            try {
                sweepLightFingerprints();
            } finally {
                org.soutalab.facet.vulkan.FramePassTimings.end("stUpdate");
            }
            if (LittleTilesTerrainAdapter.present()) {
                littleTiles.pollDirty(world, (sx, sy, sz) -> {
                    long k = key(sx, sy, sz);
                    if (present.contains(k)) {
                        markDirty(k);
                    }
                });
            }
        }
        org.soutalab.facet.vulkan.FramePassTimings.begin("stUpload");
        try {
            drainFinishedBuilds();
        } finally {
            org.soutalab.facet.vulkan.FramePassTimings.end("stUpload");
        }
        scheduleBuilds(cameraX, cameraY, cameraZ);
        visibleSectionCount = resident.size();
        if (statsActive) {
            setupStats.noteFrame(tick, frameSnapshots, frameUploads, frameRefusals,
                    dirty.size(), pending.size());
        }
    }

    private void ensureBuildSide() {
        if (scheduler == null) {
            int configured = configuredMeshThreads;
            scheduler = configured > 0
                    ? new TerrainBuildScheduler(Math.max(2, configured))
                    : new TerrainBuildScheduler();
            fluids = FluidloggedProbe.resolve();
        }
        if (faceData != null && faceDataPackSettings != configuredPackBlockSettings) {
            // The pack changed under a built table (diagnosis T1-2f): the mc_Entity
            // column was packed against the previous settings. Drop the table - it is
            // rebuilt below against the current settings - and requeue every present
            // section so its slab rows are rewritten with the new ids.
            faceData = null;
            for (long k : present) {
                markDirty(k);
            }
        }
        org.soutalab.facet.core.shader.TerrainVertexRequirements wantedRequirements =
                configuredPackVertexRequirements != null
                        ? configuredPackVertexRequirements
                        : org.soutalab.facet.core.shader.TerrainVertexRequirements.NONE;
        if (!wantedRequirements.equals(appliedPackVertexRequirements)) {
            // The pack's vertex requirements changed (diagnosis T1-2): hand the
            // new set to the resident store - it materializes or releases the
            // auxiliary columns from retained values where it can - and requeue
            // every present section, so sections whose uploads predate the
            // requirements are remeshed with the columns the mesher now emits.
            // Until a backend exists there is no store to hand to (a fresh
            // store starts at NONE, so only a non-NONE want waits).
            FacetBackend backend = FacetBackends.current();
            if (backend != null) {
                backend.facet$lane1SetVertexRequirements(wantedRequirements);
                appliedPackVertexRequirements = wantedRequirements;
                for (long k : present) {
                    markDirty(k);
                }
            } else if (wantedRequirements
                    == org.soutalab.facet.core.shader.TerrainVertexRequirements.NONE) {
                appliedPackVertexRequirements = wantedRequirements;
            }
        }
        if (faceData == null) {
            spriteIndex = new AtlasSpriteIndex();
            int atlasPx = atlasWidthPx();
            spriteIndex.setAtlasSize(atlasPx, atlasPx);
            faceData = ForgeBlockFaceData.build(spriteIndex, configuredPackBlockSettings);
            faceDataPackSettings = configuredPackBlockSettings;
            faceDataGeneration++;
            // The new index renumbers every sprite: the animation ledger's entries name
            // indices of the previous numbering and are dropped, to be re-registered as
            // the resident sections' rebuilds are accepted.
            animatedTextures.clear();
            noteFaceTableCensus(atlasPx);
        }
        pushTextureCellTableIfGrown();
    }

    /**
     * R-125 instruments 1 and 5: notes the just-built face table into the censuses - the
     * watched states' baked (texture, cell) rows, the missing sprite's index and cell, the
     * sprite occupying cell (0, 0), and the watched state ids the mesher's path census
     * counts. The readings are taken from the built table and the index as they stand, so
     * the verification summary can be compared against the slab census of the same run.
     */
    private void noteFaceTableCensus(int atlasPx) {
        var watched = new ArrayList<org.soutalab.facet.vulkan.FaceTableCensus.WatchedFace>();
        var watchedStateIds = new java.util.ArrayList<Integer>();
        for (String spec : org.soutalab.facet.vulkan.FaceTableCensus.watchSpecs()) {
            int cut = spec.lastIndexOf(':');
            net.minecraft.block.Block block = null;
            int meta = -1;
            if (cut > 0) {
                try {
                    meta = Integer.parseInt(spec.substring(cut + 1).trim());
                    block = net.minecraft.block.Block.REGISTRY.getObject(
                            new net.minecraft.util.ResourceLocation(spec.substring(0, cut).trim()));
                } catch (RuntimeException ignored) {
                    // Unparseable spec: reported unresolved below, like an unknown block.
                }
            }
            if (block == null || meta < 0) {
                watched.add(new org.soutalab.facet.vulkan.FaceTableCensus.WatchedFace(
                        spec, -1, null, null));
                continue;
            }
            int stateId = net.minecraft.block.Block.BLOCK_STATE_IDS.get(block.getStateFromMeta(meta));
            int[] textures = new int[6];
            int[] cells = new int[6];
            for (int dir = 0; dir < 6; dir++) {
                textures[dir] = faceData.faceTexture(stateId, dir);
                cells[dir] = faceData.faceCell(stateId, dir);
            }
            watched.add(new org.soutalab.facet.vulkan.FaceTableCensus.WatchedFace(
                    spec, stateId, textures, cells));
            watchedStateIds.add(stateId);
        }
        net.minecraft.client.renderer.texture.TextureAtlasSprite missingSprite =
                Minecraft.getMinecraft().getTextureMapBlocks().getMissingSprite();
        net.minecraft.client.renderer.texture.TextureAtlasSprite atCell00 = spriteIndex.spriteAtCell(0);
        org.soutalab.facet.vulkan.FaceTableCensus.noteBuild(
                faceDataGeneration, atlasPx, atlasPx, spriteIndex.size(), watched,
                missingSprite == null ? null : missingSprite.getIconName(),
                spriteIndex.indexOf(missingSprite), spriteIndex.cellFor(missingSprite),
                atCell00 == null ? null : atCell00.getIconName(),
                spriteIndex.indexOf(atCell00), spriteIndex.spritesAtCell(0));
        int[] stateIds = new int[watchedStateIds.size()];
        for (int i = 0; i < stateIds.length; i++) {
            stateIds[i] = watchedStateIds.get(i);
        }
        org.soutalab.facet.vulkan.SectionQuadCensus.noteWatchedStates(stateIds);
    }

    /**
     * The general stream's shaders resolve a quad's texture index through the backend's texture-cell
     * table; push a fresh snapshot whenever meshing has indexed new sprites since the last push.
     */
    private void pushTextureCellTableIfGrown() {
        if (spriteIndex == null || spriteIndex.size() == pushedTextureCellCount) {
            return;
        }
        var backend = org.soutalab.facet.vulkan.FacetBackends.current();
        if (backend == null) {
            return;
        }
        backend.facet$setTextureCellTable(spriteIndex.cellTable());
        backend.facet$setTextureRectTable(spriteIndex.rectTable());
        // The R-125 rect-hash census names pattern rectangles by sprite; the names ride
        // with the same growth event as the tables they index.
        org.soutalab.facet.vulkan.AtlasRectHashCensus.noteSpriteNames(spriteIndex.spriteNames());
        pushedTextureCellCount = spriteIndex.size();
    }

    /** The block atlas' pixel width, derived from one known sprite's UV span. */
    private int atlasWidthPx() {
        try {
            var sprite = Minecraft.getMinecraft().getTextureMapBlocks()
                    .getAtlasSprite("minecraft:blocks/stone");
            float span = sprite.getMaxU() - sprite.getMinU();
            if (span > 0.0001f) {
                return Math.round(sprite.getIconWidth() / span);
            }
        } catch (RuntimeException ignored) {
            // No atlas yet (menu-time driver): the default below is corrected on the next reload.
        }
        return 1024;
    }

    private final LongOpenHashSet populatedChunks = new LongOpenHashSet();

    private void diffLoadedSections() {
        present.clear();
        populatedChunks.clear();
        ChunkProviderClient provider = world.getChunkProvider();
        if (provider instanceof ChunkProviderClientAccessor accessor) {
            for (Chunk chunk : accessor.celeritas$getLoadedChunks().values()) {
                if (chunk == null || chunk.isEmpty()) {
                    continue;
                }
                if (chunk.isLightPopulated()) {
                    populatedChunks.add(net.minecraft.util.math.ChunkPos.asLong(chunk.x, chunk.z));
                }
                ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
                for (int y = 0; y < storages.length; y++) {
                    ExtendedBlockStorage storage = storages[y];
                    if (storage != null && !storage.isEmpty()) {
                        present.add(key(chunk.x, y, chunk.z));
                    }
                }
            }
        }
        rebuildTileEntityIndex(provider);
        FacetBackend backend = FacetBackends.current();
        // Sections that vanished: unload from the store.
        LongIterator residentIt = resident.iterator();
        while (residentIt.hasNext()) {
            long k = residentIt.nextLong();
            if (!present.contains(k)) {
                if (backend != null) {
                    backend.facet$lane1RemoveSection(keyX(k), keyY(k), keyZ(k));
                }
                residentIt.remove();
                animatedTextures.removeSection(k);
                sweepKeysDirty = true;
                lightFingerprints.remove(k);
                unmarkDirty(k);
                CompletableFuture<MeshBuffers> stale = pending.remove(k);
                if (stale != null) {
                    pendingSinceMillis.remove(k);
                    stale.cancel(false);
                }
            }
        }
        // Sections that appeared: build.
        int addedByDiff = 0;
        LongIterator presentIt = present.iterator();
        while (presentIt.hasNext()) {
            long k = presentIt.nextLong();
            if (!resident.contains(k) && !pending.containsKey(k) && markDirty(k)) {
                addedByDiff++;
            }
        }
        if (statsActive && addedByDiff > 0) {
            setupStats.noteDirtyAddedByDiff(addedByDiff);
        }
    }

    /**
     * Rebuilds the block-entity index from the loaded chunks' own tile-entity maps, on
     * the tick boundary that already walks every loaded chunk for the section diff. The
     * world's loaded list is fed by the same chunk load/unload events, so the two
     * populations agree in steady state; {@link #renderBlockEntities} compares them and
     * falls back to the full walk whenever they disagree, so a population the index
     * somehow missed is rendered the old way for those frames, never dropped.
     * <p>
     * Classification happens here, at tick rate, not per frame: a tile entity joins a
     * section's list only when its render box is contained in that section (the one case
     * where the section's frustum verdict implies the box's). A box that cannot be asked
     * - null, or a mod box that throws when read - cannot be proven contained and goes
     * to the unsectioned list, which the frame tests individually as before.
     */
    private void rebuildTileEntityIndex(ChunkProviderClient provider) {
        tileEntitiesBySection.clear();
        tileEntitySectionBoxes.clear();
        unsectionedTileEntities.clear();
        tileEntityPopulation = 0;
        tileEntityIndexBuilt = false;
        if (!(provider instanceof ChunkProviderClientAccessor accessor)) {
            return;
        }
        tileEntityIndexBuilt = true;
        for (Chunk chunk : accessor.celeritas$getLoadedChunks().values()) {
            if (chunk == null) {
                continue;
            }
            for (TileEntity te : chunk.getTileEntityMap().values()) {
                tileEntityPopulation++;
                if (TileEntityRendererDispatcher.instance.getRenderer(te) == null) {
                    continue;
                }
                net.minecraft.util.math.BlockPos pos = te.getPos();
                boolean sectioned = false;
                if (pos != null) {
                    int sx = pos.getX() >> 4;
                    int sy = pos.getY() >> 4;
                    int sz = pos.getZ() >> 4;
                    net.minecraft.util.math.AxisAlignedBB box = null;
                    try {
                        box = te.getRenderBoundingBox();
                    } catch (RuntimeException ignored) {
                        // A box that throws when read cannot be proven contained.
                    }
                    if (renderBoxContainedInSection(box, sx, sy, sz)) {
                        long k = key(sx, sy, sz);
                        tileEntitiesBySection
                                .computeIfAbsent(k, absent -> new ArrayList<>())
                                .add(te);
                        tileEntitySectionBoxes.computeIfAbsent(k, absent ->
                                new net.minecraft.util.math.AxisAlignedBB(
                                        sx * 16.0, sy * 16.0, sz * 16.0,
                                        sx * 16.0 + 16.0, sy * 16.0 + 16.0, sz * 16.0 + 16.0));
                        sectioned = true;
                    }
                }
                if (!sectioned) {
                    unsectionedTileEntities.add(te);
                }
            }
        }
    }

    /**
     * Whether a tile entity's render box lies entirely inside its own section's cell -
     * the only case where the section's frustum verdict implies the box's: a box that
     * reaches past the cell (an infinite box included), or a null box, can be visible
     * while its section is not.
     */
    static boolean renderBoxContainedInSection(net.minecraft.util.math.AxisAlignedBB box,
                                               int sx, int sy, int sz) {
        if (box == null) {
            return false;
        }
        double minX = sx * 16.0;
        double minY = sy * 16.0;
        double minZ = sz * 16.0;
        return box.minX >= minX && box.maxX <= minX + 16.0
                && box.minY >= minY && box.maxY <= minY + 16.0
                && box.minZ >= minZ && box.maxZ <= minZ + 16.0;
    }

    /** Rebuilds sections that were meshed before their chunk's light was populated. */
    private void promoteAwaitingLight() {
        if (awaitingLight.isEmpty()) {
            return;
        }
        LongIterator it = awaitingLight.iterator();
        while (it.hasNext()) {
            long k = it.nextLong();
            if (!present.contains(k)) {
                it.remove();
                continue;
            }
            if (populatedChunks.contains(net.minecraft.util.math.ChunkPos.asLong(keyX(k), keyZ(k)))) {
                markDirty(k);
                it.remove();
            }
        }
    }

    /**
     * A cheap hash of the light arrays a section's mesh was built from: the sky and
     * block NibbleArrays of the centre chunk's own storage and the two vertical
     * neighbours. The integrated server relights chunks after load (the save's arrays
     * can arrive zeroed) and the client arrays then change under a resident mesh;
     * vanilla re-meshes on those updates, so a changed fingerprint re-dirties the
     * section. Swept in a rotating window on tick boundaries so the whole resident
     * set is re-checked every second or so without a per-frame full pass.
     */
    private int lightFingerprint(int sx, int sy, int sz) {
        if (!(world instanceof net.minecraft.world.World w)) {
            return 0;
        }
        net.minecraft.world.chunk.Chunk chunk = w.getChunk(sx, sz);
        if (chunk == null) {
            return 0;
        }
        net.minecraft.world.chunk.storage.ExtendedBlockStorage[] sections =
                chunk.getBlockStorageArray();
        int hash = 1;
        for (int dy = -1; dy <= 1; dy++) {
            int idx = sy + dy;
            if (idx < 0 || idx >= sections.length || sections[idx] == null) {
                hash = hash * 31 + 7;
                continue;
            }
            hash = hash * 31 + nibbleHash(sections[idx].getSkyLight());
            hash = hash * 31 + nibbleHash(sections[idx].getBlockLight());
        }
        return hash;
    }

    private static int nibbleHash(net.minecraft.world.chunk.NibbleArray array) {
        if (array == null) {
            return 3;
        }
        return fingerprintWords(array.getData());
    }

    /**
     * A word-parallel fingerprint of a light array's bytes. The old hash chained
     * {@code hash * 31 + b} over all 2,048 bytes: a serial dependency chain whose latency,
     * not the byte count, is what the sweep paid for (six arrays per section). Four
     * independent accumulators over 8-byte words break the chain. The value is an internal
     * change detector, recorded and compared only by this class, so the contract is just:
     * same bytes give the same value, and a changed byte changes the value (each accumulator
     * step is a bijection in the word, and the final mix is a bijection per accumulator).
     */
    static int fingerprintWords(byte[] data) {
        long h0 = 0x9E3779B97F4A7C15L;
        long h1 = 0xC2B2AE3D27D4EB4FL;
        long h2 = 0x165667B19E3779F9L;
        long h3 = 0x85EBCA77C2B2AE63L;
        int words = data.length >>> 3;
        int w = 0;
        for (; w + 4 <= words; w += 4) {
            h0 = mixWord(h0, wordAt(data, w));
            h1 = mixWord(h1, wordAt(data, w + 1));
            h2 = mixWord(h2, wordAt(data, w + 2));
            h3 = mixWord(h3, wordAt(data, w + 3));
        }
        for (; w < words; w++) {
            h0 = mixWord(h0, wordAt(data, w));
        }
        int tail = data.length & 7;
        if (tail != 0) {
            long partial = 0L;
            for (int i = 0; i < tail; i++) {
                partial |= (long) (data[(words << 3) + i] & 0xFF) << (i * 8);
            }
            h1 = mixWord(h1, partial ^ ((long) tail << 56));
        }
        long combined = splitMix64(h0) ^ splitMix64(h1) ^ splitMix64(h2) ^ splitMix64(h3)
                ^ data.length;
        return (int) (combined ^ (combined >>> 32));
    }

    private static long wordAt(byte[] data, int wordIndex) {
        int base = wordIndex << 3;
        return (long) (data[base] & 0xFF)
                | ((long) (data[base + 1] & 0xFF) << 8)
                | ((long) (data[base + 2] & 0xFF) << 16)
                | ((long) (data[base + 3] & 0xFF) << 24)
                | ((long) (data[base + 4] & 0xFF) << 32)
                | ((long) (data[base + 5] & 0xFF) << 40)
                | ((long) (data[base + 6] & 0xFF) << 48)
                | ((long) (data[base + 7] & 0xFF) << 56);
    }

    private static long mixWord(long hash, long word) {
        return Long.rotateLeft(hash ^ word, 27) * 5L + 0x52DCE729L;
    }

    private static long splitMix64(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private void sweepLightFingerprints() {
        if (resident.isEmpty() || world == null) {
            return;
        }
        // The key array is rebuilt only when residency changed (diff removals, drain
        // uploads, world switches mark it dirty); the old code copied the whole resident
        // set into a fresh ArrayList on every frame.
        if (sweepKeysDirty || sweepKeys == null) {
            sweepKeys = resident.toLongArray();
            sweepKeysDirty = false;
        }
        int n = sweepKeys.length;
        int batch = Math.min(n, 96);
        int addedBySweep = 0;
        for (int i = 0; i < batch; i++) {
            long k = sweepKeys[(lightSweepCursor + i) % n];
            if (pending.containsKey(k) || dirty.contains(k)) {
                continue;
            }
            if (!lightFingerprints.containsKey(k)) {
                continue;
            }
            int recorded = lightFingerprints.get(k);
            int current = lightFingerprint(keyX(k), keyY(k), keyZ(k));
            if (current != recorded) {
                lightFingerprints.put(k, current);
                if (markDirty(k)) {
                    addedBySweep++;
                }
            }
        }
        if (statsActive && addedBySweep > 0) {
            setupStats.noteDirtyAddedBySweep(addedBySweep);
        }
        lightSweepCursor = (lightSweepCursor + batch) % n;
    }

    private void scheduleBuilds(double cameraX, double cameraY, double cameraZ) {
        frameCounter++;
        if (dirty.isEmpty()) {
            return;
        }
        // Nearest first, so the view fills in around the camera instead of at the horizon.
        // The selection is stPrepare's seat: one unboxed pass over dirty keeping the
        // nearest schedulable sections in a fixed top-K window. The old form copied the
        // whole set into a boxed list and sorted all of it on every frame, to schedule at
        // most MAX_SNAPSHOTS_PER_FRAME of them. The frame's caps fold into the window
        // size: the pending cap can only shrink the count, never change which sections
        // the walk would have reached first.
        org.soutalab.facet.vulkan.FramePassTimings.begin("stPrepare");
        int limit = Math.min(MAX_SNAPSHOTS_PER_FRAME, MAX_PENDING_BUILDS - pending.size());
        int picks = limit > 0
                ? pickNearestBuilds(dirty, starvedUntil, frameCounter, cameraX, cameraY,
                        cameraZ, limit, buildPickKeys, buildPickDistances)
                : 0;
        org.soutalab.facet.vulkan.FramePassTimings.end("stPrepare");
        int snapshots = 0;
        for (int i = 0; i < picks; i++) {
            long k = buildPickKeys[i];
            unmarkDirty(k);
            snapshots++;
            int sx = keyX(k), sy = keyY(k), sz = keyZ(k);
            WorldSectionSnapshot snapshot = scheduler.acquireSnapshot();
            // A fill that throws leaves the snapshot half-written: it is dropped, not
            // returned to the pool (the pre-pool code dropped it the same way). Once the
            // build is handed off, the future's completion - success, failure, or the
            // cancellation an unload triggers - returns the snapshot to the pool.
            // The scan is stAsync's seat: the per-section world read the build waits on.
            org.soutalab.facet.vulkan.FramePassTimings.begin("stAsync");
            try {
                ForgeSectionScanner.fill(snapshot, world, faceData, fluids, sx, sy, sz);
            } finally {
                org.soutalab.facet.vulkan.FramePassTimings.end("stAsync");
            }
            if (LittleTilesTerrainAdapter.present()) {
                littleTiles.triggerSection(world, sx, sy, sz);
            }
            lightFingerprints.put(k, lightFingerprint(sx, sy, sz));
            if (!populatedChunks.contains(net.minecraft.util.math.ChunkPos.asLong(sx, sz))) {
                // The chunk's light is not populated yet: this mesh will carry zero light.
                // Queue a rebuild for when the light arrives (vanilla re-meshes on light
                // updates; without this the section stays dark forever).
                awaitingLight.add(k);
            } else {
                awaitingLight.remove(k);
            }
            CompletableFuture<MeshBuffers> future =
                    scheduler.build(snapshot, faceData, buildOptions());
            future.whenComplete((buffers, error) -> scheduler.releaseSnapshot(snapshot));
            pending.put(k, future);
            pendingSinceMillis.put(k, System.currentTimeMillis());
        }
        frameSnapshots = snapshots;
    }

    /**
     * Selects the {@code limit} nearest schedulable sections out of {@code dirty} into
     * {@code outKeys} (their distances in {@code outDistances}), ascending by distance,
     * and returns how many were selected. A section on refusal cooldown is not
     * schedulable and never takes a slot - the same skip the old sorted walk applied when
     * it reached one: rebuilding it now would only be refused again, and the
     * snapshot+mesh cost is what starves the frame. One pass, one distance per key, no
     * boxing; the window holds at most {@code limit} entries, so the pass stays linear
     * in the dirty set however large it grows. Ties keep set-iteration order, as the
     * stable sort over the same iteration order did.
     */
    static int pickNearestBuilds(LongOpenHashSet dirty, Map<Long, Long> starvedUntil,
                                 long frameCounter, double cameraX, double cameraY,
                                 double cameraZ, int limit, long[] outKeys,
                                 double[] outDistances) {
        if (limit <= 0) {
            return 0;
        }
        int picks = 0;
        LongIterator it = dirty.iterator();
        while (it.hasNext()) {
            long k = it.nextLong();
            Long starved = starvedUntil.get(k);
            if (starved != null && starved.longValue() > frameCounter) {
                continue;
            }
            double d = distanceSq(k, cameraX, cameraY, cameraZ);
            if (picks < limit) {
                int at = picks++;
                while (at > 0 && outDistances[at - 1] > d) {
                    outKeys[at] = outKeys[at - 1];
                    outDistances[at] = outDistances[at - 1];
                    at--;
                }
                outKeys[at] = k;
                outDistances[at] = d;
            } else if (d < outDistances[limit - 1]) {
                int at = limit - 1;
                while (at > 0 && outDistances[at - 1] > d) {
                    outKeys[at] = outKeys[at - 1];
                    outDistances[at] = outDistances[at - 1];
                    at--;
                }
                outKeys[at] = k;
                outDistances[at] = d;
            }
        }
        return picks;
    }

    private static double distanceSq(long k, double cameraX, double cameraY, double cameraZ) {
        double dx = keyX(k) * 16.0 + 8.0 - cameraX;
        double dy = keyY(k) * 16.0 + 8.0 - cameraY;
        double dz = keyZ(k) * 16.0 + 8.0 - cameraZ;
        return dx * dx + dy * dy + dz * dz;
    }

    private void drainFinishedBuilds() {
        FacetBackend backend = FacetBackends.current();
        if (backend == null) {
            return;
        }
        int uploads = 0;
        Iterator<Map.Entry<Long, CompletableFuture<MeshBuffers>>> it = pending.entrySet().iterator();
        while (it.hasNext() && uploads < MAX_UPLOADS_PER_FRAME) {
            Map.Entry<Long, CompletableFuture<MeshBuffers>> entry = it.next();
            CompletableFuture<MeshBuffers> future = entry.getValue();
            if (!future.isDone()) {
                continue;
            }
            it.remove();
            long k = entry.getKey();
            pendingSinceMillis.remove(k);
            if (future.isCancelled()) {
                // The silent drop, counted (R-124 path 3): a cancelled or
                // exception-completed build used to vanish here with no counter,
                // no re-dirty and no log, so a section whose mesh always throws
                // looped diff -> issue -> drop forever, invisible to every readout.
                noteBuildFailure(false);
                continue;
            }
            if (future.isCompletedExceptionally()) {
                noteBuildFailure(true);
                // The count alone could not say what threw: surface the exception
                // itself (type, section, stack head) before dropping the build.
                // The section is not lost - the next tick's diff re-queues every
                // present section that is neither resident nor pending, which is
                // the retry this failure is counted for.
                buildFailureSurface.note(keyX(k), keyY(k), keyZ(k), buildError(future));
                continue;
            }
            MeshBuffers buffers = future.getNow(null);
            if (buffers == null) {
                continue;
            }
            try {
                if (present.contains(k)) {
                    if (LittleTilesTerrainAdapter.present() && spriteIndex != null) {
                        littleTiles.appendTo(buffers, world, keyX(k), keyY(k), keyZ(k), spriteIndex);
                    }
                    backend.facet$lane1UploadSectionRaw(keyX(k), keyY(k), keyZ(k), toRaw(buffers));
                    if (backend.facet$lane1HasSection(keyX(k), keyY(k), keyZ(k))) {
                        resident.add(k);
                        noteSectionAnimatedTextures(k, buffers);
                        // R-125 instrument 4: the build stamp of the accepted upload, so a
                        // resident section's face-table generation is a reading, not a guess.
                        org.soutalab.facet.vulkan.SectionQuadCensus.noteBuildStamp(
                                keyX(k), keyY(k), keyZ(k), faceDataGeneration,
                                world == null ? -1L : world.getTotalWorldTime());
                        sweepKeysDirty = true;
                        starvedUntil.remove(k);
                        uploads++;
                    } else {
                        // The store refused the upload (slab pressure): keep the section
                        // dirty so it is rebuilt and retried once space frees, instead of
                        // marking a residency that does not exist (a permanent hole). The
                        // retry waits out a cooldown so a full slab cannot turn into a
                        // rebuild-every-frame churn (Gate G1 measured 8,146 refusals).
                        markDirty(k);
                        starvedUntil.put(k, frameCounter + 30L);
                        frameRefusals++;
                    }
                }
            } finally {
                scheduler.releaseBuffers(buffers);
            }
        }
        frameUploads = uploads;
    }

    /**
     * Registers one accepted build's animated textures in the animation gate's ledger:
     * the build's distinct sampled textures, filtered to the sprites carrying animation
     * metadata (the same population vanilla's animation list is built from). Runs before
     * the buffers return to the pool, while their distinct set still describes this build.
     */
    private void noteSectionAnimatedTextures(long k, MeshBuffers buffers) {
        if (spriteIndex == null) {
            animatedTextures.removeSection(k);
            return;
        }
        int distinct = buffers.distinctTextureCount();
        if (distinct > animatedScratch.length) {
            animatedScratch = new int[distinct];
        }
        int count = 0;
        for (int i = 0; i < distinct; i++) {
            int index = buffers.distinctTextureAt(i);
            TextureAtlasSprite sprite = spriteIndex.spriteAt(index);
            if (sprite != null && sprite.hasAnimationMetadata()) {
                animatedScratch[count++] = index;
            }
        }
        animatedTextures.setSection(k, java.util.Arrays.copyOf(animatedScratch, count));
    }

    /**
     * The per-tick upkeep of the visible-only animation gate: re-marks every animated
     * sprite the resident sections sample, so the gate's consume-once activity flags are
     * fed for as long as the geometry using them is in the store. Without this feed the
     * flags were set only as a side effect of building (UV queries), and terrain
     * animation froze once building settled.
     * <p>
     * The feed's owner is the tick consumption side, not the render frame:
     * {@code TextureAtlasMixin.facet$animateOnlyVisible} calls this at the head of every
     * animation pass. It used to be called from {@code setupTerrain} when the frame's
     * tick gate advanced - once per render frame at most - while the gate consumes one
     * flag per client tick, so a frame that ran {@code m >= 2} catch-up ticks dropped
     * the resident sprites on {@code m - 1} of them (seat 3A of NEON-PORTAL-B2-RULING
     * 2026-11-30 section 4.1: the dropped ticks are what the portal's 32-frame cycle
     * aliased into the R-161 "freeze"). Fed per pass, every pass finds the flags set,
     * however many ticks one frame runs. The flags are idempotent, and with the option
     * off the vanilla pass ticks every sprite and the flags are never read, so nothing
     * is marked.
     */
    public void markAnimatedTexturesActive() {
        if (spriteIndex == null || animatedTextures.activeCount() == 0
                || !FacetMod.options().performance.animateOnlyVisibleTextures) {
            return;
        }
        animatedTextures.forEachActive(index -> {
            TextureAtlasSprite sprite = spriteIndex.spriteAt(index);
            if (sprite != null) {
                SpriteUtil.markSpriteActive(sprite);
            }
        });
    }

    /**
     * The completion error of an exception-completed build future, for the failure
     * surface: {@code getNow} rethrows it as a {@link java.util.concurrent.CompletionException}
     * (or a {@link java.util.concurrent.CancellationException}); the surface unwraps.
     * Null when the future did not in fact complete exceptionally.
     */
    private static Throwable buildError(CompletableFuture<?> future) {
        try {
            future.getNow(null);
            return null;
        } catch (java.util.concurrent.CompletionException | java.util.concurrent.CancellationException e) {
            return e;
        }
    }

    /**
     * The upload carrier in the mesher's own storage shape (S2-b-perf CPU-4): references to
     * the pooled buffers' backing arrays, consumed synchronously by the store's bulk copy
     * before the buffers return to the pool in the caller's finally - the old form built a
     * record and two list copies per quad on this thread. The per-corner light column
     * (R-107) rides as the one concatenated array, in the store's layout.
     */
    private static SectionGeometryRaw toRaw(MeshBuffers buffers) {
        return new SectionGeometryRaw(
                new int[][]{buffers.axisWords(0), buffers.axisWords(1), buffers.axisWords(2)},
                new int[]{buffers.axisCount(0), buffers.axisCount(1), buffers.axisCount(2)},
                new short[][]{buffers.axisAuxArray(0), buffers.axisAuxArray(1), buffers.axisAuxArray(2)},
                buffers.auxEnabled(),
                new float[][]{buffers.generalPositions(0), buffers.generalPositions(1),
                        buffers.generalPositions(2)},
                new int[][]{buffers.generalMeta(0), buffers.generalMeta(1), buffers.generalMeta(2)},
                new int[]{buffers.generalCount(0), buffers.generalCount(1), buffers.generalCount(2)},
                buffers.cornerLightColumn(),
                new float[][]{buffers.axisMidArray(0), buffers.axisMidArray(1),
                        buffers.axisMidArray(2)},
                new float[][]{buffers.generalMidArray(0), buffers.generalMidArray(1),
                        buffers.generalMidArray(2)},
                buffers.midEnabled());
    }

    // ------------------------------------------------------------------
    // Draws (RenderGlobalMixin seats)
    // ------------------------------------------------------------------

    /**
     * The Y of the camera position handed to the terrain draw: the view entity's interpolated
     * feet Y plus its eye height. The backend strips the model-view translation and re-derives
     * every terrain vertex position from this pose. Relative to the feet origin the
     * renderBlockLayer arguments carry, that stripped translation has two contents, not one:
     * the eye-height offset recovered here, and - in first person only - the camera nudge
     * recovered by {@link #effectiveCameraOrigin}. Handing the feet Y instead renders the
     * whole terrain one eye height too high against everything drawn through the matrices
     * themselves (entities, the selection box): the draw-y-displacement defect of 2026-11-29,
     * whose measured shift was +1.62, the standing eye height.
     */
    public static double interpolatedEyeY(double lastTickPosY, double posY, double partialTicks,
                                          float eyeHeight) {
        return lastTickPosY + (posY - lastTickPosY) * partialTicks + eyeHeight;
    }

    /**
     * Vanilla's first-person camera nudge: {@code EntityRenderer.orientCamera} executes
     * {@code GlStateManager.translate(0, 0, 0.05)} - outside (before) its interpolated
     * rotations - only when {@code thirdPersonView == 0}, so the model-view's effective
     * viewpoint sits this far ahead of the eye position along the view direction.
     */
    static final double FIRST_PERSON_CAMERA_NUDGE = 0.05;

    /**
     * The pose paired with the backend's translation-free matrix: the model-view's effective
     * viewpoint, not the bare eye position. Of the two contents of the translation the
     * backend strips (see {@link #interpolatedEyeY}), the eye-height offset is already in the
     * eye position this receives; the first-person nudge is not, so in first person the
     * origin advances by {@link #FIRST_PERSON_CAMERA_NUDGE} along the view entity's look
     * vector. The look vector is built from the same interpolated pitch/yaw orientCamera
     * rotates by, and the nudge sits outside those rotations in the matrix product, so the
     * advance matches the matrix exactly even while hurt/bobbing rotations are applied.
     * In third person vanilla applies no nudge and the eye position passes through
     * unchanged.
     *
     * @return a fresh {@code [x, y, z]} origin
     */
    public static double[] effectiveCameraOrigin(double eyeX, double eyeY, double eyeZ,
                                                 Vec3d look, boolean firstPerson) {
        if (!firstPerson) {
            return new double[] {eyeX, eyeY, eyeZ};
        }
        return new double[] {
                eyeX + FIRST_PERSON_CAMERA_NUDGE * look.x,
                eyeY + FIRST_PERSON_CAMERA_NUDGE * look.y,
                eyeZ + FIRST_PERSON_CAMERA_NUDGE * look.z};
    }

    /**
     * The renderBlockLayer seat: one backend draw for the vanilla layers, nothing for others.
     * The camera position is the model-view's effective viewpoint (see
     * {@link #interpolatedEyeY} and {@link #effectiveCameraOrigin}).
     */
    public void drawChunkLayer(BlockRenderLayer layer, double cameraX, double cameraY, double cameraZ) {
        // Facet has a single cutout layer (the mesher does not split mipped from
        // unmipped), and vanilla issues both CUTOUT_MIPPED and CUTOUT calls every
        // frame (premise verified via the FACET_BLOCKLAYER log), so the cutout
        // layer is drawn on the CUTOUT_MIPPED call only - mapping both calls to it
        // drew every cutout quad twice (NEON-G1-DEPTH-RULING section 1.4).
        int ordinal = switch (layer) {
            case SOLID -> 0;
            case CUTOUT_MIPPED -> 1;
            case CUTOUT -> -1;
            case TRANSLUCENT -> 2;
            default -> -1;
        };
        if (ordinal < 0) {
            return;
        }
        FacetBackend backend = FacetBackends.current();
        if (backend == null) {
            return;
        }
        float[] projection = new float[16];
        float[] modelView = new float[16];
        java.nio.FloatBuffer projBuf = ActiveRenderInfoAccessor.getProjectionMatrix();
        java.nio.FloatBuffer mvBuf = ActiveRenderInfoAccessor.getModelViewMatrix();
        for (int i = 0; i < 16; i++) {
            projection[i] = projBuf.get(i);
            modelView[i] = mvBuf.get(i);
        }
        backend.facet$lane1DrawLayer(ordinal, projection, modelView, cameraX, cameraY, cameraZ);
    }

    /**
     * The block-entity seat inside renderEntities: every loaded tile entity with a renderer,
     * frustum-tested against the pass camera, drawn through the vanilla dispatcher (whose draws
     * ride the backend's immediate capture like any other mod draw).
     * <p>
     * The walk runs over the per-tick section index (see {@link #rebuildTileEntityIndex}):
     * a section the camera cannot see is skipped whole, and only the tile entities in
     * visible sections - plus the unsectioned ones, whose boxes escape their section -
     * pay the per-entity renderer and bounding-box calls the old full walk paid for every
     * loaded tile entity on both passes. When the index does not describe the loaded
     * population (the first frames, a world change, or a tile entity that arrived since
     * the tick's rebuild), the full walk below runs exactly as it always did.
     */
    public void renderBlockEntities(ICamera camera, float partialTicks) {
        if (world == null) {
            return;
        }
        int pass = net.minecraftforge.client.MinecraftForgeClient.getRenderPass();
        TileEntityRendererDispatcher.instance.preDrawBatch();
        if (!tileEntityIndexBuilt
                || tileEntityPopulation != world.loadedTileEntityList.size()) {
            for (TileEntity te : world.loadedTileEntityList) {
                if (te.shouldRenderInPass(pass)
                        && TileEntityRendererDispatcher.instance.getRenderer(te) != null
                        && (camera == null || camera.isBoundingBoxInFrustum(te.getRenderBoundingBox()))) {
                    TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
                }
            }
        } else {
            for (Map.Entry<Long, List<TileEntity>> entry : tileEntitiesBySection.entrySet()) {
                if (camera != null && !camera.isBoundingBoxInFrustum(
                        tileEntitySectionBoxes.get(entry.getKey()))) {
                    continue;
                }
                for (TileEntity te : entry.getValue()) {
                    if (te.shouldRenderInPass(pass)
                            && (camera == null || camera.isBoundingBoxInFrustum(te.getRenderBoundingBox()))) {
                        TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
                    }
                }
            }
            for (TileEntity te : unsectionedTileEntities) {
                if (te.shouldRenderInPass(pass)
                        && (camera == null || camera.isBoundingBoxInFrustum(te.getRenderBoundingBox()))) {
                    TileEntityRendererDispatcher.instance.render(te, partialTicks, -1);
                }
            }
        }
        TileEntityRendererDispatcher.instance.drawBatch(pass);
    }
}
