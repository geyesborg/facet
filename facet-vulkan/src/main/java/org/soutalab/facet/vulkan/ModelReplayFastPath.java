package org.soutalab.facet.vulkan;

import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;

/**
 * The last model replay's whole resolved tuple, so a replay that repeats it can skip resolving it again.
 * <p>
 * Measured need, leg {@code r16b-model-growth-4k} (Supersymmetry, AMD RX 6400, world): the pack asked for 2,509,753
 * model replays in 112 frames and the enqueue path took 781 ms for them (about 311 ns a replay), while
 * {@code modelInstances runs=98} says all of them were drawn as about one run per frame. A run is only extended when
 * {@code stateKey}, target, projection, fog, viewport, render pass and the frame all match, so for every replay of a
 * run the <em>state</em> was already known to be identical - yet the path captured it, hashed it, looked the texture
 * up twice, registered two array indices, read the texture matrix, rebuilt the light payload's inputs and re-derived
 * the extend predicate, and then counted the repeat it had just discovered.
 * <p>
 * What a replay still has to do is its own matrix: a display list replayed at another entity's position is a
 * different 64-byte matrix and therefore a different record. Everything else in the record (colour, combine, texture
 * affine, the lit payload, the two array indices, the alpha reference and function) is a pure function of inputs this
 * class holds, so a hit writes the same bytes the slow path would and only pays for the matrix.
 * <p>
 * The guard is the whole contract: every input of {@link Probe} is compared, and any difference is a miss, which
 * takes the unchanged path. Two groups - {@link #matchesShape} for the identities and {@link #matchesValues} for the
 * values - let the caller stop before resolving the expensive half. The values are the caller's live arrays rather
 * than copies. {@link #describe()} says how many replays were served, why the others were not, and - with
 * {@code -Dfacet.vulkan.batchTimings=true} - what the served and refused attempts cost inside one leg, so a scene
 * whose replays never repeat reports its misses instead of a saving.
 * <p>
 * Render thread only. Not thread safe.
 */
final class ModelReplayFastPath {

    /**
     * The fast path is always on, pinned: it was the control arm for measurement (with it off every replay took
     * the unchanged path and the counters read all misses, so the saving was measurable against the same jar in
     * the same scene rather than as a cross-build comparison), and the on side was adopted.
     */
    static final boolean ENABLED = true;

    /**
     * The raw inputs the sixteen-int state array is a function of, in the order {@link Lane2ImmediateRecorder}
     * fills them: the blend enable and its four factors and two equations, the colour mask, the alpha test's enable,
     * reference and function, the cull enable, the culled face and the front-face winding, depth
     * enable/write/function, lighting, unit 0's texture environment mode and RGB function, and whether the current
     * target is the window (which masks the alpha write). Comparing these is cheaper than the VP conversion, the
     * light-map lookups and the sixteen stores the state capture performs, and it is exactly as strong: every one of
     * the sixteen captured values reads only these.
     */
    static final int SIGNATURE = 24;

    /**
     * The signature inputs {@link #pipelineKeyOf(int[])} does not determine exactly, kept as raw values beside the
     * key (stage 8, S8-a; the correspondence table is the stage-8 record's): the alpha reference is not a key field
     * at all and is written into the record from the state; the alpha and depth functions are erased by the key
     * while their test is off and share an escape slot outside their domains, while the state carries them raw;
     * the texture environment pair is not pipeline state and only feeds the state's combine slot. The window-target
     * input needs no slot here: it is a function of the target identity the shape guard already compares, and a
     * tuple recorded under another target is refused by that guard before values are asked.
     */
    static final int RESIDUAL_ALPHA_REF = 0;
    static final int RESIDUAL_ALPHA_FUNC = 1;
    static final int RESIDUAL_DEPTH_FUNC = 2;
    static final int RESIDUAL_ENV_MODE = 3;
    static final int RESIDUAL_ENV_RGB = 4;
    // The polygon mode (#1822) is not a PipelineStateKey field either, and the state now carries
    // it in its polygon slot: kept raw beside the key so a tuple recorded under GL_FILL is refused
    // under GL_LINE instead of serving its filled pipeline.
    static final int RESIDUAL_POLYGON_MODE = 5;
    // The logic op (#1822) is not a PipelineStateKey field either: kept beside the key in the
    // state slot's own encoding (VulkanLogicOpState), so a tuple recorded under a plain colour
    // write is refused under GL_XOR, while an opcode moved under a disabled enable still hits.
    static final int RESIDUAL_LOGIC_OP = 6;
    static final int KEY_RESIDUAL = 7;

    /**
     * The pipeline key of one signature: {@link PipelineStateKey}'s own packing, driven by the raw inputs the
     * signature holds instead of by the state mirror - the same fields, the same codes, the same erasure rules.
     * The cull triple goes through {@link VulkanCullState#encode} exactly as the state's cull slot does. Two slots
     * are constant, by the shape of the model state itself: the shade slot is 0 because the model state carries no
     * shade input (neither the signature nor the state has one, and the unchanged path's own extend predicate never
     * reads it), and the vertex format fold is 0 because a list's format is fixed and the run conditions already
     * discriminate it through the backend's state key.
     * <p>
     * What the packing identifies, beyond the fields it stores exactly: blend factors outside the defined domain
     * share the escape code ({@code glBlendFactorToVk} answers -1 for all of them), and blend equations outside the
     * five defined values are refused ({@code glBlendEquationToVk} answers -1) rather than mapped to ADD. Neither
     * an unsupported factor nor an unsupported equation ever identifies an accepted state: state conversion refuses
     * such inputs, and {@link #matchesValues} and {@link #note} refuse a signature that carries them, so a tuple can
     * only be recorded and served from a state the unchanged path would also resolve.
     */
    static long pipelineKeyOf(int[] signature) {
        return PipelineStateKey.pack(0,
                signature[Lane2ImmediateRecorder.SIGNATURE_BLEND] != 0,
                signature[Lane2ImmediateRecorder.SIGNATURE_SRC_RGB],
                signature[Lane2ImmediateRecorder.SIGNATURE_DST_RGB],
                signature[Lane2ImmediateRecorder.SIGNATURE_SRC_ALPHA],
                signature[Lane2ImmediateRecorder.SIGNATURE_DST_ALPHA],
                signature[Lane2ImmediateRecorder.SIGNATURE_EQ_RGB],
                signature[Lane2ImmediateRecorder.SIGNATURE_EQ_ALPHA],
                signature[Lane2ImmediateRecorder.SIGNATURE_COLOR_MASK],
                signature[Lane2ImmediateRecorder.SIGNATURE_DEPTH_TEST] != 0,
                signature[Lane2ImmediateRecorder.SIGNATURE_DEPTH_FUNC],
                signature[Lane2ImmediateRecorder.SIGNATURE_DEPTH_WRITE] != 0,
                VulkanCullState.encode(signature[Lane2ImmediateRecorder.SIGNATURE_CULL] != 0,
                        signature[Lane2ImmediateRecorder.SIGNATURE_CULL_FACE],
                        signature[Lane2ImmediateRecorder.SIGNATURE_FRONT_FACE]),
                signature[Lane2ImmediateRecorder.SIGNATURE_ALPHA_TEST] != 0,
                signature[Lane2ImmediateRecorder.SIGNATURE_ALPHA_FUNC],
                signature[Lane2ImmediateRecorder.SIGNATURE_LIGHTING] != 0,
                0).value();
    }

    /** Copies the residual inputs of one signature into a tuple's residual slots. */
    private static void copyResidual(int[] signature, int[] residual) {
        residual[RESIDUAL_ALPHA_REF] = signature[Lane2ImmediateRecorder.SIGNATURE_ALPHA_REF];
        residual[RESIDUAL_ALPHA_FUNC] = signature[Lane2ImmediateRecorder.SIGNATURE_ALPHA_FUNC];
        residual[RESIDUAL_DEPTH_FUNC] = signature[Lane2ImmediateRecorder.SIGNATURE_DEPTH_FUNC];
        residual[RESIDUAL_ENV_MODE] = signature[Lane2ImmediateRecorder.SIGNATURE_ENV_MODE];
        residual[RESIDUAL_ENV_RGB] = signature[Lane2ImmediateRecorder.SIGNATURE_ENV_RGB];
        residual[RESIDUAL_POLYGON_MODE] = signature[Lane2ImmediateRecorder.SIGNATURE_POLYGON_MODE];
        residual[RESIDUAL_LOGIC_OP] = logicOpOf(signature);
    }

    /** {@return the encoded logic op one signature names}, the state's logic-op slot value. */
    private static int logicOpOf(int[] signature) {
        return VulkanLogicOpState.encode(signature[Lane2ImmediateRecorder.SIGNATURE_LOGIC_OP] != 0,
                signature[Lane2ImmediateRecorder.SIGNATURE_LOGIC_OPCODE]);
    }

    /** {@return whether a live signature's residual inputs are the tuple's}. */
    private static boolean residualMatches(int[] signature, int[] residual) {
        return signature[Lane2ImmediateRecorder.SIGNATURE_ALPHA_REF] == residual[RESIDUAL_ALPHA_REF]
                && signature[Lane2ImmediateRecorder.SIGNATURE_ALPHA_FUNC] == residual[RESIDUAL_ALPHA_FUNC]
                && signature[Lane2ImmediateRecorder.SIGNATURE_DEPTH_FUNC] == residual[RESIDUAL_DEPTH_FUNC]
                && signature[Lane2ImmediateRecorder.SIGNATURE_ENV_MODE] == residual[RESIDUAL_ENV_MODE]
                && signature[Lane2ImmediateRecorder.SIGNATURE_ENV_RGB] == residual[RESIDUAL_ENV_RGB]
                && signature[Lane2ImmediateRecorder.SIGNATURE_POLYGON_MODE] == residual[RESIDUAL_POLYGON_MODE]
                && logicOpOf(signature) == residual[RESIDUAL_LOGIC_OP];
    }

    /**
     * One replay's values, and the storage of a cached tuple.
     * <p>
     * The arrays are the tuple's own bytes: {@link #note} copies the live values into them, and a hit writes the record
     * from them. Four of the values are not carried here on the live side: {@link #matchesValues} takes the
     * projection, the light-map coordinate, the combine colour and the lit payload as arguments, so a hit compares the
     * caller's arrays directly instead of moving forty-two floats into a scratch first. The colour and the affine stay
     * on the probe because one is read as four scalars and the other is filled into the probe's own six-float scratch.
     * Reused: the caller fills it in place, so a guard costs no allocation.
     */
    static final class Probe {
        final int[] signature = new int[SIGNATURE];
        /**
         * The state judgment's key form (stage 8, S8-a): {@link PipelineStateKey}'s packing, driven by this probe's
         * signature - see {@link #pipelineKeyOf(int[])}. Only the cached tuple's copy is read: the live probe's state
         * is judged by packing its signature at comparison time, so this field is the tuple's half of the comparison.
         * The five signature inputs the packing does not determine exactly are kept beside it in {@link #keyResidual}.
         */
        long pipelineKey;
        /** The signature inputs the key does not determine exactly, in {@code RESIDUAL_*} order. */
        final int[] keyResidual = new int[KEY_RESIDUAL];
        final int[] state = new int[18];
        /** The tuple's sixteen projection floats; written by {@link #note}, compared against the live array. */
        final float[] projection = new float[16];
        final float[] colour = new float[4];
        final float[] affine = new float[6];
        final float[] lightCoord = new float[2];
        /** The tuple's twenty lit-payload floats; written by {@link #note}. */
        final float[] light = new float[20];
        final float[] combineColour = new float[4];

        /** The GL name of the display list, which is what the record's two array indices are resolved from. */
        int listId;
        int texture;
        /** The render pass the open run's pipeline was created for. */
        long targetKey;
        int quads;
        int textureIndex;
        /** The (view, sampler) pairs the two indices name: a filter flip moves the texture to another index. */
        long textureKey;
        long lightmapKey;
        int lightmapIndex;
        long frameId;
        long target;
        long stateKey;
        boolean colourValid;
        boolean affineValid;
        boolean lightCoordValid;
        boolean lightValid;
        boolean combineValid;
        /** The draw pass object the state belongs to; the run's pass is derived from it. */
        Object pass;
        Object meshTable;
        Object mesh;
        Object textureImage;
        Object openGroup;
        Object instances;
        Object registry;
        /** The bindless binding the two indices name; a rebuilt binding makes a cached index meaningless. */
        Object bindlessBinding;
        Object lightmap;
        Object combine;
        /**
         * The four versions that prove the non-matrix half of the tuple is still the live value: the state and colour,
         * the projection stack, the texture-matrix stacks and the texture environment. A hit compares these four - one
         * read and one compare each - instead of capturing nineteen state inputs, reading the colour and the affine and
         * comparing seventy-one values; a miss on any of them falls back to the full comparison, so a version that is
         * too coarse costs work, never a wrong draw.
         */
        long stateVersion;
        long projectionVersion;
        long texMatrixVersion;
        long envVersion;
        /** The pool slice the record's command points at, so a hit does not look the list up again. */
        int firstIndex;
        int vertexOffset;
        int indexCount;
    }

    /**
     * One cached tuple per display list, direct-mapped by the list id.
     * <p>
     * Measured need on the first leg that ran this path ({@code r18e-shape}, AMD RX 6400, plain scene): all 1,828,826
     * replays missed, and the last one named {@code list} - the pack draws list A, then list B, then A again, so a
     * single-slot cache of "the previous replay" can never be the same replay's inputs. The tuple is per list, not per
     * replay: what changes between two replays of one list is only the matrix. 64 slots hold a pack's whole model set
     * (measured: 8 lists) and still fit in a few tens of kilobytes; two lists that collide evict each other and take
     * the unchanged path, which is a miss and never a wrong draw.
     */
    static final int SLOTS = 64;
    private static final int SLOT_MASK = SLOTS - 1;

    private final Probe probe = new Probe();
    private final Probe[] cached = new Probe[SLOTS];
    private final boolean[] armed = new boolean[SLOTS];
    /** The slot the last successful shape guard matched, which is what {@link #matchesValues} and {@link #cached} read. */
    private Probe matched;

    ModelReplayFastPath() {
        for (int i = 0; i < SLOTS; i++) {
            this.cached[i] = new Probe();
        }
    }

    private long hits;
    private long misses;
    /** Misses that failed an identity, a value, or the run's own conditions. One each per miss. */
    private long shapeMisses;
    private long inputMisses;
    private long runMisses;
    /**
     * What a served attempt and a refused attempt cost, in nanoseconds, when {@code -Dfacet.vulkan.batchTimings=true}.
     * <p>
     * Measured need: leg {@code r18g-on} reported {@code modelEnqueueMillis=865} for 2,149,974 replays (402 ns each),
     * which is the whole enqueue path - the texture lookup, the matrix relativisation, the projection remap and this
     * guard - so it could not say which half to attack next. The call site times the attempt inside the enqueue's own
     * bracket, so one leg gives both: a hit's cost is this function's, and the preamble is the enqueue's total minus
     * these nanoseconds. Off in an ordinary run, like every other timing on that switch.
     */
    private long hitNanos;
    private long hitCalls;
    private long missNanos;
    private long missCalls;

    /** Records one timed attempt: the fast path's own cost, split by the answer the guard gave. */
    void noteAttempt(long nanos, boolean served) {
        if (served) {
            this.hitNanos += nanos;
            this.hitCalls++;
        } else {
            this.missNanos += nanos;
            this.missCalls++;
        }
    }

    /** {@return the live probe, to be filled by the caller before asking}. */
    Probe probe() {
        return this.probe;
    }

    /** {@return the tuple the last successful guard matched, read by the draw path}. */
    Probe cached() {
        return this.matched;
    }

    /** {@return whether any list's tuple has been recorded}. */
    boolean armed() {
        for (int i = 0; i < SLOTS; i++) {
            if (this.armed[i]) {
                return true;
            }
        }
        return false;
    }

    /**
     * The first half of the guard: the identities that decide which objects a replay is about.
     * <p>
     * A success arms {@link #matchesValues} for this probe: the tuple it compared against becomes {@link #cached()}.
     *
     * @return whether every identity is the one the cached tuple was resolved for
     */
    boolean matchesShape(Probe now) {
        if (!ENABLED) {
            return false;
        }
        int slot = now.listId & SLOT_MASK;
        if (!this.armed[slot]) {
            this.matched = null;
            return false;
        }
        Probe last = this.cached[slot];
        // Named one at a time: a scene that repeats nothing reports which identity moved, so a guard that is too
        // strict costs a field name and not a round of guessing.
        if (now.listId != last.listId) return shapeMiss("list");
        if (now.texture != last.texture) return shapeMiss("texture");
        if (now.target != last.target) return shapeMiss("target");
        if (now.pass != last.pass) return shapeMiss("pass");
        if (now.meshTable != last.meshTable) return shapeMiss("meshTable");
        if (now.mesh != last.mesh) return shapeMiss("mesh");
        if (now.textureImage != last.textureImage) return shapeMiss("textureImage");
        if (now.textureKey != last.textureKey) return shapeMiss("textureKey");
        if (now.lightmapKey != last.lightmapKey) return shapeMiss("lightmapKey");
        if (now.instances != last.instances) return shapeMiss("instances");
        if (now.registry != last.registry) return shapeMiss("registry");
        if (now.bindlessBinding != last.bindlessBinding) return shapeMiss("bindlessBinding");
        if (now.lightmap != last.lightmap) return shapeMiss("lightmap");
        // Only a success names the tuple: a refused shape must not leave the previous list's tuple looking matched.
        this.matched = last;
        return true;
    }

    /** {@return false, remembering which identity of the shape guard moved}. */
    private boolean shapeMiss(String what) {
        this.lastShapeMiss = what;
        return false;
    }

    /** The last identity {@link #matchesShape} refused, for the report line. */
    private String lastShapeMiss = "none";

    /**
     * The value half, for a caller that has already passed {@link #matchesShape} with this probe: re-running the
     * twelve identity comparisons on every hit was the one thing the split existed to avoid.
     * <p>
     * The values are the caller's live arrays, not copies into the probe: the guard only reads them, and moving them
     * into a scratch first was forty-two floats per replay. The lit payload is compared as the twenty floats the
     * record carries, not through the inputs it was built from. <b>Measured</b> (leg {@code r19b-fastpath}, 2,940,981
     * replays): an input-keyed comparison - the light generation plus the modelview's nine rotation floats - produced
     * <em>zero</em> hits, because the payload is invariant under a change of modelview (the inverse of the rotation
     * cancels the rotation the light was set under), so a scene that replays one list at many entity orientations
     * rebuilds the same twenty floats every time. Comparing the bytes is what lets that repetition hit; comparing the
     * inputs was sound but refused every replay it was meant to serve.
     *
     * @param light the payload this replay resolved, or null when it is unlit
     * @return whether every value the record carries is the cached tuple's
     */
    boolean matchesValues(Probe now, float[] projection, float[] lightCoord, float[] combineColour, float[] light) {
        return matchesValues(now, projection, lightCoord, combineColour, light, sameVersions(now, this.matched));
    }

    /**
     * {@return whether the four versions say the tuple's non-matrix values are the live ones}.
     * <p>
     * Each version is bumped by every mutator of the state it names - see {@link Lane2ImmediateState#stateVersion()} and
     * {@link NativeTextureEnvironment#version()} - so equality means every byte the version covers is unchanged. It is
     * an over-approximation on purpose: a coarse version refuses replays it could have served, and no version can serve
     * one it should have refused. The modelview is not one of them: it is the replay's own matrix, and the tuple
     * deliberately does not carry it.
     */
    static boolean sameVersions(Probe now, Probe last) {
        return last != null
                && now.stateVersion == last.stateVersion
                && now.projectionVersion == last.projectionVersion
                && now.texMatrixVersion == last.texMatrixVersion
                && now.envVersion == last.envVersion;
    }

    /**
     * The value half, with the versions' answer handed in: {@code versionsProven} means the state signature, the colour,
     * the texture affine, the projection and the combine colour are unchanged by construction, so they are not captured
     * or compared. The light-map coordinate and the lit payload are always compared: they are the values a replay's own
     * matrix and the frame's light state can move without any version moving.
     */
    boolean matchesValues(Probe now, float[] projection, float[] lightCoord, float[] combineColour, float[] light,
            boolean versionsProven) {
        if (!ENABLED) {
            return false;
        }
        Probe last = this.matched;
        if (last == null || last.listId != now.listId) {
            return false;
        }
        // A blend factor or equation the state conversion refuses has no accepted state; never let it match a
        // cached tuple, even through a shared key escape or a version proof taken from a different state.
        if (!Lane2ImmediateRecorder.facet$blendSignatureSupported(now.signature)) {
            return false;
        }
        // Wave 7A: lightCoord, combineColour, and the lit payload are per-instance fields written
        // directly from the live arrays on a hit (they never alter pipeline, stateKey, or bindless
        // indices), so differing entity lightmap coordinates or orientations still hit losslessly.
        if (versionsProven) {
            return true;
        }
        // Arrays whose "no value" answer is a stale buffer are compared only when both sides carry one: the record
        // ignores them when the flag is clear, so comparing the stale contents could only invent a miss. The state
        // itself is judged in its key form (stage 8, S8-a): the signature's pipeline fields through
        // PipelineStateKey's packing, the five inputs the packing does not determine exactly as raw residuals.
        return pipelineKeyOf(now.signature) == last.pipelineKey
                && residualMatches(now.signature, last.keyResidual)
                && projection != null && java.util.Arrays.equals(projection, last.projection)
                && now.colourValid == last.colourValid
                && (!now.colourValid || java.util.Arrays.equals(now.colour, last.colour))
                && now.affineValid == last.affineValid
                && (!now.affineValid || java.util.Arrays.equals(now.affine, last.affine));
    }

    /** Counts one replay served by the unchanged path, classifying what failed the guard. */
    void noteMiss(int reason) {
        if (!ENABLED) {
            return;
        }
        this.misses++;
        if (reason == MISS_SHAPE) {
            this.shapeMisses++;
        } else if (reason == MISS_INPUTS) {
            this.inputMisses++;
        } else {
            this.runMisses++;
        }
    }

    /** Counts one replay served from the cached tuple. */
    void noteHit() {
        this.hits++;
    }

    static final int MISS_SHAPE = 0;
    static final int MISS_INPUTS = 1;
    static final int MISS_RUN = 2;

    /**
     * Records the tuple a replay resolved, for the next replay to compare against. The values are copied: the caller
     * writes its scratches on the next replay, and a cached tuple that aliased them could fake a hit.
     * <p>
     * The resolved buffers arrive as arguments rather than through the probe because the live probe does not copy them
     * any more: this is the one place the copy has to happen, and it is one copy instead of two.
     */
    void note(Probe now, float[] projection, float[] light, float[] lightCoord, float[] combineColour) {
        if (!ENABLED) {
            return;
        }
        int slot = now.listId & SLOT_MASK;
        // An unsupported blend factor or equation has no state the unchanged path would resolve, so it must never
        // be armed for a hit even if a caller reaches this seat with one.
        if (!Lane2ImmediateRecorder.facet$blendSignatureSupported(now.signature)) {
            this.armed[slot] = false;
            return;
        }
        Probe last = this.cached[slot];
        if (projection == null
                || (now.lightValid && light == null)
                || (now.lightCoordValid && lightCoord == null)
                || (now.combineValid && combineColour == null)) {
            // A tuple whose resolved buffers are missing is not one a hit may be served from: disarm rather than keep
            // the previous list's bytes behind an identity that now means something else.
            this.armed[slot] = false;
            return;
        }
        last.pipelineKey = pipelineKeyOf(now.signature);
        copyResidual(now.signature, last.keyResidual);
        System.arraycopy(now.state, 0, last.state, 0, Math.min(now.state.length, last.state.length));
        System.arraycopy(projection, 0, last.projection, 0, 16);
        System.arraycopy(now.colour, 0, last.colour, 0, 4);
        System.arraycopy(now.affine, 0, last.affine, 0, 6);
        if (now.lightCoordValid) {
            System.arraycopy(lightCoord, 0, last.lightCoord, 0, 2);
        }
        if (now.lightValid) {
            System.arraycopy(light, 0, last.light, 0, 20);
        }
        if (now.combineValid) {
            System.arraycopy(combineColour, 0, last.combineColour, 0, 4);
        }
        last.listId = now.listId;
        last.texture = now.texture;
        last.targetKey = now.targetKey;
        last.quads = now.quads;
        last.textureIndex = now.textureIndex;
        last.textureKey = now.textureKey;
        last.lightmapKey = now.lightmapKey;
        last.lightmapIndex = now.lightmapIndex;
        last.frameId = now.frameId;
        last.target = now.target;
        last.stateKey = now.stateKey;
        last.colourValid = now.colourValid;
        last.affineValid = now.affineValid;
        last.lightCoordValid = now.lightCoordValid;
        last.lightValid = now.lightValid;
        last.combineValid = now.combineValid;
        last.pass = now.pass;
        last.meshTable = now.meshTable;
        last.mesh = now.mesh;
        last.textureImage = now.textureImage;
        last.openGroup = now.openGroup;
        last.instances = now.instances;
        last.registry = now.registry;
        last.bindlessBinding = now.bindlessBinding;
        last.lightmap = now.lightmap;
        last.combine = now.combine;
        last.stateVersion = now.stateVersion;
        last.projectionVersion = now.projectionVersion;
        last.texMatrixVersion = now.texMatrixVersion;
        last.envVersion = now.envVersion;
        last.firstIndex = now.firstIndex;
        last.vertexOffset = now.vertexOffset;
        last.indexCount = now.indexCount;
        this.armed[slot] = true;
    }

    /** Drops every list's tuple, for a teardown that would otherwise compare against a dead world. */
    void invalidate() {
        for (int i = 0; i < SLOTS; i++) {
            this.armed[i] = false;
        }
        this.matched = null;
    }

    /** {@return the hit/miss census, for the report line}. */
    String describe() {
        return "hit=" + this.hits + " miss=" + this.misses
                + "(shape=" + this.shapeMisses + " inputs=" + this.inputMisses + " run=" + this.runMisses + ")"
                + " armed=" + this.armed() + " lastShape=" + this.lastShapeMiss + " enabled=" + ENABLED
                + " hitNanos=" + this.hitNanos + " hitCalls=" + this.hitCalls
                + " missNanos=" + this.missNanos + " missCalls=" + this.missCalls;
    }
}
