package org.soutalab.facet.vulkan;

import java.util.concurrent.ConcurrentHashMap;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;

/**
 * The permanent host of the immediate families' record-reading pipelines (Stage 5 stage 6
 * slice S6-b).
 *
 * <p>Every immediate family has exactly one pipeline form - the record-reading one - and this
 * class is where those pipelines live: one branch-keyed cache per family and the single
 * creation dispatch the prepare branches and the pipeline prewarm's creation actions share,
 * moved out of {@link Lane2ImmediateRecorder} when the per-group forms were deleted. The
 * branch key is the backend's own fold ({@code facet$immediateBranchKey}: the prepared key
 * folded with the target formats and color count, preserving topology bits), so an entry
 * for one attachment signature never answers under another (the R-06 format-axis contract), and the caches are safe for
 * concurrent use because the prewarm compiler thread runs the same creation path the render thread does -
 * the particle family's cache already had to be, for exactly that reason. The branch-keyed caches key
 * primitively ({@link BranchCache}): every prepare resolved its pipeline through a boxed
 * {@code ConcurrentHashMap<Long, ?>} get, allocating a {@code Long} per lookup for branch keys outside
 * the cache, and the monitor-guarded primitive table that replaced it still paid a monitor enter on
 * every prepare lookup - the all-seats audit measured that probe slower than the concurrent map it
 * replaced, so the caches now probe an immutable primitive snapshot lock-free and rebuild it on the
 * cold creation path, the shape {@link FontAtlasRegistry} already uses.
 *
 * <p>The particle family's dedicated accessor keeps the shape it had in its previous host:
 * the family has no per-group original to twin from, so its state arrives as creation
 * arguments and its cache is keyed by the branch key derived inside the accessor. The other
 * families' accessors are the same shape generalized - state in, twin out - which is what
 * lets the prepare resolve a group's twin directly instead of resolving an original and
 * asking for its twin at capture time.
 *
 * <p>Creation ensures the draw-record store first: every twin's layout names the store's set
 * layout, so a store that cannot be created declines the build, and the prepare then refuses
 * the batch by name, as it does for a failed descriptor.
 */
final class ImmediateRecordsPipelines {
    private final Lane2ImmediateRecorder b;

    // The branch key folds the prepared key with the target signature, so two
    // textured variants sharing a state and target would fold to the same key: the textured
    // family keeps one cache per variant, as the backend's dispatch did. The colour family's
    // three forms share one cache because the topology bits are part of the key itself.
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> texturePipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> positionTexPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> positionOnlyPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> positionTexColorNormalPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> positionTexNormalPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> positionNormalPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> texGenPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateTextureRecordsPipeline> combine4Pipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateColourRecordsPipeline> colourPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateItemRecordsPipeline> itemPipelines = new BranchCache<>();
    private final BranchCache<VulkanImmediateBlockRecordsPipeline> blockPipelines = new BranchCache<>();
    /**
     * The particle family's record-reading pipelines, by the backend's branch key. Concurrent,
     * as the other families' caches are: the creation path is the backend's generic one, which
     * the prewarm compiler thread also runs.
     */
    private final BranchCache<VulkanImmediateParticleRecordsPipeline> particlePipelines = new BranchCache<>();
    /**
     * The bindless array twins of base-texture record-reading pipelines, keyed by the records
     * twin they twin (the pipeline class keeps identity equality, so the key is the instance).
     * An array twin is a capture-time derivation of an already-resolved pipeline, not a branch
     * of the prepare dispatch, so it does not ride the branch-keyed caches; it is built once
     * per records twin and released with them in {@link #facet$releaseAll()}.
     */
    private final ConcurrentHashMap<VulkanImmediateTextureRecordsPipeline,
            VulkanImmediateTextureRecordsPipeline> textureArrayPipelines =
            new ConcurrentHashMap<>();
    /** Bindless array twins of BLOCK record-reading pipelines, keyed by the records twin they mirror. */
    private final ConcurrentHashMap<VulkanImmediateBlockRecordsPipeline,
            VulkanImmediateBlockRecordsPipeline> blockArrayPipelines =
            new ConcurrentHashMap<>();
    /** Bindless array twins of PARTICLE record-reading pipelines, keyed by the records twin they mirror. */
    private final ConcurrentHashMap<VulkanImmediateParticleRecordsPipeline,
            VulkanImmediateParticleRecordsPipeline> particleArrayPipelines =
            new ConcurrentHashMap<>();
    /** Bindless array twins of ITEM record-reading pipelines (unlit and lit), keyed by the records twin they mirror. */
    private final ConcurrentHashMap<VulkanImmediateItemRecordsPipeline,
            VulkanImmediateItemRecordsPipeline> itemArrayPipelines =
            new ConcurrentHashMap<>();

    ImmediateRecordsPipelines(Lane2ImmediateRecorder backend) {
        this.b = backend;
    }

    /**
     * One family's branch-keyed pipeline cache, keyed by the primitive branch key (#1822 seat 99).
     * The prewarm compiler thread puts while the render thread gets on every prepare, so the entries
     * live in an immutable primitive snapshot - an open-addressing {@code long} table at most half
     * full, published through a volatile field - and a get is a lock-free probe that boxes nothing
     * and takes no monitor, the shape {@link FontAtlasRegistry} uses for its per-glyph ask. Writers
     * are serialised on this cache's monitor and rebuild the snapshot whole; a put only ever follows
     * a pipeline creation (or a racing duplicate creation), so the rebuild rides that cold path,
     * never the prepare lookup. A reader sees either the whole old generation or the whole new one.
     * Semantics match the boxed concurrent map this cache began as: a miss answers null, a null
     * pipeline is refused (which is also what makes a null slot an exact empty marker for every
     * branch key, 0 and the extremes included), and a racing second creation for one key replaces
     * the first exactly as the concurrent map's put did. Census reads one generation's values;
     * teardown drains under the writer monitor - a racing put is either inside the drained
     * generation or lands after it, the same ordering the monitor-guarded table gave - and deletes
     * outside the lock.
     */
    private static final class BranchCache<T> {

        /** One published generation: the branch-key table and how many entries it holds. */
        private static final class Snapshot<T> {
            final long[] branchKeys;
            final T[] pipelines;
            final int size;

            Snapshot(long[] branchKeys, T[] pipelines, int size) {
                this.branchKeys = branchKeys;
                this.pipelines = pipelines;
                this.size = size;
            }
        }

        @SuppressWarnings("unchecked")
        private final Snapshot<T> empty = new Snapshot<T>(new long[0], (T[]) new Object[0], 0);

        private volatile Snapshot<T> snapshot = this.empty;

        T get(long branchKey) {
            Snapshot<T> current = this.snapshot;
            T[] pipelines = current.pipelines;
            if (pipelines.length == 0) {
                return null;
            }
            int mask = pipelines.length - 1;
            int slot = spread(branchKey) & mask;
            while (true) {
                T pipeline = pipelines[slot];
                if (pipeline == null) {
                    return null;
                }
                if (current.branchKeys[slot] == branchKey) {
                    return pipeline;
                }
                slot = (slot + 1) & mask;
            }
        }

        synchronized void put(long branchKey, T pipeline) {
            java.util.Objects.requireNonNull(pipeline);
            Snapshot<T> old = this.snapshot;
            long[] branchKeys = new long[old.size + 1];
            @SuppressWarnings("unchecked")
            T[] pipelines = (T[]) new Object[old.size + 1];
            int kept = 0;
            for (int i = 0; i < old.pipelines.length; i++) {
                if (old.pipelines[i] != null && old.branchKeys[i] != branchKey) {
                    branchKeys[kept] = old.branchKeys[i];
                    pipelines[kept] = old.pipelines[i];
                    kept++;
                }
            }
            branchKeys[kept] = branchKey;
            pipelines[kept] = pipeline;
            this.snapshot = build(branchKeys, pipelines, kept + 1);
        }

        java.util.List<T> valuesSnapshot() {
            Snapshot<T> current = this.snapshot;
            java.util.List<T> held = new java.util.ArrayList<T>(current.size);
            for (T pipeline : current.pipelines) {
                if (pipeline != null) {
                    held.add(pipeline);
                }
            }
            return held;
        }

        /** Empties the cache, answering what it held, for teardown to delete outside the monitor. */
        synchronized java.util.List<T> drain() {
            java.util.List<T> held = valuesSnapshot();
            this.snapshot = this.empty;
            return held;
        }

        /** Builds a snapshot table at most half full, so every probe reaches an empty slot. */
        private Snapshot<T> build(long[] branchKeys, T[] pipelines, int size) {
            int capacity = 4;
            while (capacity < size * 2) {
                capacity <<= 1;
            }
            long[] tableKeys = new long[capacity];
            @SuppressWarnings("unchecked")
            T[] tablePipelines = (T[]) new Object[capacity];
            int mask = capacity - 1;
            for (int i = 0; i < size; i++) {
                int slot = spread(branchKeys[i]) & mask;
                while (tablePipelines[slot] != null) {
                    slot = (slot + 1) & mask;
                }
                tableKeys[slot] = branchKeys[i];
                tablePipelines[slot] = pipelines[i];
            }
            return new Snapshot<T>(tableKeys, tablePipelines, size);
        }

        private static int spread(long branchKey) {
            long hash = branchKey * 0x9E3779B97F4A7C15L;
            hash ^= hash >>> 33;
            return (int) hash;
        }
    }

    /** Wave 8C: fast O(1) check whether a bindless array twin is already cached for {@code pipe}. */
    boolean facet$hasArrayTwinCached(Object pipe) {
        if (pipe instanceof VulkanImmediateTextureRecordsPipeline p) {
            return this.textureArrayPipelines.containsKey(p);
        }
        if (pipe instanceof VulkanImmediateItemRecordsPipeline p) {
            return this.itemArrayPipelines.containsKey(p);
        }
        if (pipe instanceof VulkanImmediateBlockRecordsPipeline p) {
            return this.blockArrayPipelines.containsKey(p);
        }
        if (pipe instanceof VulkanImmediateParticleRecordsPipeline p) {
            return this.particleArrayPipelines.containsKey(p);
        }
        return true;
    }

    /** Wave 8C: builds and caches the bindless array twin on the async worker thread. */
    void facet$prewarmArrayTwin(Object pipe, long arraySetLayout) {
        if (pipe instanceof VulkanImmediateTextureRecordsPipeline p) {
            facet$arrayPipelineForBatch(p, arraySetLayout);
        } else if (pipe instanceof VulkanImmediateItemRecordsPipeline p) {
            facet$arrayItemPipelineForBatch(p, arraySetLayout);
        } else if (pipe instanceof VulkanImmediateBlockRecordsPipeline p) {
            facet$arrayBlockPipelineForBatch(p, arraySetLayout);
        } else if (pipe instanceof VulkanImmediateParticleRecordsPipeline p) {
            facet$arrayParticlePipelineForBatch(p, arraySetLayout);
        }
    }

    /** {@return the textured variant's cache for a format} - see the field note on why they are separate. */
    private BranchCache<VulkanImmediateTextureRecordsPipeline> textureCache(int format) {
        switch (format) {
            case VulkanImmediateFormats.POSITION_COLOR_TEXGEN:
                return this.texGenPipelines;
            case VulkanImmediateFormats.COMBINE4:
                return this.combine4Pipelines;
            case VulkanImmediateFormats.POSITION_NORMAL:
                return this.positionNormalPipelines;
            case VulkanImmediateFormats.POSITION_TEX_NORMAL:
                return this.positionTexNormalPipelines;
            case VulkanImmediateFormats.POSITION_TEX_COLOR_NORMAL:
                return this.positionTexColorNormalPipelines;
            case VulkanImmediateFormats.POSITION:
                return this.positionOnlyPipelines;
            case VulkanImmediateFormats.POSITION_TEX:
                return this.positionTexPipelines;
            default:
                return this.texturePipelines;
        }
    }

    /** {@return the cached pipeline for a branch, or null when the branch has not built it}. */
    Object facet$cachedPipeline(int format, long branchKey) {
        switch (format) {
            case VulkanImmediateFormats.PARTICLE:
                return this.particlePipelines.get(branchKey);
            case VulkanImmediateFormats.ITEM:
                return this.itemPipelines.get(branchKey);
            case VulkanImmediateFormats.BLOCK:
                return this.blockPipelines.get(branchKey);
            case VulkanImmediateFormats.POSITION_COLOR:
                return this.colourPipelines.get(branchKey);
            default:
                return textureCache(format).get(branchKey);
        }
    }

    /** Stores a pipeline in its branch's cache. */
    void facet$cachePipeline(int format, long branchKey, Object pipeline) {
        switch (format) {
            case VulkanImmediateFormats.PARTICLE:
                this.particlePipelines.put(branchKey,
                        (VulkanImmediateParticleRecordsPipeline) pipeline);
                break;
            case VulkanImmediateFormats.ITEM:
                this.itemPipelines.put(branchKey,
                        (VulkanImmediateItemRecordsPipeline) pipeline);
                break;
            case VulkanImmediateFormats.BLOCK:
                this.blockPipelines.put(branchKey,
                        (VulkanImmediateBlockRecordsPipeline) pipeline);
                break;
            case VulkanImmediateFormats.POSITION_COLOR:
                this.colourPipelines.put(branchKey,
                        (VulkanImmediateColourRecordsPipeline) pipeline);
                break;
            default:
                textureCache(format).put(branchKey,
                        (VulkanImmediateTextureRecordsPipeline) pipeline);
                break;
        }
    }

    /**
     * Builds the pipeline for one prepared state through the family's record-reading factory -
     * the single creation path the prepare branches and the pipeline prewarm's creation
     * actions share, so a warmed pipeline is built by exactly the code a frame-path miss would
     * run. No cache is touched here.
     *
     * @return the built pipeline, or null when the factory declined
     */
    Object facet$createPipeline(int format, long key, int[] state, long targetKey) {
        int colorFormat = Lane2ImmediateRecorder.facet$targetColorFormat(targetKey);
        int depthFormat = Lane2ImmediateRecorder.facet$targetDepthFormat(targetKey);
        int targetColors = Lane2ImmediateRecorder.facet$targetColorCount(targetKey);
        if (format == VulkanImmediateFormats.PARTICLE) {
            // BH-07: the colour-blend state is the batch's own, like every other family's. This one used to assert
            // (SRC_ALPHA, ONE_MINUS_SRC_ALPHA) for the RGB pair and the family default for alpha whatever the capture
            // said; ParticleManager itself calls `blendFunc(SRC_ALPHA, ONE_MINUS_SRC_ALPHA)`, and GL's glBlendFunc sets
            // the RGB *and* the alpha pair to that same pair - so the alpha pair the pipeline baked was the wrong one
            // for every particle batch in the scene. The depth and cull arguments are left as this family asserted
            // them: they are a different finding's subject and changing them here would move an accepted picture.
            // The family's only form is the record-reading one, resolved through the dedicated accessor below;
            // the twin is built against the record store's layout, so the store is ensured first, and a store
            // that cannot be created declines the build (the prepare then refuses the batch by name, as it does
            // for a failed descriptor).
            if (!b.facet$ensureDrawRecords()) {
                return null;
            }
            return facet$recordsParticlePipeline(format, key, targetKey,
                    Lane2ImmediateRecorder.facet$blendState(state),
                    Lane2ImmediateRecorder.facet$vkCompareOp(state[7]),
                    Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state));
        }
        // Every family's only form reads the draw records now, so the store is ensured for all
        // of them, where the per-group forms needed it only for their twins.
        if (!b.facet$ensureDrawRecords()) {
            return null;
        }
        long recordsLayout = b.drawRecords.descriptorSetLayout();
        if (format == VulkanImmediateFormats.ITEM) {
            // The lit bit only: the per-group lit/unlit census stays at the prepare branch, which
            // runs per group, while this creation path runs per distinct state.
            boolean itemLit = state.length > 8 && state[8] != 0;
            // Item 29 (b): the lightmap-only variant is not a state bit - it is the accept
            // path's key flag, stamped on an unlit batch offered inside a light-map-enabled
            // bracket, and it reaches this factory through the same key the cache folded.
            boolean itemLightmapOnly = !itemLit
                    && (key & Lane2ImmediateRecorder.ITEM_LIGHTMAP_KEY_BIT) != 0;
            boolean itemNoDiscard = state.length > 14 && (state[14] == 0 || state[14] == 0x0207);
            return VulkanImmediateItemRecordsPipeline.create(b.context, colorFormat, depthFormat,
                    Lane2ImmediateRecorder.facet$blendState(state),
                    state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state),
                    Lane2ImmediateRecorder.facet$vkCompareOp(state[7]), itemLit, itemLightmapOnly,
                    recordsLayout, targetColors, itemNoDiscard);
        }
        if (format == VulkanImmediateFormats.BLOCK) {
            return VulkanImmediateBlockRecordsPipeline.create(b.context, colorFormat, depthFormat,
                    Lane2ImmediateRecorder.facet$blendState(state),
                    state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state),
                    Lane2ImmediateRecorder.facet$vkCompareOp(state[7]),
                    recordsLayout, targetColors);
        }
        if (format == VulkanImmediateFormats.POSITION_COLOR_TEXGEN) {
            return VulkanImmediateTextureRecordsPipeline.createForTexGen(b.context, colorFormat, depthFormat,
                    Lane2ImmediateRecorder.facet$blendState(state),
                    state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state),
                    Lane2ImmediateRecorder.facet$vkCompareOp(state[7]),
                    recordsLayout, targetColors);
        }
        if (format >= 2) {
            int compareOp = Lane2ImmediateRecorder.facet$vkCompareOp(state[7]);
            // BH-29: the four normal-carrying formats select their lit factory form on the state's lighting
            // bit (state[8]) - the same bit the recorder's payload attachment keys on, so the pipeline a state
            // builds and the record that state writes always agree on the lit layout.
            // Experiment switch for the POSITION_NORMAL box: every one of its batches reaches this draw and the
            // box is absent from the full-mask picture (62 accepted, 62 drawn, no pixels), while the same group
            // drawn with format 10 alone lands exactly where GROUP_BOUNDS puts it. Turning its depth test off
            // separates "the fragments are rejected by the depth the window draws against" from "the draw does not
            // reach the image at all". Default on, so the shipped behaviour is unchanged.
            boolean positionNormalDepthTest = state[3] != 0
                    && Lane2ImmediateRecorder.POSITION_NORMAL_DEPTH_TEST;
            VulkanColorBlendState colorBlend = Lane2ImmediateRecorder.facet$blendState(state);
            return format == VulkanImmediateFormats.COMBINE4
                    ? VulkanImmediateTextureRecordsPipeline.createForCombine4(
                    b.context, colorFormat, depthFormat, colorBlend, state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp,
                    recordsLayout, targetColors)
                    : format == VulkanImmediateFormats.POSITION_TEX_NORMAL_FLOAT
                    ? VulkanImmediateTextureRecordsPipeline.createForPositionTexNormalFloat(b.context,
                    colorFormat, depthFormat, colorBlend, state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp, recordsLayout,
                    targetColors, state[8] != 0)
                    : format == VulkanImmediateFormats.POSITION_NORMAL
                    ? VulkanImmediateTextureRecordsPipeline.createForPositionNormal(b.context, colorFormat, depthFormat,
                    colorBlend, positionNormalDepthTest, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp, recordsLayout,
                    targetColors, state[8] != 0)
                    : format == VulkanImmediateFormats.POSITION_TEX_NORMAL
                    ? VulkanImmediateTextureRecordsPipeline.createForPositionTexNormal(b.context, colorFormat, depthFormat,
                    colorBlend, state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp, recordsLayout, targetColors,
                    state[8] != 0)
                    : format == VulkanImmediateFormats.POSITION_TEX_COLOR_NORMAL
                    ? VulkanImmediateTextureRecordsPipeline.createForPositionTexColorNormal(b.context, colorFormat, depthFormat,
                    colorBlend, state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp, recordsLayout, targetColors,
                    state[8] != 0)
                    : format == VulkanImmediateFormats.POSITION
                    ? VulkanImmediateTextureRecordsPipeline.create(b.context, colorFormat, depthFormat,
                    colorBlend, state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp, recordsLayout, targetColors,
                    false, true, false, 0, 0,
                    state.length > 14 && (state[14] == 0 || state[14] == 0x0207))
                    : format == VulkanImmediateFormats.POSITION_TEX
                    ? VulkanImmediateTextureRecordsPipeline.create(b.context, colorFormat, depthFormat,
                    colorBlend, state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp, recordsLayout, targetColors,
                    true, false, false, 0, 0,
                    state.length > 14 && (state[14] == 0 || state[14] == 0x0207))
                    : VulkanImmediateTextureRecordsPipeline.create(b.context, colorFormat, depthFormat,
                    colorBlend, state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state), compareOp, recordsLayout, targetColors,
                    false, false, false, 0, 0,
                    state.length > 14 && (state[14] == 0 || state[14] == 0x0207));
        }
        boolean lineBatch = (key & Lane2ImmediateRecorder.LINE_KEY_BIT) != 0;
        boolean pointBatch = (key & Lane2ImmediateRecorder.POINT_KEY_BIT) != 0;
        VulkanColorBlendState colorBlend = Lane2ImmediateRecorder.facet$blendState(state);
        return pointBatch
                ? VulkanImmediateColourRecordsPipeline.createForPoints(b.context, colorFormat, depthFormat, colorBlend,
                        state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state),
                        Lane2ImmediateRecorder.facet$vkCompareOp(state[7]),
                        recordsLayout, targetColors)
                : lineBatch
                ? VulkanImmediateColourRecordsPipeline.createForLines(b.context, colorFormat, depthFormat, colorBlend,
                        state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state),
                        Lane2ImmediateRecorder.facet$vkCompareOp(state[7]),
                        recordsLayout, targetColors)
                : VulkanImmediateColourRecordsPipeline.create(b.context, colorFormat, depthFormat, colorBlend,
                        state[3] != 0, state[4] != 0, state[5], Lane2ImmediateRecorder.facet$polygonMode(state), Lane2ImmediateRecorder.facet$logicOp(state),
                        Lane2ImmediateRecorder.facet$vkCompareOp(state[7]),
                        recordsLayout, targetColors);
    }

    /**
     * {@return the record-reading particle pipeline for one prepared state, created on first use for that
     * exact state}, or null when the record store does not exist yet (the caller ensures it first; a store
     * that cannot be created leaves the family with no pipeline, and the prepare refuses by name).
     * <p>
     * The particle family's twin access: unlike the other families the particle family has no per-group
     * original to twin from - since Stage 5 S5-3 its record-reading form is its only form - so the state
     * arrives as the creation arguments the backend's particle branch already computes, and the cache key
     * combines the prepared key with the attachment signature using the same fold as every branch.
     * The depth test, depth write and cull arguments are the
     * family's asserted constants (BH-07 leaves them as the family asserted them: depth test on, depth
     * writes off, no culling); the blend state is the batch's captured own, handed down by the caller,
     * and the colour count with it.
     */
    VulkanImmediateParticleRecordsPipeline facet$recordsParticlePipeline(int format, long key, long targetKey,
            VulkanColorBlendState colorBlend, int depthCompareOp, int polygonMode, int logicOp) {
        long branchKey = Lane2ImmediateRecorder.facet$immediateBranchKey(format, key, targetKey);
        VulkanImmediateParticleRecordsPipeline twin =
                this.particlePipelines.get(branchKey);
        if (twin == null) {
            if (b.drawRecords == null) {
                return null;
            }
            int colorFormat = Lane2ImmediateRecorder.facet$targetColorFormat(targetKey);
            int depthFormat = Lane2ImmediateRecorder.facet$targetDepthFormat(targetKey);
            int colorAttachments = Lane2ImmediateRecorder.facet$targetColorCount(targetKey);
            twin = VulkanImmediateParticleRecordsPipeline.create(b.context, colorFormat, depthFormat, colorBlend,
                    true, false, VulkanCullState.NONE, polygonMode, logicOp, depthCompareOp,
                    b.drawRecords.descriptorSetLayout(), colorAttachments);
            this.particlePipelines.put(branchKey, twin);
        }
        return twin;
    }

    /**
     * {@return the bindless array twin of a BLOCK records pipeline, built on first use}, or null
     * when no array layout is offered, the pipeline is already an array twin, or creation fails.
     */
    VulkanImmediateBlockRecordsPipeline facet$arrayBlockPipelineForBatch(
            VulkanImmediateBlockRecordsPipeline recordsTwin, long arraySetLayout) {
        if (recordsTwin == null || arraySetLayout == VK_NULL_HANDLE
                || !recordsTwin.facet$bindlessArrayEligible()) {
            return null;
        }
        VulkanImmediateBlockRecordsPipeline twin = this.blockArrayPipelines.get(recordsTwin);
        if (twin == null) {
            try {
                twin = VulkanImmediateBlockRecordsPipeline.createArrayLike(recordsTwin,
                        arraySetLayout);
            } catch (RuntimeException | LinkageError error) {
                return null;
            }
            this.blockArrayPipelines.put(recordsTwin, twin);
        }
        return twin;
    }

    /**
     * {@return the bindless array twin of a PARTICLE records pipeline, built on first use}, or
     * null when no array layout is offered, the pipeline is already an array twin, or creation fails.
     */
    VulkanImmediateParticleRecordsPipeline facet$arrayParticlePipelineForBatch(
            VulkanImmediateParticleRecordsPipeline recordsTwin, long arraySetLayout) {
        if (recordsTwin == null || arraySetLayout == VK_NULL_HANDLE
                || !recordsTwin.facet$bindlessArrayEligible()) {
            return null;
        }
        VulkanImmediateParticleRecordsPipeline twin = this.particleArrayPipelines.get(recordsTwin);
        if (twin == null) {
            try {
                twin = VulkanImmediateParticleRecordsPipeline.createArrayLike(recordsTwin,
                        arraySetLayout);
            } catch (RuntimeException | LinkageError error) {
                return null;
            }
            this.particleArrayPipelines.put(recordsTwin, twin);
        }
        return twin;
    }

    /**
     * {@return the bindless array twin of an ITEM records pipeline (unlit or lit), built on first
     * use}, or null when no array layout is offered, the pipeline is already an array twin, or
     * creation fails.
     */
    VulkanImmediateItemRecordsPipeline facet$arrayItemPipelineForBatch(
            VulkanImmediateItemRecordsPipeline recordsTwin, long arraySetLayout) {
        if (recordsTwin == null || arraySetLayout == VK_NULL_HANDLE
                || !recordsTwin.facet$bindlessArrayEligible()) {
            return null;
        }
        VulkanImmediateItemRecordsPipeline twin = this.itemArrayPipelines.get(recordsTwin);
        if (twin == null) {
            try {
                twin = VulkanImmediateItemRecordsPipeline.createArrayLike(recordsTwin,
                        arraySetLayout);
            } catch (RuntimeException | LinkageError error) {
                return null;
            }
            this.itemArrayPipelines.put(recordsTwin, twin);
        }
        return twin;
    }

    /**
     * {@return the bindless array twin of a base-texture records twin, built on first use}, or
     * null when the twin's variant has no array form (see
     * {@link VulkanImmediateTextureRecordsPipeline#facet$bindlessArrayEligible()}), when no
     * array layout is offered, or when the build fails - the capture then keeps the records
     * twin and its per-texture form, which is the fallback this slice exists beside, never a
     * dropped draw.
     *
     * @param recordsTwin   the prepared pipeline the capture resolved for the group
     * @param arraySetLayout the bindless texture array's set layout, from the context's binding
     */
    VulkanImmediateTextureRecordsPipeline facet$arrayPipelineForBatch(
            VulkanImmediateTextureRecordsPipeline recordsTwin, long arraySetLayout) {
        if (recordsTwin == null || arraySetLayout == VK_NULL_HANDLE
                || !recordsTwin.facet$bindlessArrayEligible()) {
            return null;
        }
        VulkanImmediateTextureRecordsPipeline twin = this.textureArrayPipelines.get(recordsTwin);
        if (twin == null) {
            try {
                twin = VulkanImmediateTextureRecordsPipeline.createArrayLike(recordsTwin,
                        arraySetLayout);
            } catch (RuntimeException | LinkageError error) {
                return null;
            }
            this.textureArrayPipelines.put(recordsTwin, twin);
        }
        return twin;
    }
    /** {@return the particle pipelines' summed descriptor-set count, for the backend's descriptor census}. */
    long facet$particleSetsCreated() {
        long total = 0;
        for (VulkanImmediateParticleRecordsPipeline twin : this.particlePipelines.valuesSnapshot()) {
            total += twin.setsCreated;
        }
        return total;
    }

    /** {@return the block pipelines' summed descriptor-set count, for the backend's descriptor census}. */
    long facet$blockSetsCreated() {
        long total = 0;
        for (VulkanImmediateBlockRecordsPipeline twin : this.blockPipelines.valuesSnapshot()) {
            total += twin.setsCreated;
        }
        return total;
    }

    /**
     * Deletes every cached pipeline of every family and empties the caches: the release the
     * backend's two teardown sites run, in place of the per-family cache walks they used to do
     * (and of the twin-map walks over the previous host's identity maps).
     *
     * @return how many pipelines were deleted, for the teardown sites' release count
     */
    int facet$releaseAll() {
        int released = 0;
        for (BranchCache<VulkanImmediateTextureRecordsPipeline> cache
                : java.util.List.of(this.texturePipelines, this.positionTexPipelines,
                        this.positionOnlyPipelines, this.positionTexColorNormalPipelines,
                        this.positionTexNormalPipelines, this.positionNormalPipelines,
                        this.texGenPipelines, this.combine4Pipelines)) {
            for (VulkanImmediateTextureRecordsPipeline pipeline : cache.drain()) {
                pipeline.delete();
                released++;
            }
        }
        for (VulkanImmediateTextureRecordsPipeline pipeline : this.textureArrayPipelines.values()) {
            pipeline.delete();
            released++;
        }
        this.textureArrayPipelines.clear();
        for (VulkanImmediateBlockRecordsPipeline pipeline : this.blockArrayPipelines.values()) {
            pipeline.delete();
            released++;
        }
        this.blockArrayPipelines.clear();
        for (VulkanImmediateParticleRecordsPipeline pipeline : this.particleArrayPipelines.values()) {
            pipeline.delete();
            released++;
        }
        this.particleArrayPipelines.clear();
        for (VulkanImmediateItemRecordsPipeline pipeline : this.itemArrayPipelines.values()) {
            pipeline.delete();
            released++;
        }
        this.itemArrayPipelines.clear();
        for (VulkanImmediateColourRecordsPipeline pipeline : this.colourPipelines.drain()) {
            pipeline.delete();
            released++;
        }
        for (VulkanImmediateItemRecordsPipeline pipeline : this.itemPipelines.drain()) {
            pipeline.delete();
            released++;
        }
        for (VulkanImmediateBlockRecordsPipeline pipeline : this.blockPipelines.drain()) {
            pipeline.delete();
            released++;
        }
        for (VulkanImmediateParticleRecordsPipeline pipeline : this.particlePipelines.drain()) {
            pipeline.delete();
            released++;
        }
        return released;
    }
}
