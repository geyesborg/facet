package com.rustvulkan;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

import com.rustvulkan.mixin.ModelBoxAccessor;
import com.rustvulkan.mixin.ModelRendererAccessor;
import com.rustvulkan.mixin.TexturedQuadAccessor;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.Vec3d;

public final class EntityModels {
    static final int MAX_PARTS = 4096;
    /** Pose-body layout shared with the wire record: the material block
     * {@link Material#writeInts} emits (44 ints — the two polygon-offset zeros
     * included), then {@link #NODE_INTS} ints per node. */
    static final int BODY_MATERIAL_INTS = 44;
    static final int NODE_INTS = 10;
    private static final int MAX_QUADS = 65536;
    private static final float MODEL_SCALE = 1.0F / 16.0F;
    private static final Map<ModelBase, Registered> MODELS = new IdentityHashMap<>();
    private static final Map<ModelBase, Boolean> UNSUPPORTED = new IdentityHashMap<>();
    private static FeedBuffer feed;
    private static int nextModel = 1;
    /** Stats-token-only pose write classification: windowed counts, never per-record logging. */
    private static final boolean POSE_STATS = Boolean.getBoolean("rustvulkan.stats")
            || java.nio.file.Files.exists(java.nio.file.Path.of("rustvulkan-feed-stats.txt"));
    private static final long[] POSE_STAT_COUNTS = new long[24];
    private static long nextPoseStatLog;

    /** Model ids share one namespace across ModelBase entities and flat
     * item models — items reserve ids here so handles never collide. */
    static int reserveModel() {
        if (nextModel <= 0) {
            throw new IllegalStateException("Entity model handles exhausted");
        }
        return nextModel++;
    }

    /** A registered model's wire id, node index and which nodes are roots —
     * built once at registration, shared by every draw. */
    public record Binding(int model, java.util.Map<ModelRenderer, Integer> index, boolean[] roots) {
    }

    public record Transform(float x, float y, float z, float rx, float ry, float rz,
            float sx, float sy, float sz, boolean visible) {
        public Transform {
            // One per drawn part per frame: check the fields directly, no array.
            if (!(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z) && Float.isFinite(rx)
                    && Float.isFinite(ry) && Float.isFinite(rz) && Float.isFinite(sx) && Float.isFinite(sy)
                    && Float.isFinite(sz))) {
                throw new IllegalArgumentException("Non-finite model value");
            }
        }

        // Immutable: shared instances (Pose fills every node with hidden() per pose per frame).
        private static final Transform IDENTITY = new Transform(0, 0, 0, 0, 0, 0, 1, 1, 1, true);
        private static final Transform HIDDEN = new Transform(0, 0, 0, 0, 0, 0, 1, 1, 1, false);

        public static Transform identity() {
            return IDENTITY;
        }

        /** Parts a model call never drew stay hidden in the pose record — the
         * model's own draw selection decides visibility, not the box list. */
        public static Transform hidden() {
            return HIDDEN;
        }

        static Transform snapshot(ModelRenderer part) {
            return new Transform(
                    part.offsetX + part.rotationPointX * MODEL_SCALE,
                    part.offsetY + part.rotationPointY * MODEL_SCALE,
                    part.offsetZ + part.rotationPointZ * MODEL_SCALE,
                    part.rotateAngleX, part.rotateAngleY, part.rotateAngleZ, 1, 1, 1, part.showModel && !part.isHidden);
        }

        void write(FeedBuffer target) {
            floats(target, new float[] {x, y, z, rx, ry, rz, sx, sy, sz});
            target.putInt(visible ? 1 : 0);
        }
    }

    public record Material(int texture, int sampler, float[] color, float[] lightmap,
            int flags, int depth, int[] blend, int alphaFunc, float alphaRef, float[] blendColor,
            float[] overlay, float[] tex) {
        /** GL_TEXTURE matrix — identity unless a capture ran under an animated
         * texture transform (enchant glint, portal-style effects). */
        private static final float[] IDENTITY = {
                1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

        public Material {
            color = finite(color, 4).clone();
            lightmap = finite(lightmap, 2).clone();
            blendColor = finite(blendColor, 4).clone();
            overlay = finite(overlay, 4).clone();
            tex = tex == null ? IDENTITY.clone() : finite(tex, 16).clone();
            blend = blend.clone();
            if (blend.length != 6 || !Float.isFinite(alphaRef) || alphaRef < 0 || alphaRef > 1
                    || (flags & ~(8191 | EntityDrawState.FOG | EntityDrawState.FOG_BLACK)) != 0 || depth < 512 || depth > 519 || alphaFunc < 512 || alphaFunc > 519
                    || (sampler & ~0xFFF) != 0 || ((sampler >>> 2) & 3) == 3 || ((sampler >>> 4) & 3) == 3) {
                throw new IllegalArgumentException("Invalid model material");
            }
            for (float value : blendColor) {
                if (value < 0 || value > 1) {
                    throw new IllegalArgumentException("Invalid blend constant");
                }
            }
            for (float value : overlay) {
                if (value < 0 || value > 1) {
                    throw new IllegalArgumentException("Invalid material overlay");
                }
            }
            for (int i = 0; i < blend.length; i++) {
                int value = blend[i];
                boolean valid = i < 4 ? value == 0 || value == 1 || value >= 768 && value <= 776 || value >= 32769 && value <= 32772
                        : value >= 32774 && value <= 32776 || value == 32778 || value == 32779;
                if (!valid) {
                    throw new IllegalArgumentException("Invalid blend state");
                }
            }
        }

        public float[] color() { return color.clone(); }
        public float[] lightmap() { return lightmap.clone(); }
        public int[] blend() { return blend.clone(); }
        public float[] blendColor() { return blendColor.clone(); }
        public float[] overlay() { return overlay.clone(); }
        public float[] tex() { return tex.clone(); }

        float[] rawColor() { return color; }
        float[] rawLightmap() { return lightmap; }
        int[] rawBlend() { return blend; }
        float[] rawBlendColor() { return blendColor; }
        float[] rawOverlay() { return overlay; }
        float[] rawTex() { return tex; }

        public Material withOverlay(float red, float green, float blue, float amount) {
            return new Material(texture, sampler, color, lightmap, flags, depth, blend, alphaFunc, alphaRef, blendColor,
                    new float[] {red, green, blue, amount}, tex);
        }

        public static Material opaque(int texture, int light) {
            return opaque(texture, light, true);
        }

        /** `fog` carries the actual GL_FOG state at capture; never forced on. */
        public static Material opaque(int texture, int light, boolean fog) {
            return new Material(texture, 0, new float[] {1, 1, 1, 1}, new float[] {light & 65535, light >>> 16},
                    54 | (fog ? EntityDrawState.FOG : 0), 515, new int[] {770, 771, 1, 0, 32774, 32774}, 516, 0.1F,
                    new float[4], new float[4], null);
        }

        /** Into a wire-layout pose body at offset 0 — the exact field order
         * {@link #write} emits on the wire, as raw int bits. */
        void writeInts(int[] out) {
            int i = 0;
            out[i++] = texture;
            out[i++] = sampler;
            for (float v : color) out[i++] = Float.floatToRawIntBits(v);
            for (float v : lightmap) out[i++] = Float.floatToRawIntBits(v);
            // FOG_BLACK is the Java renderer's own bit: not part of the wire.
            out[i++] = flags & ~EntityDrawState.FOG_BLACK;
            out[i++] = depth;
            for (int v : blend) out[i++] = v;
            out[i++] = alphaFunc;
            out[i++] = Float.floatToRawIntBits(alphaRef);
            for (float v : blendColor) out[i++] = Float.floatToRawIntBits(v);
            out[i++] = 0;
            out[i++] = 0;
            for (float v : overlay) out[i++] = Float.floatToRawIntBits(v);
            for (float v : tex) out[i++] = Float.floatToRawIntBits(v);
        }

        void write(FeedBuffer target) {
            target.putInt(texture).putInt(sampler);
            floats(target, color);
            floats(target, lightmap);
            target.putInt(flags & ~EntityDrawState.FOG_BLACK).putInt(depth).putInts(blend, blend.length).putInt(alphaFunc).putInt(Float.floatToRawIntBits(alphaRef));
            floats(target, blendColor);
            // The shared 64-byte draw state ends with polygon offset factor/units;
            // model poses never use polygon offset, so the pair stays zero.
            target.putInt(0).putInt(0);
            floats(target, overlay);
            floats(target, tex);
        }
    }

    record Node(ModelRenderer source, int parent, Transform bind, List<float[]> quads) {
    }

    private record Registered(int id, List<Node> nodes, java.util.Map<ModelRenderer, Integer> index, Binding binding) {
    }

    private EntityModels() {
    }

    static void attach(FeedBuffer target) {
        feed = target;
    }

    static void reset() {
        MODELS.clear();
        lastBindingOwner = null;
        lastBinding = null;
        UNSUPPORTED.clear();
        SENT_POSES.clear();
        ORDINALS.clear();
    }

    private static final class PoseKey {
        private int entity;
        private int model;
        private int ordinal;

        PoseKey(int entity, int model, int ordinal) {
            set(entity, model, ordinal);
        }

        PoseKey set(int entity, int model, int ordinal) {
            this.entity = entity;
            this.model = model;
            this.ordinal = ordinal;
            return this;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof PoseKey key)) {
                return false;
            }
            return entity == key.entity && model == key.model && ordinal == key.ordinal;
        }

        @Override
        public int hashCode() {
            return (entity * 31 + model) * 31 + ordinal;
        }
    }

    private static final PoseKey POSE_LOOKUP = new PoseKey(0, 0, 0);

    /** The body (material + part transforms) last sent per key, its content id,
     * and the frame it was sent on. Rust keys bodies purely by id — a SAME
     * carries the id and a miss is a visible drop, never a wrong body. A key
     * quiet for RESEND_MARGIN frames gets a full resend instead of a SAME, so
     * a body Rust evicted (1024 idle frames) is always repopulated. */
    private static final class Sent {
        int[] body;
        int id;
        Material material;
        /** Last frame this key was sent; updated in place on a SAME or REPEAT. */
        int frame;
        double x, y, z;
        float[] root;

        Sent(int[] body, int id, Material material, int frame, double x, double y, double z, float[] root) {
            this.body = body;
            this.id = id;
            this.material = material;
            this.frame = frame;
            place(x, y, z, root);
        }

        void place(double x, double y, double z, float[] root) {
            this.x = x;
            this.y = y;
            this.z = z;
            if (this.root == null) {
                this.root = root.clone();
            } else {
                System.arraycopy(root, 0, this.root, 0, 16);
            }
        }
    }
    private static final java.util.Map<PoseKey, Sent> SENT_POSES = new java.util.HashMap<>();
    private static final int RESEND_MARGIN = 512;
    /** EntityRepeat collect renders emit full bodies only: their cached window
     * byte-compares exactly (no SAME/full alternation) and every record it
     * holds is self-contained. */
    private static boolean forceFull;
    private static int nextBodyId = 1;

    static boolean forceFullPoses(boolean on) {
        boolean previous = forceFull;
        forceFull = on;
        return previous;
    }

    /** Monotonic per-session body ids — never reused, so a stale id on the
     * Rust side can never alias a different body. */
    static int nextBodyId() {
        if (nextBodyId == Integer.MAX_VALUE) {
            nextBodyId = 1;
            SENT_POSES.clear();
        }
        return nextBodyId++;
    }
    private static final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap ORDINALS =
            new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    private static int ordinalFrame = Integer.MIN_VALUE;
    /** Float fields within this of what Rust holds count as unchanged: idle
     * animation leaves ~1e-7 interpolation noise (a closed chest lid's angle)
     * that would otherwise defeat the repeat. Compared against the body Rust
     * holds, not last frame's, so slow drift still sends once it adds up. */
    private static final float POSE_EPSILON = 1e-4F;
    /** Writable root fields in column-major order; indices 3, 7, 11 and 15 are
     * the constant affine/projective row and never cross the wire. */
    private static final int[] PLACE_ROOT_FIELDS = {0, 1, 2, 4, 5, 6, 8, 9, 10, 12, 13, 14};

    private static boolean similar(int[] sent, int[] body, int start, int length) {
        if (sent == null || sent.length != length || body.length < length) {
            return false;
        }
        // Exact equality is the hot idle case; the range overload is intrinsified,
        // while the epsilon pass below preserves the slow-drift rule for animated floats.
        if (java.util.Arrays.equals(sent, start, length, body, start, length)) {
            return true;
        }
        for (int i = start; i < length; i++) {
            if (sent[i] != body[i] && (intField(i)
                    || !(Math.abs(Float.intBitsToFloat(sent[i]) - Float.intBitsToFloat(body[i])) <= POSE_EPSILON))) {
                return false;
            }
        }
        return true;
    }

    /** {@link #body} slots holding ints: texture, sampler, flags, depth, blend
     * factors/equations, alpha func, the polygon-offset zeros, and each
     * transform's visible flag. */
    private static boolean intField(int i) {
        return i < BODY_MATERIAL_INTS ? i <= 1 || (i >= 8 && i <= 16) || i == 22 || i == 23
                : (i - BODY_MATERIAL_INTS) % NODE_INTS == NODE_INTS - 1;
    }

    /** A wire-layout body with every node slot pre-filled with the hidden
     * transform ({@link Transform#hidden()} verbatim); the material block is
     * written by the caller. */
    static int[] newBody(int nodes) {
        int length = BODY_MATERIAL_INTS + nodes * NODE_INTS;
        int[] body = null;
        java.util.ArrayDeque<int[]> pool = nodes >= 0 && nodes < BODY_POOLS.length ? BODY_POOLS[nodes] : null;
        if (pool == null && nodes >= 0 && nodes < BODY_POOLS.length) {
            pool = new java.util.ArrayDeque<>();
            BODY_POOLS[nodes] = pool;
        }
        if (pool != null) {
            body = pool.pollFirst();
        }
        boolean reused = body != null;
        if (body == null) {
            body = new int[length];
        }
        if (reused) {
            java.util.Arrays.fill(body, BODY_MATERIAL_INTS, length, 0);
        }
        int one = Float.floatToRawIntBits(1);
        for (int i = 0; i < nodes; i++) {
            int at = BODY_MATERIAL_INTS + i * NODE_INTS;
            body[at + 6] = one;
            body[at + 7] = one;
            body[at + 8] = one;
        }
        return body;
    }

    static void releaseBody(int[] body) {
        int nodes = (body.length - BODY_MATERIAL_INTS) / NODE_INTS;
        if (body.length >= BODY_MATERIAL_INTS && (body.length - BODY_MATERIAL_INTS) % NODE_INTS == 0
                && nodes < BODY_POOLS.length) {
            java.util.ArrayDeque<int[]> pool = BODY_POOLS[nodes];
            if (pool != null && pool.size() < 16) {
                pool.offerFirst(body);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static final java.util.ArrayDeque<int[]>[] BODY_POOLS = new java.util.ArrayDeque[129];

    /** One drawn node's transform into {@code body} at its slot — the same nine
     * floats and set visibility flag {@link Transform#snapshot} produced
     * (fields validated the same way; scale stays at the hidden pattern's 1). */
    static void writeNode(int[] body, int node, ModelRenderer part, float scale) {
        // scale: the pose root's uniform scale relative to 1/16. GL scales the
        // rotation point with the model but not the offset; the root scales both.
        float x = part.offsetX / scale + part.rotationPointX * MODEL_SCALE;
        float y = part.offsetY / scale + part.rotationPointY * MODEL_SCALE;
        float z = part.offsetZ / scale + part.rotationPointZ * MODEL_SCALE;
        float rx = part.rotateAngleX;
        float ry = part.rotateAngleY;
        float rz = part.rotateAngleZ;
        if (!(Float.isFinite(x) && Float.isFinite(y) && Float.isFinite(z)
                && Float.isFinite(rx) && Float.isFinite(ry) && Float.isFinite(rz))) {
            throw new IllegalArgumentException("Non-finite model value");
        }
        int at = BODY_MATERIAL_INTS + node * NODE_INTS;
        body[at] = Float.floatToRawIntBits(x);
        body[at + 1] = Float.floatToRawIntBits(y);
        body[at + 2] = Float.floatToRawIntBits(z);
        body[at + 3] = Float.floatToRawIntBits(rx);
        body[at + 4] = Float.floatToRawIntBits(ry);
        body[at + 5] = Float.floatToRawIntBits(rz);
        body[at + 9] = 1;
    }

    private static void poseStat(int slot) {
        if (!POSE_STATS) {
            return;
        }
        POSE_STAT_COUNTS[slot]++;
        long now = System.nanoTime();
        if (nextPoseStatLog == 0L) {
            nextPoseStatLog = now + 5_000_000_000L;
            return;
        }
        if (now < nextPoseStatLog) {
            return;
        }
        RustVulkanMod.LOGGER.info("pose writes: repeat={} place={} shared={} sharedParts={} delta={} movedDelta={} full[new={} material={} margin={} force={} other={}]",
                POSE_STAT_COUNTS[0], POSE_STAT_COUNTS[1], POSE_STAT_COUNTS[2], POSE_STAT_COUNTS[21], POSE_STAT_COUNTS[22], POSE_STAT_COUNTS[23],
                POSE_STAT_COUNTS[3], POSE_STAT_COUNTS[4], POSE_STAT_COUNTS[5], POSE_STAT_COUNTS[6], POSE_STAT_COUNTS[7]);
        java.util.Arrays.fill(POSE_STAT_COUNTS, 0L);
        nextPoseStatLog = now + 5_000_000_000L;
    }

    /** Writes a pose — as a TAG_MATRIX_MODEL_POSE_REPEAT when body, position
     * and root all match what this key last sent, or as a sparse
     * TAG_MATRIX_MODEL_POSE_PLACE when only the body matches. Idle mobs cost
     * almost nothing on the wire. {@code body} is the wire-layout array
     * (material block + node slots) up to {@code length}. */
    private static void writePose(FeedBuffer target, int model, int entity, double x, double y, double z,
            float[] root, Material material, int[] body, int length) {
        int frame = EntityCapture.frameIndex();
        if (frame != ordinalFrame) {
            ordinalFrame = frame;
            ORDINALS.clear();
        }
        int ordinal = ORDINALS.addTo((long) entity << 32 | (model & 0xFFFFFFFFL), 1);
        if (SENT_POSES.size() >= 16384) {
            SENT_POSES.clear();
        }
        Sent sent = SENT_POSES.get(POSE_LOOKUP.set(entity, model, ordinal));
        boolean sameLength = sent != null && sent.body.length == length;
        boolean sharedMaterial = sameLength && material != null
                && (sent.material == material || similar(sent.body, body, 0, BODY_MATERIAL_INTS));
        int nodeShape = 0;
        boolean nodesSame = false;
        if (sameLength) {
            if (java.util.Arrays.equals(sent.body, BODY_MATERIAL_INTS, length, body, BODY_MATERIAL_INTS, length)) {
                nodesSame = true;
            } else {
                int nodes = (length - BODY_MATERIAL_INTS) / NODE_INTS;
                nodeShape = nodeDeltaShape(sent.body, body, length, nodes);
                nodesSame = (nodeShape & 0xFFFF) == 0;
            }
        }
        boolean same = sent != null && (sharedMaterial ? nodesSame : material == null && similar(sent.body, body, 0, length));
        boolean placeSame = sent != null && x == sent.x && y == sent.y && z == sent.z && java.util.Arrays.equals(root, sent.root);
        if (!forceFull && same && frame - sent.frame < RESEND_MARGIN) {
            sent.frame = frame;
            if (placeSame) {
                poseStat(0);
                writePoseRepeat(target, sent.id);
            } else {
                poseStat(1);
                writePosePlace(target, sent.id, sent, x, y, z, root);
                sent.place(x, y, z, root);
            }
            return;
        }
        if (!forceFull && sent != null && sharedMaterial && !nodesSame && placeSame && frame - sent.frame < RESEND_MARGIN) {
            poseStat(22);
            int deltaBodyId = nextBodyId();
            writeMatrixPoseNodeDelta(target, sent.id, deltaBodyId, model, entity, sent.body, body, length, nodeShape);
            sent.id = deltaBodyId;
            sent.frame = frame;
            return;
        }
        if (!forceFull && sent != null && sharedMaterial && !nodesSame && !placeSame && frame - sent.frame < RESEND_MARGIN) {
            poseStat(23);
            int deltaBodyId = nextBodyId();
            writeMatrixPoseMovedNodeDelta(target, sent.id, deltaBodyId, model, entity, x, y, z, root, sent, body, length, nodeShape);
            sent.id = deltaBodyId;
            sent.frame = frame;
            sent.place(x, y, z, root);
            return;
        }
        if (!forceFull && sent != null && sharedMaterial && !nodesSame && frame - sent.frame < RESEND_MARGIN) {
            poseStat(2);
            int sharedBodyId = nextBodyId();
            writeMatrixPoseSharedMaterial(target, sent.id, sharedBodyId, model, entity, x, y, z, root, body, length);
            if (sent.body.length != length) {
                sent.body = new int[length];
            }
            System.arraycopy(body, BODY_MATERIAL_INTS, sent.body, BODY_MATERIAL_INTS, length - BODY_MATERIAL_INTS);
            sent.id = sharedBodyId;
            sent.frame = frame;
            sent.place(x, y, z, root);
            return;
        }
        if (!forceFull && sent != null && !sharedMaterial && nodesSame && frame - sent.frame < RESEND_MARGIN) {
            poseStat(21);
            int sharedBodyId = nextBodyId();
            writeMatrixPoseSharedParts(target, sent.id, sharedBodyId, model, entity, x, y, z, root, body);
            // Only the material block reached the wire: the cached body still has the
            // previous node transforms Rust reuses, so retain those bytes here too.
            System.arraycopy(body, 0, sent.body, 0, BODY_MATERIAL_INTS);
            sent.id = sharedBodyId;
            sent.material = material;
            sent.frame = frame;
            sent.place(x, y, z, root);
            return;
        }
        int fullReason = sent == null ? 3 : !sharedMaterial ? 4 : frame - sent.frame >= RESEND_MARGIN ? 5 : forceFull ? 6 : 7;
        poseStat(fullReason);
        int bodyId = same ? sent.id : nextBodyId();
        writeMatrixPose(target, bodyId, model, entity, x, y, z, root, body, length);
        if (sent == null) {
            SENT_POSES.put(new PoseKey(entity, model, ordinal),
                    new Sent(java.util.Arrays.copyOf(body, length), bodyId, material, frame, x, y, z, root));
        } else {
            if (sent.body.length != length) {
                sent.body = new int[length];
            }
            System.arraycopy(body, 0, sent.body, 0, length);
            sent.id = bodyId;
            sent.material = material;
            sent.frame = frame;
            sent.place(x, y, z, root);
        }
    }

    static void writePoseRepeat(FeedBuffer target, int bodyId) {
        if (bodyId <= 0) {
            throw new IllegalArgumentException("Invalid matrix model pose repeat");
        }
        target.poseRepeat(bodyId);
    }

    private static int placementMask(Sent sent, double x, double y, double z, float[] root) {
        int mask = 0;
        for (int field = 0; field < PLACE_ROOT_FIELDS.length; field++) {
            int at = PLACE_ROOT_FIELDS[field];
            if (Float.floatToRawIntBits(root[at]) != Float.floatToRawIntBits(sent.root[at])) {
                mask |= 1 << field;
            }
        }
        if (Double.doubleToRawLongBits(x) != Double.doubleToRawLongBits(sent.x)) {
            mask |= 1 << 12;
        }
        if (Double.doubleToRawLongBits(y) != Double.doubleToRawLongBits(sent.y)) {
            mask |= 1 << 13;
        }
        if (Double.doubleToRawLongBits(z) != Double.doubleToRawLongBits(sent.z)) {
            mask |= 1 << 14;
        }
        return mask;
    }

    private static int placementBytes(int mask) {
        return 4 * Integer.bitCount(mask & 0xFFF) + 8 * Integer.bitCount(mask & 0x7000);
    }

    private static void writePlacementWords(FeedBuffer target, int mask, double x, double y, double z, float[] root) {
        for (int field = 0; field < PLACE_ROOT_FIELDS.length; field++) {
            if ((mask & (1 << field)) != 0) {
                target.putInt(Float.floatToRawIntBits(root[PLACE_ROOT_FIELDS[field]]));
            }
        }
        if ((mask & (1 << 12)) != 0) {
            target.putLong(Double.doubleToRawLongBits(x));
        }
        if ((mask & (1 << 13)) != 0) {
            target.putLong(Double.doubleToRawLongBits(y));
        }
        if ((mask & (1 << 14)) != 0) {
            target.putLong(Double.doubleToRawLongBits(z));
        }
    }

    /** Sparse placement replacement: constant affine-row root fields and every
     * unchanged position/root word stay in Rust's cached pose. */
    private static void writePosePlace(FeedBuffer target, int bodyId, Sent sent, double x, double y, double z, float[] root) {
        if (root.length != 16 || bodyId <= 0 || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || root[3] != 0 || root[7] != 0 || root[11] != 0 || root[15] != 1) {
            throw new IllegalArgumentException("Invalid matrix model pose placement");
        }
        int mask = placementMask(sent, x, y, z, root);
        if (mask == 0) {
            throw new IllegalArgumentException("Empty matrix model pose placement");
        }
        target.begin(FeedBuffer.TAG_MATRIX_MODEL_POSE_PLACE, 12 + placementBytes(mask)).putInt(bodyId).putInt(mask);
        writePlacementWords(target, mask, x, y, z, root);
    }

    private static int[] BODY_SCRATCH = new int[256];
    private static final int[] DELTA_MASKS = new int[MAX_PARTS];

    /** Everything a flat pose record carries besides position and root, as a
     * wire-layout body into {@link #BODY_SCRATCH}; returns the length. */
    private static int body(Material m, List<Transform> parts) {
        int length = BODY_MATERIAL_INTS + parts.size() * NODE_INTS;
        if (BODY_SCRATCH.length < length) {
            BODY_SCRATCH = new int[Math.max(length, BODY_SCRATCH.length * 2)];
        }
        int[] out = BODY_SCRATCH;
        m.writeInts(out);
        int i = BODY_MATERIAL_INTS;
        for (Transform t : parts) {
            out[i++] = Float.floatToRawIntBits(t.x());
            out[i++] = Float.floatToRawIntBits(t.y());
            out[i++] = Float.floatToRawIntBits(t.z());
            out[i++] = Float.floatToRawIntBits(t.rx());
            out[i++] = Float.floatToRawIntBits(t.ry());
            out[i++] = Float.floatToRawIntBits(t.rz());
            out[i++] = Float.floatToRawIntBits(t.sx());
            out[i++] = Float.floatToRawIntBits(t.sy());
            out[i++] = Float.floatToRawIntBits(t.sz());
            out[i++] = t.visible() ? 1 : 0;
        }
        return length;
    }

    public static Binding register(ModelBase owner, ModelRenderer[] roots) {
        if (feed == null || UNSUPPORTED.containsKey(owner)) {
            return null;
        }
        Registered registered = MODELS.get(owner);
        if (registered == null) {
            List<Node> nodes;
            try {
                nodes = snapshot(roots, box -> ((ModelBoxAccessor) box).rvQuads(),
                        quad -> ((TexturedQuadAccessor) quad).rvInvertNormal());
            } catch (IllegalArgumentException unsupported) {
                UNSUPPORTED.put(owner, true);
                RustVulkanMod.LOGGER.warn("Native model export unavailable for {}: {}", owner.getClass().getName(), unsupported.getMessage());
                return null;
            }
            if (nextModel <= 0) {
                throw new IllegalStateException("Entity model handles exhausted");
            }
            java.util.Map<ModelRenderer, Integer> index = new IdentityHashMap<>();
            for (int i = 0; i < nodes.size(); i++) {
                index.put(nodes.get(i).source(), i);
            }
            boolean[] rootFlags = new boolean[nodes.size()];
            for (int i = 0; i < nodes.size(); i++) {
                rootFlags[i] = nodes.get(i).parent() < 0;
            }
            int id = reserveModel();
            registered = new Registered(id, nodes, index, new Binding(id, index, rootFlags));
            writeDefinition(feed, id, nodes);
            MODELS.put(owner, registered);
            JavaEntities.modelRegistered(id, nodes);
            lastBindingOwner = null;
            RustVulkanMod.LOGGER.debug("Exported CPU model {} with {} parts, without GL capture", id, nodes.size());
        }
        return registered.binding();
    }

    /** The binding of an already-registered model, or null — no root walk. */
    static Binding binding(ModelBase owner) {
        // Consecutive parts almost always belong to the same model.
        if (owner == lastBindingOwner) {
            return lastBinding;
        }
        Registered registered = MODELS.get(owner);
        Binding binding = registered == null ? null : registered.binding();
        if (binding != null) {
            lastBindingOwner = owner;
            lastBinding = binding;
        }
        return binding;
    }

    /** One-entry cache of {@link #binding}; reset whenever MODELS changes. */
    private static ModelBase lastBindingOwner;
    private static Binding lastBinding;

    static boolean unsupported(ModelBase owner) {
        return UNSUPPORTED.containsKey(owner);
    }

    /** The registered model a part belongs to — resolved through {@code
     * ModelRenderer.baseModel} at the call site (unbracketed draws, overridden
     * {@code render} methods and TESR custom methods all use it). */
    static ModelBase partOwner(ModelRenderer part) {
        return ((ModelRendererAccessor) part).rvBaseModel();
    }

    /** A texture handle Rust loads itself from the asset roots (tag 28), once per location. */
    static int resourceTexture(ResourceLocation texture) {
        // Asked per entity per frame (shadows): build and validate each location's path once.
        String path = RESOURCE_PATHS.get(texture);
        if (path == null) {
            path = "assets/" + texture.getNamespace() + "/" + texture.getPath();
            if (!validResourcePath(path)) {
                throw new IllegalArgumentException("Invalid model texture resource");
            }
            RESOURCE_PATHS.put(texture, path);
        }
        return EntityTextures.file(path);
    }

    private static final Map<ResourceLocation, String> RESOURCE_PATHS = new java.util.HashMap<>();

    /** Nodes the model call never drew stay hidden in {@code body} — the
     * wire-layout array {@link #newBody} produced and {@link #writeNode} filled.
     * Returns whether the pose record was written — a skipped write (no
     * recording) must keep the GL body instead of cancelling it. */
    public static boolean matrixPose(ModelBase owner, Binding binding, int entity, double x, double y, double z,
            float[] root, Material material, int[] body) {
        if (feed == null || !EntityCapture.recording()) {
            return false;
        }
        Registered registered = MODELS.get(owner);
        if (registered == null || registered.id() != binding.model() || body == null
                || body.length < BODY_MATERIAL_INTS
                || (body.length - BODY_MATERIAL_INTS) % NODE_INTS != 0
                || (body.length - BODY_MATERIAL_INTS) / NODE_INTS != registered.nodes().size()) {
            throw new IllegalArgumentException("Model must be registered before submitting a pose");
        }
        if (JavaEntities.active()) {
            JavaEntities.captureFor(material.texture());
            JavaEntities.pose(binding.model(), registered.nodes(), x, y, z, root, material, body);
        }
        writePose(feed, binding.model(), entity, x, y, z, root, material, body, body.length);
        return true;
    }

    /** Poses keyed by flat model id rather than a registered ModelBase —
     * item models validate by construction at registration. Returns whether
     * the record was written. */
    static boolean flatPose(int model, int entity, double x, double y, double z,
            float[] root, Material material, List<Transform> parts) {
        if (feed == null || !EntityCapture.recording()) {
            return false;
        }
        if (JavaEntities.active()) {
            JavaEntities.captureFor(material.texture());
            JavaEntities.flatPose(model, entity, x, y, z, root, material, parts);
        }
        int length = body(material, parts);
        writePose(feed, model, entity, x, y, z, root, material, BODY_SCRATCH, length);
        return true;
    }

    /** A frame-scoped pose outside the entity pass. First-person hands use this:
     * they render after {@code endEntityPass} but before frame end, and their
     * stable entity/model keys let unchanged hands use the pose cache. */
    static boolean framePose(int model, int entity, double x, double y, double z,
            float[] root, Material material, List<Transform> parts) {
        if (feed == null || !EntityCapture.frameOpen()) {
            return false;
        }
        if (JavaEntities.active()) {
            JavaEntities.captureFor(material.texture());
            JavaEntities.framePose(model, entity, root, material, parts);
        }
        int length = body(material, parts);
        writePose(feed, model, entity, x, y, z, root, material, BODY_SCRATCH, length);
        return true;
    }

    /** Replacement node transforms whose material block is reused from a cached body. */
    private static void writeMatrixPoseSharedMaterial(FeedBuffer target, int baseBodyId, int bodyId, int model, int entity,
            double x, double y, double z, float[] root, int[] body, int length) {
        int nodes = (length - BODY_MATERIAL_INTS) / NODE_INTS;
        finite(root, 16);
        if (baseBodyId <= 0 || bodyId <= 0 || model <= 0 || nodes <= 0 || nodes > MAX_PARTS
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || root[3] != 0 || root[7] != 0 || root[11] != 0 || root[15] != 1) {
            throw new IllegalArgumentException("Invalid shared-material matrix model pose");
        }
        target.begin(FeedBuffer.TAG_MATRIX_MODEL_POSE_SHARED_MATERIAL, 112L + 40L * nodes)
                .putInt(baseBodyId).putInt(bodyId).putInt(model).putInt(entity)
                .putLong(Double.doubleToRawLongBits(x)).putLong(Double.doubleToRawLongBits(y))
                .putLong(Double.doubleToRawLongBits(z));
        floats(target, root);
        target.putInt(nodes);
        target.putInts(body, BODY_MATERIAL_INTS, nodes * NODE_INTS);
    }

    /** Sparse node-edit mask using the same exact/epsilon rule as {@link #similar}. */
    private static int nodeDeltaMask(int[] sentBody, int[] body, int length, int node) {
        int at = BODY_MATERIAL_INTS + node * NODE_INTS;
        int mask = 0;
        for (int field = 0; field < NODE_INTS - 1; field++) {
            int i = at + field;
            if (sentBody[i] != body[i]
                    && !(Math.abs(Float.intBitsToFloat(sentBody[i]) - Float.intBitsToFloat(body[i])) <= POSE_EPSILON)) {
                mask |= 1 << field;
            }
        }
        int visible = at + NODE_INTS - 1;
        if (sentBody[visible] != body[visible]) {
            mask |= 1 << (NODE_INTS - 1);
        }
        return mask;
    }

    /** Fills {@link #DELTA_MASKS}; returns entry count in the low half-word and
     * changed-word count in the high half-word. */
    private static int nodeDeltaShape(int[] sentBody, int[] body, int length, int nodes) {
        int entries = 0;
        int words = 0;
        for (int node = 0; node < nodes; node++) {
            int mask = nodeDeltaMask(sentBody, body, length, node);
            DELTA_MASKS[node] = mask;
            if (mask != 0) {
                entries++;
                words += Integer.bitCount(mask);
            }
        }
        return entries | words << 16;
    }

    private static void writeNodeDeltaEntries(FeedBuffer target, int[] sentBody, int[] body, int nodes) {
        for (int node = 0; node < nodes; node++) {
            int mask = DELTA_MASKS[node];
            if (mask == 0) {
                continue;
            }
            target.putInt(node << 16 | mask);
            int at = BODY_MATERIAL_INTS + node * NODE_INTS;
            for (int field = 0; field < NODE_INTS; field++) {
                if ((mask & (1 << field)) != 0) {
                    int value = body[at + field];
                    target.putInt(value);
                    sentBody[at + field] = value;
                }
            }
        }
    }

    /** Sparse replacement node edits whose material, position and root are reused from a cached body. */
    private static void writeMatrixPoseNodeDelta(FeedBuffer target, int baseBodyId, int bodyId, int model, int entity,
            int[] sentBody, int[] body, int length, int shape) {
        int nodes = (length - BODY_MATERIAL_INTS) / NODE_INTS;
        if (baseBodyId <= 0 || bodyId <= 0 || model <= 0 || sentBody.length != length || nodes <= 0 || nodes > MAX_PARTS) {
            throw new IllegalArgumentException("Invalid node-delta matrix model pose");
        }
        int entries = shape & 0xFFFF;
        int words = shape >>> 16;
        if (entries == 0) {
            throw new IllegalArgumentException("Empty node-delta matrix model pose");
        }
        target.begin(FeedBuffer.TAG_MATRIX_MODEL_POSE_NODE_DELTA, 24L + 4L * entries + 4L * words)
                .putInt(baseBodyId).putInt(bodyId).putInt(model).putInt(entity).putInt(entries);
        writeNodeDeltaEntries(target, sentBody, body, nodes);
    }

    /** Sparse replacement node edits plus sparse placement; only material is reused. */
    private static void writeMatrixPoseMovedNodeDelta(FeedBuffer target, int baseBodyId, int bodyId, int model, int entity,
            double x, double y, double z, float[] root, Sent sent, int[] body, int length, int shape) {
        int nodes = (length - BODY_MATERIAL_INTS) / NODE_INTS;
        finite(root, 16);
        if (baseBodyId <= 0 || bodyId <= 0 || model <= 0 || sent.body.length != length || nodes <= 0 || nodes > MAX_PARTS
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || root[3] != 0 || root[7] != 0 || root[11] != 0 || root[15] != 1) {
            throw new IllegalArgumentException("Invalid moved node-delta matrix model pose");
        }
        int entries = shape & 0xFFFF;
        int words = shape >>> 16;
        int placementMask = placementMask(sent, x, y, z, root);
        if (entries == 0 || placementMask == 0) {
            throw new IllegalArgumentException("Empty moved node-delta matrix model pose");
        }
        target.begin(FeedBuffer.TAG_MATRIX_MODEL_POSE_MOVED_NODE_DELTA,
                28L + placementBytes(placementMask) + 4L * entries + 4L * words)
                .putInt(baseBodyId).putInt(bodyId).putInt(model).putInt(entity).putInt(placementMask);
        writePlacementWords(target, placementMask, x, y, z, root);
        target.putInt(entries);
        writeNodeDeltaEntries(target, sent.body, body, nodes);
    }

    /** Replacement material whose node transforms are reused from a cached body. */
    private static void writeMatrixPoseSharedParts(FeedBuffer target, int baseBodyId, int bodyId, int model, int entity,
            double x, double y, double z, float[] root, int[] body) {
        finite(root, 16);
        if (baseBodyId <= 0 || bodyId <= 0 || model <= 0 || body.length < BODY_MATERIAL_INTS
                || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || root[3] != 0 || root[7] != 0 || root[11] != 0 || root[15] != 1) {
            throw new IllegalArgumentException("Invalid shared-parts matrix model pose");
        }
        target.begin(FeedBuffer.TAG_MATRIX_MODEL_POSE_SHARED_PARTS, 284)
                .putInt(baseBodyId).putInt(bodyId).putInt(model).putInt(entity)
                .putLong(Double.doubleToRawLongBits(x)).putLong(Double.doubleToRawLongBits(y))
                .putLong(Double.doubleToRawLongBits(z));
        floats(target, root);
        target.putInts(body, 0, BODY_MATERIAL_INTS);
    }

    private static void writeMatrixPose(FeedBuffer target, int bodyId, int model, int entity, double x, double y, double z,
            float[] root, int[] body, int length) {
        int nodes = (length - BODY_MATERIAL_INTS) / NODE_INTS;
        finite(root, 16);
        if (bodyId <= 0 || model <= 0 || nodes <= 0 || nodes > MAX_PARTS || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || root[3] != 0 || root[7] != 0 || root[11] != 0 || root[15] != 1) {
            throw new IllegalArgumentException("Invalid matrix model pose");
        }
        target.begin(FeedBuffer.TAG_MATRIX_MODEL_POSE, 284L + 40L * nodes).putInt(model).putInt(entity).putInt(bodyId)
                .putLong(Double.doubleToRawLongBits(x)).putLong(Double.doubleToRawLongBits(y))
                .putLong(Double.doubleToRawLongBits(z));
        floats(target, root);
        target.putInts(body, 0, BODY_MATERIAL_INTS);
        target.putInt(nodes);
        target.putInts(body, BODY_MATERIAL_INTS, nodes * NODE_INTS);
    }

    static void writeMatrixPose(FeedBuffer target, int bodyId, int model, int entity, double x, double y, double z,
            float[] root, Material material, List<Transform> parts) {
        writeMatrixPose(target, bodyId, model, entity, x, y, z, root, BODY_SCRATCH, body(material, parts));
    }

    static List<Node> snapshot(ModelRenderer[] roots, Function<ModelBox, TexturedQuad[]> boxes, Predicate<TexturedQuad> inverted) {
        List<Node> nodes = new ArrayList<>();
        Map<ModelRenderer, Boolean> path = new IdentityHashMap<>();
        int[] quads = {0};
        for (ModelRenderer root : roots) {
            snapshot(root, -1, 0, nodes, path, quads, boxes, inverted);
        }
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException("Empty model");
        }
        return List.copyOf(nodes);
    }

    private static void snapshot(ModelRenderer part, int parent, int depth, List<Node> nodes,
            Map<ModelRenderer, Boolean> path, int[] count, Function<ModelBox, TexturedQuad[]> boxes, Predicate<TexturedQuad> inverted) {
        if (part == null || part.getClass() != ModelRenderer.class || nodes.size() >= MAX_PARTS || depth > 128 || path.put(part, true) != null) {
            throw new IllegalArgumentException("Unsupported, cyclic, or excessive model hierarchy");
        }
        List<float[]> faces = new ArrayList<>();
        for (ModelBox box : part.cubeList) {
            if (box.getClass() != ModelBox.class) {
                throw new IllegalArgumentException("Custom ModelBox render method");
            }
            for (TexturedQuad quad : boxes.apply(box)) {
                if (++count[0] > MAX_QUADS || quad.getClass() != TexturedQuad.class || quad.vertexPositions.length != 4) {
                    throw new IllegalArgumentException("Unsupported or excessive model geometry");
                }
                Vec3d a = quad.vertexPositions[0].vector3D;
                Vec3d b = quad.vertexPositions[1].vector3D;
                Vec3d c = quad.vertexPositions[2].vector3D;
                Vec3d normal = c.subtract(b).crossProduct(a.subtract(b)).normalize();
                if (inverted.test(quad)) {
                    normal = normal.scale(-1);
                }
                float[] vertices = new float[32];
                for (int i = 0; i < 4; i++) {
                    var vertex = quad.vertexPositions[i];
                    int at = i * 8;
                    vertices[at] = (float) (vertex.vector3D.x * MODEL_SCALE);
                    vertices[at + 1] = (float) (vertex.vector3D.y * MODEL_SCALE);
                    vertices[at + 2] = (float) (vertex.vector3D.z * MODEL_SCALE);
                    vertices[at + 3] = vertex.texturePositionX;
                    vertices[at + 4] = vertex.texturePositionY;
                    vertices[at + 5] = (float) normal.x;
                    vertices[at + 6] = (float) normal.y;
                    vertices[at + 7] = (float) normal.z;
                }
                faces.add(finite(vertices, 32));
            }
        }
        int index = nodes.size();
        nodes.add(new Node(part, parent, Transform.snapshot(part), List.copyOf(faces)));
        if (part.childModels != null) {
            for (ModelRenderer child : part.childModels) {
                snapshot(child, index, depth + 1, nodes, path, count, boxes, inverted);
            }
        }
        path.remove(part);
    }

    static void writeDefinition(FeedBuffer target, int id, List<Node> nodes) {
        int[] meshes = new int[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            if (!nodes.get(i).quads().isEmpty()) {
                meshes[i] = EntityCapture.reserveMesh();
                writeMesh(target, meshes[i], nodes.get(i).quads());
            }
        }
        target.begin(FeedBuffer.TAG_ENTITY_MODEL, 12L + nodes.size() * 48L).putInt(id).putInt(nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            target.putInt(meshes[i]).putInt(nodes.get(i).parent());
            nodes.get(i).bind().write(target);
        }
    }

    /** One mesh's quads in the shared vertex layout — position3, uv2,
     * normal3 at stride 32, mode 7 (quads). */
    static void writeMesh(FeedBuffer target, int mesh, List<float[]> quads) {
        int[] elements = {0, 0, 3, 0, 3, 0, 2, 12, 1, 0, 3, 20};
        target.begin(FeedBuffer.TAG_GL_LIST_RESET, 8).putInt(mesh);
        for (float[] quad : quads) {
            target.begin(FeedBuffer.TAG_GL_LIST, 204).putInt(mesh).putInt(7).putInt(4).putInt(32).putInt(3)
                    .putInts(elements, elements.length).putInt(128);
            floats(target, quad);
        }
    }

    /** A flat multi-node definition — nodes with no parents and identity
     * binds, each a single mesh. Item models use one node per tint group. */
    static void writeFlatDefinition(FeedBuffer target, int id, int[] meshes) {
        target.begin(FeedBuffer.TAG_ENTITY_MODEL, 12L + meshes.length * 48L).putInt(id).putInt(meshes.length);
        Transform identity = Transform.identity();
        for (int mesh : meshes) {
            target.putInt(mesh).putInt(-1);
            identity.write(target);
        }
    }

    private static boolean validResourcePath(String path) {
        if (!path.startsWith("assets/") || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0 || path.indexOf('\0') >= 0) {
            return false;
        }
        for (String part : path.split("/", -1)) {
            if (part.isEmpty() || part.equals(".") || part.equals("..")) {
                return false;
            }
        }
        return true;
    }

    private static float[] finite(float[] values, int length) {
        if (values.length != length) {
            throw new IllegalArgumentException("Incorrect model value count");
        }
        for (float value : values) {
            if (!Float.isFinite(value)) {
                throw new IllegalArgumentException("Non-finite model value");
            }
        }
        return values;
    }

    private static void floats(FeedBuffer target, float[] values) {
        target.putFloats(values);
    }
}
