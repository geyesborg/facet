/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferMemoryBarrier2;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkComputePipelineCreateInfo;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkDescriptorBufferInfo;
import org.lwjgl.vulkan.VkDescriptorPoolCreateInfo;
import org.lwjgl.vulkan.VkDescriptorPoolSize;
import org.lwjgl.vulkan.VkDescriptorSetAllocateInfo;
import org.lwjgl.vulkan.VkDescriptorSetLayoutBinding;
import org.lwjgl.vulkan.VkDescriptorSetLayoutCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkWriteDescriptorSet;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.core.shader.GlVertexLayout;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.core.shader.PackVertexRepack;
import org.soutalab.facet.vulkan.PipelineCreateCensus;
import org.soutalab.facet.vulkan.SpirvShaders;
import org.soutalab.facet.vulkan.VulkanContext;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.lwjgl.vulkan.VK13.*;

/**
 * GPU compute vertex repacker for Lane 2 captured draws ({@code pack_vertex_repack.comp}).
 *
 * <p>Runs once per frame outside any render pass (at the head of {@link PackFrameExecutor#executeFrame}
 * right after the capture session is bound). All eligible Lane 2 draws (default: expanded vertex
 * count &gt;= {@value #DEFAULT_MIN_EXPANDED_VERTICES} and attribute count &lt;= {@value #MAX_ATTRIBUTES})
 * have their raw captured bytes copied once into a per-slot host-visible SSBO (with intra-frame
 * byte-exact deduplication so duplicate submissions such as vanilla fancy clouds' two passes
 * share one upload and one compute dispatch). Spans whose captured bytes repeat unchanged on the
 * next use of the same slot are reused cross-frame from the retained output region (byte-exact
 * key verification, append-after-retained layout, half-capacity refresh bound; see
 * {@link CrossFrameCache}), skipping both the re-upload and the re-dispatch, then a single compute pipeline expands and converts
 * every vertex in parallel into a {@code DEVICE_LOCAL} output vertex buffer followed by a single
 * {@code COMPUTE_SHADER -> VERTEX_ATTRIBUTE_INPUT} barrier.
 *
 * <p>Bit-equivalence with {@link PackVertexRepack} is preserved across all 12 {@link GlVertexLayout}
 * formats, all 6 triangle-expandable draw modes, and all 10 Iris/GL semantics (including quad
 * {@code mc_midTexCoord} centroids, Gram-Schmidt {@code at_tangent} with fallback, and bit-exact
 * integer {@code mc_Entity}). Small draws or unsupported configurations fall back transparently
 * to CPU {@link PackVertexRepack#repackExpandedInto}.
 */
final class PackGpuVertexRepack implements AutoCloseable {

    static final int MAX_ATTRIBUTES = 12;
    static final int JOB_STRIDE_BYTES = 160;
    static final int BATCH_MODE_BIT = 0x80000000;
    /** Safe Vulkan 1.0 min maxComputeWorkGroupCount[0] (65535) * 64 threads/group. */
    private static final long MAX_SINGLE_DISPATCH_VERTICES = 65535L * 64L;
    private static final VarHandle LONG_LE =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);
    /** Native-order twin for span equality: {@code memGetLong} reads native order, so the heap
     * side must too for word equality to be byte equality by construction on any platform. */
    private static final VarHandle LONG_NATIVE =
            MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.nativeOrder());
    static final int DEFAULT_MIN_EXPANDED_VERTICES = 64;
    /** Opt-in growth and descriptor-update trace switch for tail spike correlation (q-0417 / q-0482). */
    public static final String GROWTH_LOG_PROPERTY = "facet.debug.packRepackGrowthLog";
    private static final int MAX_RECENT_GROWTH_EVENTS = 256;
    private static final long INITIAL_RAW_BYTES = 4L * 1024L * 1024L;
    private static final long INITIAL_OUT_BYTES = 16L * 1024L * 1024L;
    private static final int INITIAL_MAX_JOBS = 256;

    // Semantic ordinals matching pack_vertex_repack.comp
    static final int SEM_POSITION     = 0;
    static final int SEM_COLOR        = 1;
    static final int SEM_TEXCOORD     = 2;
    static final int SEM_LIGHTMAP     = 3;
    static final int SEM_NORMAL       = 4;
    static final int SEM_MID_TEXCOORD = 5;
    static final int SEM_ENTITY_ID    = 6;
    static final int SEM_ENTITY_INFO  = 7;
    static final int SEM_TANGENT      = 8;
    static final int SEM_UNKNOWN      = 9;

    static final int SCALAR_FLOAT = 0;
    static final int SCALAR_UINT  = 1;
    static final int SCALAR_SINT  = 2;

    record PreparedDraw(long buffer, long offset, int expandedVertexCount) {
    }

    /** Recorded slot buffer capacity growth event for tail-spike correlation. */
    record GrowthEvent(long frameId, long frameSerial, int slot, String kind,
                       long oldBytes, long newBytes, long needBytes, long allocNanos) {
    }

    /**
     * Dedup lookup key. A plain class (not a record) so the per-draw lookup can
     * run through one reusable probe instance ({@link #set} + lookups only);
     * only a genuine miss materializes a fresh key for retention in the pending
     * table, following the {@code PackRepackCache} probe-key precedent. Keys
     * that sit in a map are never mutated after insertion - the probe is a
     * separate instance that is never inserted.
     */
    static final class DedupKey {
        private int fastHash;
        private int byteLength;
        private int formatId;
        private int drawMode;
        private int entityId;
        private int blockEntityId;
        private int attrHash;
        private List<PackVertexRepack.Attribute> attributes;
        private float[] constColor;
        private float[] constTex;
        private float[] constLightmap;
        private byte[] bytes;
        /**
         * The native span form of the vertex bytes (zero-copy read migration,
         * audit Step 4 finding 4): a ring-backed input's key carries the
         * capture ring's address instead of a heap copy. {@code bytes} is null
         * exactly for span keys; equality compares through the span, and
         * {@link #copyForRetention()} materializes the bytes before the key
         * may outlive the frame (the ring is reset and may realloc).
         */
        private long spanAddress;
        private boolean owned;

        /** Probe-only constructor; every field is filled by {@link #set} before use. */
        private DedupKey() {
        }

        DedupKey(int fastHash, int byteLength, int formatId, int drawMode,
                 int entityId, int blockEntityId, int attrHash,
                 List<PackVertexRepack.Attribute> attributes,
                 float[] constColor, float[] constTex, float[] constLightmap,
                 byte[] bytes, boolean owned) {
            set(fastHash, byteLength, formatId, drawMode, entityId, blockEntityId, attrHash,
                    attributes, constColor, constTex, constLightmap, bytes);
            this.owned = owned;
        }

        DedupKey(int fastHash, int byteLength, int formatId, int drawMode,
                 int entityId, int blockEntityId, int attrHash,
                 List<PackVertexRepack.Attribute> attributes,
                 float[] constColor, float[] constTex, float[] constLightmap,
                 byte[] bytes) {
            this(fastHash, byteLength, formatId, drawMode, entityId, blockEntityId, attrHash,
                    attributes, constColor, constTex, constLightmap, bytes, false);
        }

        /** Refills this instance as a lookup probe; the referenced arrays are borrowed, never retained. */
        void set(int fastHash, int byteLength, int formatId, int drawMode,
                 int entityId, int blockEntityId, int attrHash,
                 List<PackVertexRepack.Attribute> attributes,
                 float[] constColor, float[] constTex, float[] constLightmap,
                 byte[] bytes) {
            this.fastHash = fastHash;
            this.byteLength = byteLength;
            this.formatId = formatId;
            this.drawMode = drawMode;
            this.entityId = entityId;
            this.blockEntityId = blockEntityId;
            this.attrHash = attrHash;
            this.attributes = attributes;
            this.constColor = constColor;
            this.constTex = constTex;
            this.constLightmap = constLightmap;
            this.bytes = bytes;
            this.spanAddress = 0L;
            this.owned = false;
        }

        /** Refills this instance as a lookup probe over a native span; the span is borrowed, never retained. */
        void setSpan(int fastHash, int byteLength, int formatId, int drawMode,
                     int entityId, int blockEntityId, int attrHash,
                     List<PackVertexRepack.Attribute> attributes,
                     float[] constColor, float[] constTex, float[] constLightmap,
                     long spanAddress) {
            set(fastHash, byteLength, formatId, drawMode, entityId, blockEntityId, attrHash,
                    attributes, constColor, constTex, constLightmap, null);
            this.spanAddress = spanAddress;
        }

        /**
         * Drops borrowed capture references on a frame-local key shell before the
         * shell is reused; the key must never have been inserted into a retained map.
         */
        void clearBorrowed() {
            fastHash = 0;
            byteLength = 0;
            formatId = 0;
            drawMode = 0;
            entityId = 0;
            blockEntityId = 0;
            attrHash = 0;
            attributes = null;
            constColor = null;
            constTex = null;
            constLightmap = null;
            bytes = null;
            spanAddress = 0L;
            owned = false;
        }

        /** A fresh span-backed key for the pending table (the miss form of {@link #setSpan}). */
        static DedupKey spanKey(int fastHash, int byteLength, int formatId, int drawMode,
                                int entityId, int blockEntityId, int attrHash,
                                List<PackVertexRepack.Attribute> attributes,
                                float[] constColor, float[] constTex, float[] constLightmap,
                                long spanAddress) {
            DedupKey key = new DedupKey();
            key.setSpan(fastHash, byteLength, formatId, drawMode, entityId, blockEntityId, attrHash,
                    attributes, constColor, constTex, constLightmap, spanAddress);
            return key;
        }

        int fastHash() { return fastHash; }
        int byteLength() { return byteLength; }
        int formatId() { return formatId; }
        int drawMode() { return drawMode; }
        int entityId() { return entityId; }
        int blockEntityId() { return blockEntityId; }
        int attrHash() { return attrHash; }
        List<PackVertexRepack.Attribute> attributes() { return attributes; }
        float[] constColor() { return constColor; }
        float[] constTex() { return constTex; }
        float[] constLightmap() { return constLightmap; }
        byte[] bytes() { return bytes; }
        boolean owned() { return owned; }

        @Override
        public int hashCode() {
            return fastHash;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof DedupKey other)) return false;
            return fastHash == other.fastHash
                    && byteLength == other.byteLength
                    && formatId == other.formatId
                    && drawMode == other.drawMode
                    && entityId == other.entityId
                    && blockEntityId == other.blockEntityId
                    && attrHash == other.attrHash
                    && floatArrayEquals(constColor, other.constColor)
                    && floatArrayEquals(constTex, other.constTex)
                    && floatArrayEquals(constLightmap, other.constLightmap)
                    && attributes.equals(other.attributes)
                    && bytesEqual(other);
        }

        /**
         * The byte-exact half of equality across both representations: two heap
         * keys compare as arrays; anything involving a span compares through
         * the backing store, so a ring-backed key and a heap key over identical
         * bytes are equal (the cross-frame probe reads retained heap keys
         * while the new frame's inputs may be span-backed, and the reverse).
         * {@link #equals} has already matched {@code byteLength} by the time
         * this runs, and a zero length needs no memory read at all.
         */
        private boolean bytesEqual(DedupKey other) {
            if (this.bytes != null && other.bytes != null) {
                return Arrays.equals(this.bytes, other.bytes);
            }
            if (this.byteLength == 0) {
                return true;
            }
            // Compare through the backing store instead of materializing
            // MemorySegments: the span form used to allocate a fresh auto
            // arena (plus two segment views) on every equality check
            // involving a span-backed key, and equality runs per captured
            // draw per frame on the dedup path. Whole words first (both
            // sides read native order, so word equality is byte equality),
            // then the sub-word tail byte by byte: a hit scans the whole
            // payload, and these draws are at least 64 expanded vertices,
            // so the per-byte form paid one memGetByte per payload byte on
            // every cross-frame probe hit.
            if (!hasByteBacking() || !other.hasByteBacking()) {
                return false;
            }
            int wordEnd = this.byteLength & ~7;
            for (int i = 0; i < wordEnd; i += 8) {
                if (this.wordAt(i) != other.wordAt(i)) {
                    return false;
                }
            }
            for (int i = wordEnd; i < this.byteLength; i++) {
                if (this.byteAt(i) != other.byteAt(i)) {
                    return false;
                }
            }
            return true;
        }

        /** Whether this key's bytes can be read (heap array or live span). */
        private boolean hasByteBacking() {
            return this.bytes != null || this.spanAddress != 0L;
        }

        /** Byte {@code i} of this key's vertex bytes, whichever store backs them. */
        private byte byteAt(int i) {
            return this.bytes != null
                    ? this.bytes[i]
                    : MemoryUtil.memGetByte(this.spanAddress + i);
        }

        /**
         * The eight bytes at {@code i} as one native-order word, whichever store backs
         * them; the caller keeps {@code i + 8} within {@code byteLength}. The span read
         * is unaligned (a capture ring entry starts at any offset) - the stride-stepped
         * {@code memGetLong} shape the capture path already uses per vertex - and the
         * contract test pins an unaligned span address.
         */
        private long wordAt(int i) {
            return this.bytes != null
                    ? (long) LONG_NATIVE.get(this.bytes, i)
                    : MemoryUtil.memGetLong(this.spanAddress + i);
        }

        /**
         * Deep copy for cross-frame retention: the capture arrays belong to the sealed
         * session and may be recycled after the frame, so a retained key must own its
         * bytes, constant arrays and attribute list (same rule as
         * {@code PackRepackCache.CacheKey.copyForPersistence}). Keys already marked
         * {@code owned} are returned as-is without re-cloning.
         */
        DedupKey copyForRetention() {
            if (owned) {
                return this;
            }
            DedupKey copy = new DedupKey();
            copy.copyRetainedFrom(this);
            return copy;
        }

        /**
         * Refills this owned key shell with a deep copy of {@code source}. The
         * caller must guarantee no live reference to this shell survives (a
         * recycled, never-exposed retained key): any owned arrays are reused
         * when their lengths fit, otherwise fresh copies are made. Retained
         * bytes never alias the frame buffers.
         */
        void copyRetainedFrom(DedupKey source) {
            this.fastHash = source.fastHash;
            this.byteLength = source.byteLength;
            this.formatId = source.formatId;
            this.drawMode = source.drawMode;
            this.entityId = source.entityId;
            this.blockEntityId = source.blockEntityId;
            this.attrHash = source.attrHash;
            this.attributes = List.copyOf(source.attributes);
            this.constColor = copyFloats(source.constColor, this.constColor);
            this.constTex = copyFloats(source.constTex, this.constTex);
            this.constLightmap = copyFloats(source.constLightmap, this.constLightmap);
            byte[] target = this.bytes;
            if (source.bytes != null) {
                if (target != null && target.length == source.bytes.length) {
                    System.arraycopy(source.bytes, 0, target, 0, source.bytes.length);
                } else {
                    target = source.bytes.clone();
                }
            } else {
                if (target == null || target.length != source.byteLength) {
                    target = new byte[source.byteLength];
                }
                if (source.byteLength > 0) {
                    if (source.spanAddress != 0L) {
                        org.lwjgl.system.MemoryUtil
                                .memByteBuffer(source.spanAddress, source.byteLength)
                                .get(target);
                    } else {
                        Arrays.fill(target, (byte) 0);
                    }
                }
            }
            this.bytes = target;
            this.spanAddress = 0L;
            this.owned = true;
        }

        private static float[] copyFloats(float[] source, float[] reuse) {
            if (source == null) {
                return null;
            }
            if (reuse != null && reuse.length == source.length) {
                System.arraycopy(source, 0, reuse, 0, source.length);
                return reuse;
            }
            return source.clone();
        }
    }

    /**
     * Cross-frame reuse state for one slot's output buffer (q-facet-v040-0447).
     *
     * <p>Retains the previous generation's {@link PreparedDraw} spans in the same slot
     * buffer. A slot is only reused after {@code framesInFlight} other frames, so the
     * retained spans have already passed the frame fence (retirement delay) when they
     * are read again. New jobs of the next generation are appended strictly after
     * {@link #retainedHighWater()} so retained spans are never overwritten while they
     * can still be handed out. Retention is dropped (one full re-dispatch refresh
     * frame) when the output buffer is reallocated, when the retained region would
     * exceed half the buffer capacity, or when a generation ends beyond half the
     * capacity; this bounds the retained region and prevents append-only growth.
     * Equality stays byte-exact through {@link DedupKey#equals}, so a hash collision
     * can never alias stale geometry.
     */
    static final class CrossFrameCache {
        /**
         * A retained key/draw pair. Entries move between the ping-pong tables
         * without allocation; {@code exposed} pins entries that escaped through
         * {@link #lookupEntry} so their keys are never mutated, while
         * {@code claimed} marks entries the current generation carries over.
         */
        static final class RetainedEntry {
            private DedupKey ownedKey;
            private PreparedDraw draw;
            private boolean exposed;
            private boolean claimed;
            private RetainedEntry nextRecyclable;

            RetainedEntry(DedupKey ownedKey, PreparedDraw draw) {
                this.ownedKey = ownedKey;
                this.draw = draw;
            }

            DedupKey ownedKey() { return ownedKey; }
            PreparedDraw draw() { return draw; }
        }

        /**
         * Open-addressed retained table whose capacity survives {@link #clear()}.
         * Do not remove entries individually: fastutil halves the table from
         * {@code removeEntry} once the size drops below a quarter of maxFill.
         */
        static final class RetainedMap extends Object2ObjectOpenHashMap<DedupKey, RetainedEntry> {
            RetainedMap() {
                super(64);
            }

            int tableCapacity() {
                // fastutil's n is the open-addressed table length and survives
                // clear(). Do not read the inherited generic K[] key field: javac
                // inserts a checkcast to DedupKey[] for its specialized type, but
                // the backing array is Object[].
                return n;
            }
        }

        private RetainedMap retained = new RetainedMap();
        private RetainedMap staging = new RetainedMap();
        private final List<DedupKey> missKeys = new ArrayList<>();
        private final List<PreparedDraw> missDraws = new ArrayList<>();
        private long retainedBuffer;
        private long retainedHighWater;
        private long retentionClones;

        /** Start offset for new writes this generation; 0 when retention is unusable. */
        long beginOffset(long bufferHandle, long capacityBytes) {
            if (retained.isEmpty() || bufferHandle != retainedBuffer
                    || retainedHighWater > capacityBytes / 2L) {
                invalidate();
                return 0L;
            }
            return retainedHighWater;
        }

        RetainedEntry lookupEntry(DedupKey key, long bufferHandle) {
            RetainedEntry entry = find(key, bufferHandle);
            if (entry != null) {
                entry.exposed = true;
            }
            return entry;
        }

        PreparedDraw lookup(DedupKey key, long bufferHandle) {
            RetainedEntry entry = find(key, bufferHandle);
            return entry != null ? entry.draw : null;
        }

        private RetainedEntry find(DedupKey key, long bufferHandle) {
            if (bufferHandle != retainedBuffer) {
                return null;
            }
            return retained.get(key);
        }

        /** Replaces the retained generation with this frame's deduplicated spans. */
        void commitGeneration(Map<DedupKey, PreparedDraw> frameEntries,
                              long endOffset, long bufferHandle, long capacityBytes) {
            if (frameEntries.isEmpty() || endOffset > capacityBytes / 2L) {
                invalidate();
                return;
            }
            if (bufferHandle == retainedBuffer && endOffset == retainedHighWater
                    && frameEntries.size() == retained.size()) {
                boolean unchanged = true;
                for (Map.Entry<DedupKey, PreparedDraw> e : frameEntries.entrySet()) {
                    RetainedEntry existing = retained.get(e.getKey());
                    if (existing == null || !existing.draw().equals(e.getValue())) {
                        unchanged = false;
                        break;
                    }
                }
                if (unchanged) {
                    return;
                }
            }

            boolean sameBuffer = bufferHandle == retainedBuffer;
            if (sameBuffer && !retained.isEmpty()) {
                for (Map.Entry<DedupKey, PreparedDraw> e : frameEntries.entrySet()) {
                    if (e.getValue().buffer() != bufferHandle) {
                        continue;
                    }
                    RetainedEntry existing = retained.get(e.getKey());
                    if (existing != null) {
                        existing.claimed = true;
                    }
                }
            }

            // Collect never-exposed entries the current generation does not claim so
            // their shells can be refilled. They are not removed here: fastutil's
            // open map shrinks on removal (rehash down to minN), while clear()
            // keeps the table length. The old table is cleared once every lookup
            // against it is done, before any recycled shell's key is mutated.
            RetainedEntry freeHead = null;
            if (!retained.isEmpty()) {
                ObjectIterator<Object2ObjectMap.Entry<DedupKey, RetainedEntry>> it =
                        retained.object2ObjectEntrySet().fastIterator();
                while (it.hasNext()) {
                    RetainedEntry entry = it.next().getValue();
                    if (!entry.exposed && !entry.claimed) {
                        entry.nextRecyclable = freeHead;
                        freeHead = entry;
                    }
                }
            }

            staging.clear();
            missKeys.clear();
            missDraws.clear();
            for (Map.Entry<DedupKey, PreparedDraw> e : frameEntries.entrySet()) {
                PreparedDraw draw = e.getValue();
                if (draw.buffer() != bufferHandle) {
                    continue;
                }
                DedupKey rawKey = e.getKey();
                RetainedEntry existing = sameBuffer ? retained.get(rawKey) : null;
                if (existing == null) {
                    // Defer misses until the old table is cleared, so a recycled
                    // shell key is no longer referenced by the retained table.
                    missKeys.add(rawKey);
                    missDraws.add(draw);
                    continue;
                }
                DedupKey resolvedKey = rawKey.owned() ? rawKey : existing.ownedKey;
                boolean keySame = resolvedKey == existing.ownedKey;
                RetainedEntry target;
                if (keySame && existing.draw == draw) {
                    target = existing;
                } else if (!existing.exposed && keySame) {
                    existing.draw = draw;
                    target = existing;
                } else if (!existing.exposed) {
                    existing.ownedKey = resolvedKey;
                    existing.draw = draw;
                    target = existing;
                } else {
                    target = new RetainedEntry(resolvedKey, draw);
                }
                target.ownedKey = resolvedKey;
                target.draw = draw;
                target.exposed = existing.exposed || rawKey.owned();
                target.claimed = false;
                target.nextRecyclable = null;
                staging.put(resolvedKey, target);
            }
            // Every lookup into the old generation is done; clearing in place keeps
            // the ping-pong table length so the next generation reuses the capacity.
            retained.clear();
            for (int i = 0; i < missKeys.size(); i++) {
                DedupKey rawKey = missKeys.get(i);
                PreparedDraw draw = missDraws.get(i);
                if (rawKey.owned()) {
                    RetainedEntry target;
                    if (freeHead != null) {
                        target = freeHead;
                        freeHead = target.nextRecyclable;
                        target.nextRecyclable = null;
                        target.ownedKey = rawKey;
                        target.draw = draw;
                        target.claimed = false;
                    } else {
                        target = new RetainedEntry(rawKey, draw);
                    }
                    // A caller-supplied owned key may still be referenced outside.
                    target.exposed = true;
                    staging.put(rawKey, target);
                    continue;
                }
                DedupKey ownedKey;
                RetainedEntry target;
                if (freeHead != null) {
                    target = freeHead;
                    freeHead = target.nextRecyclable;
                    target.nextRecyclable = null;
                    ownedKey = target.ownedKey;
                    ownedKey.copyRetainedFrom(rawKey);
                    target.ownedKey = ownedKey;
                    target.draw = draw;
                    target.exposed = false;
                    target.claimed = false;
                } else {
                    ownedKey = rawKey.copyForRetention();
                    target = new RetainedEntry(ownedKey, draw);
                    target.exposed = false;
                }
                retentionClones++;
                staging.put(ownedKey, target);
            }
            missKeys.clear();
            missDraws.clear();
            if (staging.isEmpty()) {
                invalidate();
                return;
            }
            RetainedMap previous = retained;
            retained = staging;
            staging = previous;
            staging.clear();
            retainedBuffer = bufferHandle;
            retainedHighWater = endOffset;
        }

        void invalidate() {
            retained.clear();
            staging.clear();
            retainedBuffer = 0L;
            retainedHighWater = 0L;
        }

        Object retainedMapForTest() {
            return retained;
        }

        int retainedTableCapacityForTest() {
            return retained.tableCapacity();
        }

        long retainedHighWater() {
            return retainedHighWater;
        }

        int retainedEntries() {
            return retained.size();
        }

        long retentionClones() {
            return retentionClones;
        }
    }

    record RetiredBuffer(PackGpuBuffer buffer, long retiredAtFrame) {
    }

    private static final class SlotResources {
        PackGpuBuffer rawBuffer;
        PackGpuBuffer jobBuffer;
        PackGpuBuffer outBuffer;
        long descriptorSet;
        boolean descriptorDirty = true;
        final CrossFrameCache crossFrame = new CrossFrameCache();
    }

    private final VulkanContext context;
    private final int framesInFlight;
    private final int minExpandedVertices;
    private final boolean hostVisibleOutput;
    private final boolean growthLogEnabled;
    private final boolean available;

    private long setLayout;
    private long pipelineLayout;
    private long pipeline;
    private long descriptorPool;
    private SlotResources[] slots;
    private final List<RetiredBuffer> retired = new ArrayList<>();
    private long frameSerial;

    // Per-frame lookup: (inputId -> PreparedDraw) for main & shadow program names.
    // Most inputs use one program name; key by (inputId, programName) via nested map or compound key.
    private final Long2ObjectOpenHashMap<PreparedDraw> preparedMain = new Long2ObjectOpenHashMap<>(64);
    private static final class PendingJob {
        long inputId;
        boolean shadow;
        // The draw's vertex bytes in whichever store the session holds them:
        // a native span (vertexAddress != 0, heapBytes == null) for a
        // ring-backed input, the payload's own array otherwise. The staging
        // copy reads through the matching form; nothing is copied to get here.
        long vertexAddress;
        byte[] heapBytes;
        int byteLength;
        int vertexCount;
        int formatId;
        int drawMode;
        int entityId;
        int blockEntityId;
        PackVertexRepack.DrawConstants constants;
        List<PackVertexRepack.Attribute> attrs;
        DedupKey key;
        int expanded;
        int outStrideBytes;
        long rawOffset;
        long outRelOffset;
        PreparedDraw prepared;

        void clear() {
            vertexAddress = 0L;
            heapBytes = null;
            constants = null;
            attrs = null;
            key = null;
            prepared = null;
        }
    }

    private static final class PendingDup {
        long inputId;
        boolean shadow;
        int jobIndex;
    }

    private final Long2ObjectOpenHashMap<PreparedDraw> preparedShadow = new Long2ObjectOpenHashMap<>(64);
    private final Map<DedupKey, PreparedDraw> frameDedup = new HashMap<>(64);
    /** Reusable lookup probe for {@link #classifyDraw}; never inserted into any table. */
    private final DedupKey dedupProbe = new DedupKey();
    private final Object2IntOpenHashMap<DedupKey> pendingByKey = new Object2IntOpenHashMap<>(64);
    {
        pendingByKey.defaultReturnValue(-1);
    }
    private final List<PendingJob> pendingPool = new ArrayList<>(64);
    private final List<PendingDup> pendingDupPool = new ArrayList<>(32);
    private final List<DedupKey> missKeyPool = new ArrayList<>(64);
    private int missKeysUsed;
    private final Map<List<PackVertexRepack.Attribute>, Integer> attrHashCache =
            new java.util.IdentityHashMap<>();
    private int pendingCount;
    private int pendingDupCount;
    private long pendingNeedRaw;
    private long pendingNeedOut;
    private final int[] jobExpandedCounts = new int[4096];

    // Telemetry
    private CrossFrameCache activeCrossFrame;
    private long crossFrameHitsThisFrame;

    private long dispatchedJobs;
    private long deduplicatedDraws;
    private long crossFrameReusedDraws;
    private long crossFrameReusedVertices;
    private long dispatchedVertices;
    private long growthEvents;
    private long rawGrowths;
    private long jobGrowths;
    private long outGrowths;
    private long descriptorUpdates;
    private final List<GrowthEvent> recentGrowthEvents = new ArrayList<>();

    static boolean isEnabledByProperty() {
        String prop = System.getProperty("facet.pack.gpuVertexRepack", "true");
        return gpuVertexRepackPropertyEnabled(prop);
    }

    /**
     * Whether a written switch value leaves GPU vertex repack enabled,
     * resolved through {@link DebugProps}, the tree's one boolean
     * {@code -D} parse, with an on default: {@code "0"} and {@code "false"}
     * (any ASCII case, ASCII pad ignored) disable it, while unset,
     * unrecognised, long-s ({@code fal\u017fe}) and control/Unicode-padded
     * values stay enabled. The previous local read only recognised an exact
     * ASCII any-case {@code false}, so {@code =0} and a padded
     * {@code " false "} silently left the repacker on. Pure and
     * package-private so the contract test can drive it.
     */
    static boolean gpuVertexRepackPropertyEnabled(String prop) {
        return DebugProps.parse(prop, true);
    }

    static boolean isGrowthLogEnabledByProperty() {
        return DebugProps.bool(GROWTH_LOG_PROPERTY)
                || FacetDebugFlags.probeBool(GROWTH_LOG_PROPERTY);
    }

    PackGpuVertexRepack(VulkanContext context, int framesInFlight) {
        this(context, framesInFlight, DEFAULT_MIN_EXPANDED_VERTICES, false,
                isGrowthLogEnabledByProperty());
    }

    PackGpuVertexRepack(VulkanContext context, int framesInFlight,
                        int minExpandedVertices, boolean hostVisibleOutput) {
        this(context, framesInFlight, minExpandedVertices, hostVisibleOutput,
                isGrowthLogEnabledByProperty());
    }

    PackGpuVertexRepack(VulkanContext context, int framesInFlight,
                        int minExpandedVertices, boolean hostVisibleOutput,
                        boolean growthLogEnabled) {
        this.context = context;
        this.framesInFlight = Math.max(1, framesInFlight);
        this.minExpandedVertices = Math.max(1, minExpandedVertices);
        this.hostVisibleOutput = hostVisibleOutput;
        this.growthLogEnabled = growthLogEnabled;
        boolean ok = false;
        if (context != null && isEnabledByProperty() && supportsCompute(context)) {
            try {
                initPipelineAndDescriptors();
                ok = true;
            } catch (RuntimeException | LinkageError ignored) {
                destroyResources();
                ok = false;
            }
        }
        this.available = ok;
        if (this.growthLogEnabled) {
            System.out.println(formatGrowthLogArmedLine(this.available, this.framesInFlight));
        }
    }

    boolean isAvailable() {
        return available;
    }

    private static boolean supportsCompute(VulkanContext ctx) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer count = stack.ints(0);
            vkGetPhysicalDeviceQueueFamilyProperties(ctx.physicalDevice(), count, null);
            int n = count.get(0);
            if (n <= 0) return false;
            VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.calloc(n, stack);
            vkGetPhysicalDeviceQueueFamilyProperties(ctx.physicalDevice(), count, families);
            int family = ctx.queueFamilyIndex();
            return family >= 0 && family < n
                    && (families.get(family).queueFlags() & VK_QUEUE_COMPUTE_BIT) != 0;
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    private void initPipelineAndDescriptors() {
        VkDevice device = context.device();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer handle = stack.mallocLong(1);
            VkDescriptorSetLayoutBinding.Buffer bindings = VkDescriptorSetLayoutBinding.calloc(3, stack);
            for (int i = 0; i < 3; i++) {
                bindings.get(i)
                        .binding(i)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT);
            }
            VkDescriptorSetLayoutCreateInfo dslInfo = VkDescriptorSetLayoutCreateInfo.calloc(stack)
                    .sType$Default()
                    .pBindings(bindings);
            check(vkCreateDescriptorSetLayout(device, dslInfo, null, handle),
                    "create pack vertex repack descriptor set layout");
            this.setLayout = handle.get(0);

            VkPushConstantRange.Buffer pushRange = VkPushConstantRange.calloc(1, stack);
            pushRange.get(0)
                    .stageFlags(VK_SHADER_STAGE_COMPUTE_BIT)
                    .offset(0)
                    .size(4);
            VkPipelineLayoutCreateInfo plInfo = VkPipelineLayoutCreateInfo.calloc(stack)
                    .sType$Default()
                    .pSetLayouts(stack.longs(this.setLayout))
                    .pPushConstantRanges(pushRange);
            check(vkCreatePipelineLayout(device, plInfo, null, handle),
                    "create pack vertex repack pipeline layout");
            this.pipelineLayout = handle.get(0);

            ByteBuffer spirv = SpirvShaders.load("pack_vertex_repack.comp");
            long module = 0L;
            try {
                VkShaderModuleCreateInfo smInfo = VkShaderModuleCreateInfo.calloc(stack)
                        .sType$Default()
                        .pCode(spirv);
                check(vkCreateShaderModule(device, smInfo, null, handle),
                        "create pack vertex repack shader module");
                module = handle.get(0);

                VkComputePipelineCreateInfo.Buffer cpInfo = VkComputePipelineCreateInfo.calloc(1, stack);
                cpInfo.get(0).sType$Default().layout(this.pipelineLayout);
                cpInfo.get(0).stage().sType$Default()
                        .stage(VK_SHADER_STAGE_COMPUTE_BIT)
                        .module(module)
                        .pName(stack.UTF8("main"));
                check(PipelineCreateCensus.createComputeUncached(device, cpInfo, handle, "pack-repack"),
                        "create pack vertex repack compute pipeline");
                this.pipeline = handle.get(0);
            } finally {
                if (module != 0L) {
                    vkDestroyShaderModule(device, module, null);
                }
                MemoryUtil.memFree(spirv);
            }

            VkDescriptorPoolSize.Buffer poolSize = VkDescriptorPoolSize.calloc(1, stack);
            poolSize.get(0)
                    .type(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                    .descriptorCount(3 * framesInFlight);
            VkDescriptorPoolCreateInfo poolInfo = VkDescriptorPoolCreateInfo.calloc(stack)
                    .sType$Default()
                    .maxSets(framesInFlight)
                    .pPoolSizes(poolSize);
            check(vkCreateDescriptorPool(device, poolInfo, null, handle),
                    "create pack vertex repack descriptor pool");
            this.descriptorPool = handle.get(0);

            this.slots = new SlotResources[framesInFlight];
            LongBuffer setLayouts = stack.mallocLong(framesInFlight);
            for (int i = 0; i < framesInFlight; i++) {
                setLayouts.put(i, this.setLayout);
            }
            LongBuffer sets = stack.mallocLong(framesInFlight);
            VkDescriptorSetAllocateInfo allocInfo = VkDescriptorSetAllocateInfo.calloc(stack)
                    .sType$Default()
                    .descriptorPool(this.descriptorPool)
                    .pSetLayouts(setLayouts);
            check(vkAllocateDescriptorSets(device, allocInfo, sets),
                    "allocate pack vertex repack descriptor sets");

            for (int i = 0; i < framesInFlight; i++) {
                SlotResources sr = new SlotResources();
                sr.descriptorSet = sets.get(i);
                sr.rawBuffer = new PackGpuBuffer(context.physicalDevice(), device,
                        INITIAL_RAW_BYTES, PackGpuBuffer.USAGE_STORAGE);
                sr.jobBuffer = new PackGpuBuffer(context.physicalDevice(), device,
                        (long) INITIAL_MAX_JOBS * JOB_STRIDE_BYTES, PackGpuBuffer.USAGE_STORAGE);
                sr.outBuffer = allocateOutBuffer(INITIAL_OUT_BYTES);
                sr.descriptorDirty = true;
                this.slots[i] = sr;
            }
        }
    }

    private PackGpuBuffer allocateOutBuffer(long sizeBytes) {
        int usage = PackGpuBuffer.USAGE_STORAGE | PackGpuBuffer.USAGE_VERTEX;
        if (hostVisibleOutput) {
            return new PackGpuBuffer(context.physicalDevice(), context.device(), sizeBytes, usage);
        }
        return PackGpuBuffer.deviceLocal(context.physicalDevice(), context.device(), sizeBytes, usage);
    }

    void beginFrame() {
        frameSerial++;
        preparedMain.clear();
        preparedShadow.clear();
        frameDedup.clear();
        clearPendingScratch();
        releaseMissKeys();
        sweepRetiredBuffers(retired, frameSerial, framesInFlight,
                PackGpuVertexRepack::closeRetiredBuffer);
    }

    /**
     * Removes and closes every retired buffer whose retirement is more than
     * {@code framesInFlight} frames behind {@code currentSerial} (#1822). The
     * {@code removeIf} lambda this replaces captured {@code this} (it read the
     * {@code frameSerial} / {@code framesInFlight} fields), so it allocated on
     * every {@code beginFrame}; this forward loop with a non-capturing static
     * method-reference closer allocates nothing. Expiry is strict (a delta of
     * exactly {@code framesInFlight} survives) and survivors keep their order,
     * exactly as {@code removeIf} behaved.
     */
    static void sweepRetiredBuffers(java.util.List<RetiredBuffer> retired, long currentSerial,
                                    int framesInFlight,
                                    java.util.function.Consumer<RetiredBuffer> closer) {
        for (int i = 0; i < retired.size();) {
            RetiredBuffer entry = retired.get(i);
            if (currentSerial - entry.retiredAtFrame() > framesInFlight) {
                retired.remove(i);
                closer.accept(entry);
            } else {
                i++;
            }
        }
    }

    private static void closeRetiredBuffer(RetiredBuffer entry) {
        entry.buffer().close();
    }

    PreparedDraw lookup(long inputId, boolean shadow) {
        return shadow ? preparedShadow.get(inputId) : preparedMain.get(inputId);
    }

    /**
     * Scans the sealed capture session, stages eligible raw vertices, dispatches the compute
     * repacker for all unique jobs in one batch, and issues one COMPUTE -> VERTEX_INPUT barrier.
     */
    void prepareAndDispatch(VkCommandBuffer cmd, int slot,
                            Lane2CaptureSession session,
                            Function<String, List<PackVertexRepack.Attribute>> attributeLookup,
                            boolean includeShadow) {
        prepareAndDispatch(cmd, slot, frameSerial + 1L, session, attributeLookup, includeShadow);
    }

    /**
     * Scans the sealed capture session, stages eligible raw vertices, dispatches the compute
     * repacker for all unique jobs in one batch, and issues one COMPUTE -> VERTEX_INPUT barrier.
     */
    void prepareAndDispatch(VkCommandBuffer cmd, int slot, long frameId,
                            Lane2CaptureSession session,
                            Function<String, List<PackVertexRepack.Attribute>> attributeLookup,
                            boolean includeShadow) {
        beginFrame();
        if (!available || session == null) {
            return;
        }
        List<Lane2CaptureLedger.Input> inputs = session.ledger().inputs();
        if (inputs.isEmpty()) {
            return;
        }

        int slotIndex = Math.floorMod(slot, framesInFlight);
        SlotResources sr = slots[slotIndex];
        long initialOutBufHandle = sr.outBuffer.bufferHandle();
        long reuseBase = sr.crossFrame.beginOffset(initialOutBufHandle, sr.outBuffer.sizeBytes());
        activeCrossFrame = sr.crossFrame;
        crossFrameHitsThisFrame = 0L;
        boolean sawEligible = false;

        // Single pass: resolve eligibility, intra-frame dedup, and cross-frame hits once,
        // and queue only true misses so buffer capacity is sized to actual miss bytes
        // rather than pre-dedup worst-case totals.
        for (int i = 0; i < inputs.size(); i++) {
            Lane2CaptureLedger.Input input = inputs.get(i);
            // Facts through the session's zero-copy view: a ring-backed input
            // is scanned, classified and staged without ever materializing
            // its byte[] payload (audit Step 4 finding 4).
            if (!session.inputPresent(input.id())
                    || session.inputVertexCount(input.id()) <= 0) {
                continue;
            }
            if (!input.shadowOnly() && input.programName() != null) {
                List<PackVertexRepack.Attribute> attrs = attributeLookup.apply(input.programName());
                if (isEligible(session, input.id(), attrs)) {
                    sawEligible = true;
                    classifyDraw(input.id(), false, session, attrs, initialOutBufHandle);
                }
            }
            if (includeShadow && (input.castsShadow() || input.shadowOnly())
                    && input.shadowProgramName() != null) {
                List<PackVertexRepack.Attribute> attrs = attributeLookup.apply(input.shadowProgramName());
                if (isEligible(session, input.id(), attrs)) {
                    sawEligible = true;
                    classifyDraw(input.id(), true, session, attrs, initialOutBufHandle);
                }
            }
        }
        if (!sawEligible) {
            sr.crossFrame.invalidate();
            activeCrossFrame = null;
            return;
        }

        int actualJobs = pendingCount;
        if (actualJobs == 0) {
            // Every prepared draw was a cross-frame hit: skip capacity checks, descriptor
            // updates, raw uploads, compute dispatches, and barriers completely.
            sr.crossFrame.commitGeneration(frameDedup, reuseBase, initialOutBufHandle,
                    sr.outBuffer.sizeBytes());
            activeCrossFrame = null;
            return;
        }

        // If no draw this frame reads [0, reuseBase), reclaim the output buffer from 0
        // instead of appending past stale retained spans and risking unnecessary growth.
        if (crossFrameHitsThisFrame == 0L && reuseBase > 0L) {
            sr.crossFrame.invalidate();
            reuseBase = 0L;
        }
        long requiredOutBytes = requiredOutBytes(reuseBase, pendingNeedOut, crossFrameHitsThisFrame);
        ensureSlotCapacity(sr, slotIndex, frameId, pendingNeedRaw, actualJobs, requiredOutBytes);
        long outBufHandle = sr.outBuffer.bufferHandle();
        long finalReuseBase = (outBufHandle == initialOutBufHandle) ? reuseBase : 0L;
        if (sr.descriptorDirty) {
            long t0 = growthLogEnabled ? System.nanoTime() : 0L;
            updateSlotDescriptors(sr);
            sr.descriptorDirty = false;
            descriptorUpdates++;
            if (growthLogEnabled) {
                long updateUs = (System.nanoTime() - t0) / 1_000L;
                System.out.println(formatDescriptorUpdateLine(
                        frameId, frameSerial, slotIndex, updateUs, descriptorUpdates));
            }
        }

        // Stage only miss jobs into the slot buffers with cumulative vertex ranges
        // so all miss jobs can be retired by a single megakernel compute dispatch.
        MemorySegment rawSeg = sr.rawBuffer.mapped();
        MemorySegment jobSeg = sr.jobBuffer.mapped();
        long totalExpandedVertices = 0L;
        for (int j = 0; j < actualJobs; j++) {
            PendingJob pj = pendingPool.get(j);
            long dstOffset = finalReuseBase + pj.outRelOffset;
            int firstVertex = (int) totalExpandedVertices;
            totalExpandedVertices += pj.expanded;
            int endVertex = (int) totalExpandedVertices;
            if (pj.heapBytes != null) {
                MemorySegment.copy(MemorySegment.ofArray(pj.heapBytes), 0L,
                        rawSeg, pj.rawOffset, pj.byteLength);
            } else {
                // Ring-backed job: the one native-to-native copy, ring span
                // straight into the staging buffer - no heap form exists.
                org.lwjgl.system.MemoryUtil.memCopy(pj.vertexAddress,
                        rawSeg.address() + pj.rawOffset, pj.byteLength);
            }
            writeJob(jobSeg, (long) j * JOB_STRIDE_BYTES,
                    (int) (pj.rawOffset >>> 2), (int) (dstOffset >>> 2),
                    pj.vertexCount, pj.expanded, pj.formatId,
                    pj.drawMode, pj.entityId, pj.blockEntityId, pj.outStrideBytes >>> 2,
                    pj.attrs, pj.constants, firstVertex, endVertex);
            jobExpandedCounts[j] = pj.expanded;
            PreparedDraw prepared = new PreparedDraw(outBufHandle, dstOffset, pj.expanded);
            pj.prepared = prepared;
            frameDedup.put(pj.key, prepared);
            putPrepared(pj.inputId, pj.shadow, prepared);
        }
        for (int d = 0; d < pendingDupCount; d++) {
            PendingDup dup = pendingDupPool.get(d);
            putPrepared(dup.inputId, dup.shadow, pendingPool.get(dup.jobIndex).prepared);
        }

        long outCursor = finalReuseBase + pendingNeedOut;
        sr.crossFrame.commitGeneration(frameDedup, outCursor, outBufHandle,
                sr.outBuffer.sizeBytes());
        activeCrossFrame = null;
        clearPendingScratch();

        // Record single megakernel compute dispatch (or per-job fallback if total vertices
        // exceed Vulkan 1.0 min maxComputeWorkGroupCount[0] * 64) + single barrier2.
        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, this.pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, this.pipelineLayout,
                    0, stack.longs(sr.descriptorSet), null);
            IntBuffer pushBuf = stack.mallocInt(1);
            if (actualJobs == 1) {
                pushBuf.put(0, 0);
                vkCmdPushConstants(cmd, this.pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, pushBuf);
                vkCmdDispatch(cmd, (int) ((totalExpandedVertices + 63L) >>> 6), 1, 1);
            } else if (totalExpandedVertices > 0L && totalExpandedVertices <= MAX_SINGLE_DISPATCH_VERTICES) {
                pushBuf.put(0, BATCH_MODE_BIT | actualJobs);
                vkCmdPushConstants(cmd, this.pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, pushBuf);
                vkCmdDispatch(cmd, (int) ((totalExpandedVertices + 63L) >>> 6), 1, 1);
            } else {
                for (int j = 0; j < actualJobs; j++) {
                    int expanded = jobExpandedCounts[j];
                    pushBuf.put(0, j);
                    vkCmdPushConstants(cmd, this.pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, pushBuf);
                    int groups = (expanded + 63) >>> 6;
                    vkCmdDispatch(cmd, groups, 1, 1);
                }
            }
            dispatchedVertices += totalExpandedVertices;
            dispatchedJobs += actualJobs;

            VkBufferMemoryBarrier2.Buffer barrier = VkBufferMemoryBarrier2.calloc(1, stack);
            barrier.get(0)
                    .sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT)
                    .dstAccessMask(VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .buffer(outBufHandle)
                    .offset(0L)
                    .size(outCursor);
            VkDependencyInfo dep = VkDependencyInfo.calloc(stack)
                    .sType$Default()
                    .pBufferMemoryBarriers(barrier);
            vkCmdPipelineBarrier2(cmd, dep);
            org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();
        }
    }

    /** Computes required output buffer bytes for miss jobs after cross-frame resolution. */
    static long requiredOutBytes(long reuseBase, long missOutBytes, long crossFrameHits) {
        if (missOutBytes <= 0L) {
            return 0L;
        }
        return crossFrameHits > 0L ? reuseBase + missOutBytes : missOutBytes;
    }

    private void putPrepared(long inputId, boolean shadow, PreparedDraw draw) {
        if (shadow) {
            preparedShadow.put(inputId, draw);
        } else {
            preparedMain.put(inputId, draw);
        }
    }

    private void clearPendingScratch() {
        for (int i = 0; i < pendingCount; i++) {
            pendingPool.get(i).clear();
        }
        pendingCount = 0;
        pendingDupCount = 0;
        pendingNeedRaw = 0L;
        pendingNeedOut = 0L;
        pendingByKey.clear();
    }

    private PendingJob borrowPendingJob(int index) {
        while (pendingPool.size() <= index) {
            pendingPool.add(new PendingJob());
        }
        return pendingPool.get(index);
    }

    private PendingDup borrowPendingDup(int index) {
        while (pendingDupPool.size() <= index) {
            pendingDupPool.add(new PendingDup());
        }
        return pendingDupPool.get(index);
    }

    private DedupKey borrowMissKey() {
        if (missKeysUsed < missKeyPool.size()) {
            return missKeyPool.get(missKeysUsed++);
        }
        DedupKey key = new DedupKey();
        missKeyPool.add(key);
        missKeysUsed++;
        return key;
    }

    private void releaseMissKeys() {
        for (int i = 0; i < missKeysUsed; i++) {
            missKeyPool.get(i).clearBorrowed();
        }
        missKeysUsed = 0;
    }

    private void classifyDraw(long inputId, boolean shadow,
                              Lane2CaptureSession session,
                              List<PackVertexRepack.Attribute> attrs,
                              long initialOutBufHandle) {
        // The draw's facts through the session's zero-copy view: a ring-backed
        // input classifies over its native span (span probe key, native fast
        // hash, native staging copy); only a heap-backed input reads its
        // payload's array, which the legacy capture already owns.
        boolean ringBacked = session.inputRingBacked(inputId);
        long spanAddress = ringBacked ? session.inputVertexAddress(inputId) : 0L;
        int byteLength = session.inputByteLength(inputId);
        int formatId = session.inputFormatId(inputId);
        int drawMode = session.inputDrawMode(inputId);
        int entityId = session.inputEntityId(inputId);
        int blockEntityId = session.inputBlockEntityId(inputId);
        byte[] bytes = null;
        if (!ringBacked) {
            // The heap payload's own array through the view - no
            // materialization exists on this store (H5, q-facet-v040-0892).
            bytes = session.inputVertexBytes(inputId);
            if (bytes == null) {
                return;
            }
        }
        PackVertexRepack.DrawConstants c = session.inputConstants(inputId);
        float[] cc = c != null ? c.color() : null;
        float[] ct = c != null ? c.texCoord() : null;
        float[] cl = c != null ? c.lightmap() : null;
        Integer cachedAttrHash = attrHashCache.get(attrs);
        int attrHash;
        if (cachedAttrHash != null) {
            attrHash = cachedAttrHash;
        } else {
            attrHash = attrs.hashCode();
            attrHashCache.put(attrs, attrHash);
        }
        int fastHash = ringBacked
                ? computeFastHashNative(spanAddress, byteLength, formatId, drawMode,
                        entityId, blockEntityId, cc, ct, cl, attrHash)
                : computeFastHash(bytes, formatId, drawMode,
                        entityId, blockEntityId, cc, ct, cl, attrHash);
        // Lookup through the reusable probe: the intra-frame-dup, pending-dup
        // and cross-frame-hit branches below only read through the key, so the
        // per-draw DedupKey allocation is paid only on a genuine miss, where
        // the key is materialized for the pending table.
        DedupKey key = dedupProbe;
        if (ringBacked) {
            key.setSpan(fastHash, byteLength, formatId,
                    drawMode, entityId, blockEntityId, attrHash, attrs, cc, ct, cl, spanAddress);
        } else {
            key.set(fastHash, byteLength, formatId,
                    drawMode, entityId, blockEntityId, attrHash, attrs, cc, ct, cl, bytes);
        }

        PreparedDraw existing = frameDedup.get(key);
        if (existing != null) {
            putPrepared(inputId, shadow, existing);
            deduplicatedDraws++;
            return;
        }
        int pendingIdx = pendingByKey.getInt(key);
        if (pendingIdx >= 0) {
            PendingDup dup = borrowPendingDup(pendingDupCount++);
            dup.inputId = inputId;
            dup.shadow = shadow;
            dup.jobIndex = pendingIdx;
            deduplicatedDraws++;
            return;
        }
        if (activeCrossFrame != null) {
            CrossFrameCache.RetainedEntry retained =
                    activeCrossFrame.lookupEntry(key, initialOutBufHandle);
            if (retained != null) {
                frameDedup.put(retained.ownedKey(), retained.draw());
                putPrepared(inputId, shadow, retained.draw());
                crossFrameReusedDraws++;
                crossFrameReusedVertices += retained.draw().expandedVertexCount();
                crossFrameHitsThisFrame++;
                deduplicatedDraws++;
                return;
            }
        }
        if (pendingCount >= jobExpandedCounts.length) {
            return;
        }
        int vCount = session.inputVertexCount(inputId);
        int expanded = PackVertexRepack.topologyVertexCount(drawMode, vCount);
        int outStrideBytes = PackVertexRepack.expandedStrideBytes(attrs);
        long outByteSize = (long) outStrideBytes * expanded;

        int jobIndex = pendingCount++;
        PendingJob pj = borrowPendingJob(jobIndex);
        pj.inputId = inputId;
        pj.shadow = shadow;
        pj.vertexAddress = spanAddress;
        pj.heapBytes = bytes;
        pj.byteLength = byteLength;
        pj.vertexCount = vCount;
        pj.formatId = formatId;
        pj.drawMode = drawMode;
        pj.entityId = entityId;
        pj.blockEntityId = blockEntityId;
        pj.constants = c;
        pj.attrs = attrs;
        // Genuine miss: refill a frame-local key shell. The retained map always
        // owns a deep copy, so the shell is recycled at the next frame start.
        DedupKey missKey = borrowMissKey();
        if (ringBacked) {
            missKey.setSpan(fastHash, byteLength, formatId,
                    drawMode, entityId, blockEntityId, attrHash, attrs, cc, ct, cl, spanAddress);
        } else {
            missKey.set(fastHash, byteLength, formatId,
                    drawMode, entityId, blockEntityId, attrHash, attrs, cc, ct, cl, bytes);
        }
        pj.key = missKey;
        key = missKey;
        pj.expanded = expanded;
        pj.outStrideBytes = outStrideBytes;
        pj.rawOffset = pendingNeedRaw;
        pj.outRelOffset = pendingNeedOut;
        pj.prepared = null;

        pendingByKey.put(key, jobIndex);
        pendingNeedRaw += align4(byteLength);
        pendingNeedOut += align16(outByteSize);
    }

    /**
     * Single-job dispatch helper for contract/equivalence tests (readback verification).
     */
    byte[] dispatchSingleForTest(VkCommandBuffer cmd, int slot,
                                 byte[] source, int formatId, int vertexCount,
                                 int drawMode, List<PackVertexRepack.Attribute> attrs,
                                 int entityId, int blockEntityId,
                                 PackVertexRepack.DrawConstants constants) {
        if (!available || !hostVisibleOutput) {
            throw new IllegalStateException("GPU vertex repack test mode unavailable");
        }
        int expanded = PackVertexRepack.topologyVertexCount(drawMode, vertexCount);
        int outStrideBytes = PackVertexRepack.expandedStrideBytes(attrs);
        long outByteSize = (long) outStrideBytes * expanded;
        if (expanded <= 0 || outStrideBytes <= 0) {
            return new byte[0];
        }
        int slotIndex = Math.floorMod(slot, framesInFlight);
        SlotResources sr = slots[slotIndex];
        sr.crossFrame.invalidate();
        ensureSlotCapacity(sr, slotIndex, frameSerial, align4(source.length), 1, align16(outByteSize));
        if (sr.descriptorDirty) {
            updateSlotDescriptors(sr);
            sr.descriptorDirty = false;
            descriptorUpdates++;
        }
        MemorySegment.copy(MemorySegment.ofArray(source), 0L, sr.rawBuffer.mapped(), 0L, source.length);
        writeJob(sr.jobBuffer.mapped(), 0L, 0, 0, vertexCount, expanded,
                formatId, drawMode, entityId, blockEntityId, outStrideBytes >>> 2, attrs, constants);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, this.pipeline);
            vkCmdBindDescriptorSets(cmd, VK_PIPELINE_BIND_POINT_COMPUTE, this.pipelineLayout,
                    0, stack.longs(sr.descriptorSet), null);
            vkCmdPushConstants(cmd, this.pipelineLayout, VK_SHADER_STAGE_COMPUTE_BIT, 0, stack.ints(0));
            vkCmdDispatch(cmd, (expanded + 63) >>> 6, 1, 1);

            VkBufferMemoryBarrier2.Buffer barrier = VkBufferMemoryBarrier2.calloc(1, stack);
            barrier.get(0)
                    .sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT)
                    .srcAccessMask(VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_HOST_BIT)
                    .dstAccessMask(VK_ACCESS_2_HOST_READ_BIT)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .buffer(sr.outBuffer.bufferHandle())
                    .offset(0L)
                    .size(outByteSize);
            VkDependencyInfo dep = VkDependencyInfo.calloc(stack)
                    .sType$Default()
                    .pBufferMemoryBarriers(barrier);
            vkCmdPipelineBarrier2(cmd, dep);
            org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();
        }
        return new byte[(int) outByteSize];
    }

    void readBackSingleForTest(int slot, byte[] dst) {
        SlotResources sr = slots[Math.floorMod(slot, framesInFlight)];
        MemorySegment.copy(sr.outBuffer.mapped(), 0L, MemorySegment.ofArray(dst), 0L, dst.length);
    }

    boolean isEligible(Lane2CaptureSession session, long inputId,
                       List<PackVertexRepack.Attribute> attrs) {
        if (attrs == null || attrs.isEmpty() || attrs.size() > MAX_ATTRIBUTES) {
            return false;
        }
        GlVertexLayout.Layout layout = GlVertexLayout.layout(session.inputFormatId(inputId));
        if (layout == null || (layout.strideBytes() & 3) != 0) {
            return false;
        }
        int vCount = session.inputVertexCount(inputId);
        if (vCount <= 0 || session.inputByteLength(inputId) < (long) layout.strideBytes() * vCount) {
            return false;
        }
        int expanded = PackVertexRepack.topologyVertexCount(session.inputDrawMode(inputId), vCount);
        if (expanded < minExpandedVertices) {
            return false;
        }
        return PackVertexRepack.expandedStrideBytes(attrs) > 0;
    }

    static int packLayoutFlags(int formatId) {
        int strideWords = switch (formatId) {
            case 1, 10 -> 4;
            case 2, 9 -> 6;
            case 3, 4, 5, 8, GlVertexLayout.MODEL_LIST -> 7;
            case 6 -> 5;
            case 7 -> 3;
            case 11 -> 8;
            case 13 -> 11;
            default -> 0;
        };
        if (strideWords == 0) {
            return 0;
        }
        int colWord = switch (formatId) {
            case 1, 3, 4 -> 3;
            case 2, 5, 8 -> 5;
            default -> -1;
        };
        int texWord = switch (formatId) {
            case 2, 5, 6, 8, 9, 11, 13 -> 3;
            case 3, 4, GlVertexLayout.MODEL_LIST -> 4;
            default -> -1;
        };
        int lmWord = switch (formatId) {
            case 3, 5 -> 6;
            default -> -1;
        };
        int nrmWord = switch (formatId) {
            case 4, 8, GlVertexLayout.MODEL_LIST -> 6;
            case 9, 11 -> 5;
            case 10 -> 3;
            default -> -1;
        };
        int nrmFloat = (formatId == 11) ? 1 : 0;
        return 1
                | ((strideWords & 0xF) << 1)
                | (((colWord + 1) & 0xF) << 5)
                | (((texWord + 1) & 0xF) << 9)
                | (((lmWord + 1) & 0xF) << 13)
                | (((nrmWord + 1) & 0xF) << 17)
                | (nrmFloat << 21);
    }

    static void writeJob(MemorySegment jobSeg, long base,
                         int srcWordOffset, int dstWordOffset,
                         int vertexCount, int expandedCount,
                         int formatId, int drawMode, int entityId, int blockEntityId,
                         int outStrideWords,
                         List<PackVertexRepack.Attribute> attrs,
                         PackVertexRepack.DrawConstants constants) {
        writeJob(jobSeg, base, srcWordOffset, dstWordOffset, vertexCount, expandedCount,
                formatId, drawMode, entityId, blockEntityId, outStrideWords, attrs, constants, 0, expandedCount);
    }

    static void writeJob(MemorySegment jobSeg, long base,
                         int srcWordOffset, int dstWordOffset,
                         int vertexCount, int expandedCount,
                         int formatId, int drawMode, int entityId, int blockEntityId,
                         int outStrideWords,
                         List<PackVertexRepack.Attribute> attrs,
                         PackVertexRepack.DrawConstants constants,
                         int firstVertex, int endVertex) {
        jobSeg.set(ValueLayout.JAVA_INT, base + 0, srcWordOffset);
        jobSeg.set(ValueLayout.JAVA_INT, base + 4, dstWordOffset);
        jobSeg.set(ValueLayout.JAVA_INT, base + 8, vertexCount);
        jobSeg.set(ValueLayout.JAVA_INT, base + 12, expandedCount);
        jobSeg.set(ValueLayout.JAVA_INT, base + 16, formatId);
        jobSeg.set(ValueLayout.JAVA_INT, base + 20, drawMode);
        jobSeg.set(ValueLayout.JAVA_INT, base + 24, entityId);
        jobSeg.set(ValueLayout.JAVA_INT, base + 28, outStrideWords);
        jobSeg.set(ValueLayout.JAVA_INT, base + 32, attrs.size());
        jobSeg.set(ValueLayout.JAVA_INT, base + 36, packLayoutFlags(formatId));
        jobSeg.set(ValueLayout.JAVA_INT, base + 40, firstVertex);
        jobSeg.set(ValueLayout.JAVA_INT, base + 44, endVertex);
        // offset 144, past attrMeta[12]: the draw's block-entity id (the
        // iris_Entity.y / mc_Entity-in-gbuffers_block seat), -1 when none.
        jobSeg.set(ValueLayout.JAVA_INT, base + 144, blockEntityId);

        // constColor (offset 48)
        float[] cc = constants != null ? constants.color() : null;
        if (cc != null) {
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 48, cc.length > 0 ? cc[0] : 0.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 52, cc.length > 1 ? cc[1] : 0.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 56, cc.length > 2 ? cc[2] : 0.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 60, cc.length > 3 ? cc[3] : 1.0f);
        } else {
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 48, 1.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 52, 1.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 56, 1.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 60, 1.0f);
        }

        // constTexCoord (offset 64)
        float[] ct = constants != null ? constants.texCoord() : null;
        if (ct != null) {
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 64, ct.length > 0 ? ct[0] : 0.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 68, ct.length > 1 ? ct[1] : 0.0f);
        } else {
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 64, 0.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 68, 0.0f);
        }
        jobSeg.set(ValueLayout.JAVA_FLOAT, base + 72, 0.0f);
        jobSeg.set(ValueLayout.JAVA_FLOAT, base + 76, 1.0f);

        // constLightmap (offset 80)
        float[] cl = constants != null ? constants.lightmap() : null;
        if (cl != null) {
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 80, cl.length > 0 ? cl[0] : 0.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 84, cl.length > 1 ? cl[1] : 0.0f);
        } else {
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 80, 0.0f);
            jobSeg.set(ValueLayout.JAVA_FLOAT, base + 84, 0.0f);
        }
        jobSeg.set(ValueLayout.JAVA_FLOAT, base + 88, 0.0f);
        jobSeg.set(ValueLayout.JAVA_FLOAT, base + 92, 1.0f);

        // attrMeta[12] (offset 96)
        for (int i = 0; i < MAX_ATTRIBUTES; i++) {
            int meta = 0;
            if (i < attrs.size()) {
                PackVertexRepack.Attribute a = attrs.get(i);
                int sem = resolveSemanticOrdinal(a);
                int scalar = switch (a.scalar()) {
                    case FLOAT -> SCALAR_FLOAT;
                    case UINT -> SCALAR_UINT;
                    case SINT -> SCALAR_SINT;
                };
                int comps = Math.max(1, Math.min(a.components(), 4));
                meta = (sem << 8) | (scalar << 4) | comps;
            }
            jobSeg.set(ValueLayout.JAVA_INT, base + 96 + (long) i * 4, meta);
        }
    }

    static int resolveSemanticOrdinal(PackVertexRepack.Attribute attr) {
        String name = attr.name();
        if (name != null) {
            int byName = switch (name) {
                case "iris_Vertex", "gl_Vertex", "vaPosition" -> SEM_POSITION;
                case "iris_Color", "gl_Color", "vaColor" -> SEM_COLOR;
                case "iris_MultiTexCoord0", "gl_MultiTexCoord0", "vaUV0", "vaUV" -> SEM_TEXCOORD;
                case "iris_MultiTexCoord1", "gl_MultiTexCoord1", "vaUV1" -> SEM_LIGHTMAP;
                case "iris_Normal", "gl_Normal", "vaNormal" -> SEM_NORMAL;
                case "mc_midTexCoord" -> SEM_MID_TEXCOORD;
                case "mc_Entity" -> SEM_ENTITY_ID;
                case "iris_Entity", "iris_InstEntity" -> SEM_ENTITY_INFO;
                case "at_tangent", "iris_Tangent" -> SEM_TANGENT;
                default -> SEM_UNKNOWN;
            };
            if (byName != SEM_UNKNOWN) {
                return byName;
            }
        }
        return switch (attr.location()) {
            case 0 -> SEM_POSITION;
            case 1 -> SEM_COLOR;
            case 2 -> SEM_TEXCOORD;
            case 3 -> SEM_LIGHTMAP;
            case 4 -> SEM_NORMAL;
            case 5 -> SEM_MID_TEXCOORD;
            case 6 -> SEM_ENTITY_ID;
            case 10 -> SEM_ENTITY_INFO;
            case 13 -> SEM_TANGENT;
            default -> SEM_UNKNOWN;
        };
    }

    private void ensureSlotCapacity(SlotResources sr, int slotIndex, long frameId,
                                    long needRaw, int needJobs, long needOut) {
        VkPhysicalDevice phys = context.physicalDevice();
        VkDevice device = context.device();
        if (needRaw > sr.rawBuffer.sizeBytes()) {
            long oldSize = sr.rawBuffer.sizeBytes();
            long t0 = growthLogEnabled ? System.nanoTime() : 0L;
            retired.add(new RetiredBuffer(sr.rawBuffer, frameSerial));
            long nextSize = nextPow2(Math.max(needRaw, oldSize * 2L));
            sr.rawBuffer = new PackGpuBuffer(phys, device, nextSize, PackGpuBuffer.USAGE_STORAGE);
            sr.descriptorDirty = true;
            long allocNanos = growthLogEnabled ? (System.nanoTime() - t0) : 0L;
            recordGrowthEvent(frameId, slotIndex, "raw", oldSize, nextSize, needRaw, allocNanos);
        }
        long needJobBytes = (long) Math.max(1, needJobs) * JOB_STRIDE_BYTES;
        if (needJobBytes > sr.jobBuffer.sizeBytes()) {
            long oldSize = sr.jobBuffer.sizeBytes();
            long t0 = growthLogEnabled ? System.nanoTime() : 0L;
            retired.add(new RetiredBuffer(sr.jobBuffer, frameSerial));
            long nextSize = nextPow2(Math.max(needJobBytes, oldSize * 2L));
            sr.jobBuffer = new PackGpuBuffer(phys, device, nextSize, PackGpuBuffer.USAGE_STORAGE);
            sr.descriptorDirty = true;
            long allocNanos = growthLogEnabled ? (System.nanoTime() - t0) : 0L;
            recordGrowthEvent(frameId, slotIndex, "job", oldSize, nextSize, needJobBytes, allocNanos);
        }
        if (needOut > sr.outBuffer.sizeBytes()) {
            long oldSize = sr.outBuffer.sizeBytes();
            long t0 = growthLogEnabled ? System.nanoTime() : 0L;
            retired.add(new RetiredBuffer(sr.outBuffer, frameSerial));
            long nextSize = nextPow2(Math.max(needOut, oldSize * 2L));
            sr.outBuffer = allocateOutBuffer(nextSize);
            sr.crossFrame.invalidate();
            sr.descriptorDirty = true;
            long allocNanos = growthLogEnabled ? (System.nanoTime() - t0) : 0L;
            recordGrowthEvent(frameId, slotIndex, "out", oldSize, nextSize, needOut, allocNanos);
        }
    }

    void recordGrowthEvent(long frameId, int slotIndex, String kind,
                           long oldBytes, long newBytes, long needBytes, long allocNanos) {
        growthEvents++;
        switch (kind) {
            case "raw" -> rawGrowths++;
            case "job" -> jobGrowths++;
            case "out" -> outGrowths++;
            default -> {
            }
        }
        GrowthEvent event = new GrowthEvent(
                frameId, frameSerial, slotIndex, kind, oldBytes, newBytes, needBytes, allocNanos);
        if (recentGrowthEvents.size() >= MAX_RECENT_GROWTH_EVENTS) {
            recentGrowthEvents.remove(0);
        }
        recentGrowthEvents.add(event);
        if (growthLogEnabled) {
            System.out.println(formatGrowthEventLine(event, growthEvents));
        }
    }

    static String formatGrowthLogArmedLine(boolean available, int framesInFlight) {
        return "[Facet] FACET_PACK_REPACK_GROWTH_ARMED available=" + available
                + " framesInFlight=" + framesInFlight
                + " initialRawBytes=" + INITIAL_RAW_BYTES
                + " initialJobBytes=" + ((long) INITIAL_MAX_JOBS * JOB_STRIDE_BYTES)
                + " initialOutBytes=" + INITIAL_OUT_BYTES;
    }

    static String formatGrowthEventLine(GrowthEvent event, long totalGrowths) {
        return "[Facet] FACET_PACK_REPACK_GROWTH frame=" + event.frameId()
                + " serial=" + event.frameSerial()
                + " slot=" + event.slot()
                + " kind=" + event.kind()
                + " oldBytes=" + event.oldBytes()
                + " newBytes=" + event.newBytes()
                + " needBytes=" + event.needBytes()
                + " allocUs=" + (event.allocNanos() / 1_000L)
                + " totalGrowths=" + totalGrowths;
    }

    static String formatDescriptorUpdateLine(long frameId, long frameSerial, int slotIndex,
                                             long updateUs, long totalUpdates) {
        return "[Facet] FACET_PACK_REPACK_DESC_UPDATE frame=" + frameId
                + " serial=" + frameSerial
                + " slot=" + slotIndex
                + " updateUs=" + updateUs
                + " totalUpdates=" + totalUpdates;
    }

    private void updateSlotDescriptors(SlotResources sr) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDescriptorBufferInfo.Buffer bufInfos = VkDescriptorBufferInfo.calloc(3, stack);
            bufInfos.get(0).buffer(sr.rawBuffer.bufferHandle()).offset(0L).range(VK_WHOLE_SIZE);
            bufInfos.get(1).buffer(sr.jobBuffer.bufferHandle()).offset(0L).range(VK_WHOLE_SIZE);
            bufInfos.get(2).buffer(sr.outBuffer.bufferHandle()).offset(0L).range(VK_WHOLE_SIZE);

            VkWriteDescriptorSet.Buffer writes = VkWriteDescriptorSet.calloc(3, stack);
            for (int i = 0; i < 3; i++) {
                writes.get(i)
                        .sType$Default()
                        .dstSet(sr.descriptorSet)
                        .dstBinding(i)
                        .descriptorType(VK_DESCRIPTOR_TYPE_STORAGE_BUFFER)
                        .descriptorCount(1)
                        .pBufferInfo(bufInfos.slice(i, 1));
            }
            vkUpdateDescriptorSets(context.device(), writes, null);
        }
    }

    long dispatchedJobs() {
        return dispatchedJobs;
    }

    long deduplicatedDraws() {
        return deduplicatedDraws;
    }

    long crossFrameReusedDraws() {
        return crossFrameReusedDraws;
    }

    long crossFrameReusedVertices() {
        return crossFrameReusedVertices;
    }

    long dispatchedVertices() {
        return dispatchedVertices;
    }

    long growthEvents() {
        return growthEvents;
    }

    long rawGrowths() {
        return rawGrowths;
    }

    long jobGrowths() {
        return jobGrowths;
    }

    long outGrowths() {
        return outGrowths;
    }

    long descriptorUpdates() {
        return descriptorUpdates;
    }

    boolean isGrowthLogEnabled() {
        return growthLogEnabled;
    }

    List<GrowthEvent> recentGrowthEvents() {
        return List.copyOf(recentGrowthEvents);
    }

    @Override
    public void close() {
        destroyResources();
    }

    private void destroyResources() {
        if (slots != null) {
            for (SlotResources sr : slots) {
                if (sr != null) {
                    if (sr.rawBuffer != null) sr.rawBuffer.close();
                    if (sr.jobBuffer != null) sr.jobBuffer.close();
                    if (sr.outBuffer != null) sr.outBuffer.close();
                }
            }
            slots = null;
        }
        for (RetiredBuffer r : retired) {
            r.buffer().close();
        }
        retired.clear();
        if (context != null && context.device() != null) {
            VkDevice device = context.device();
            if (pipeline != 0L) {
                vkDestroyPipeline(device, pipeline, null);
                pipeline = 0L;
            }
            if (pipelineLayout != 0L) {
                vkDestroyPipelineLayout(device, pipelineLayout, null);
                pipelineLayout = 0L;
            }
            if (descriptorPool != 0L) {
                vkDestroyDescriptorPool(device, descriptorPool, null);
                descriptorPool = 0L;
            }
            if (setLayout != 0L) {
                vkDestroyDescriptorSetLayout(device, setLayout, null);
                setLayout = 0L;
            }
        }
    }

    private static long align4(long v) {
        return (v + 3L) & ~3L;
    }

    private static long align16(long v) {
        return (v + 15L) & ~15L;
    }

    private static long nextPow2(long v) {
        long p = 1L;
        while (p < v && p > 0L) {
            p <<= 1;
        }
        return p > 0L ? p : v;
    }

    private static void check(int result, String what) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(what + " failed: " + result);
        }
    }

    private static int computeFastHash(byte[] bytes, int formatId, int drawMode, int entityId,
                                       int blockEntityId,
                                       float[] constColor, float[] constTex, float[] constLightmap,
                                       int attrHash) {
        long h = 0x9E3779B97F4A7C15L;
        h = mix(h ^ bytes.length);
        h = mix(h ^ ((long) formatId << 32) ^ (drawMode & 0xFFFFFFFFL));
        h = mix(h ^ ((long) entityId << 32) ^ (attrHash & 0xFFFFFFFFL));
        h = mix(h ^ blockEntityId);
        h = mixFloats(h, constColor);
        h = mixFloats(h, constTex);
        h = mixFloats(h, constLightmap);
        int len = bytes.length;
        if (len > 0) {
            h = hashSlice(h, bytes, 0, Math.min(len, 64));
            if (len > 96) {
                h = hashSlice(h, bytes, (len >>> 1) - 16, 32);
                h = hashSlice(h, bytes, len - 32, 32);
            } else if (len > 64) {
                h = hashSlice(h, bytes, 64, len - 64);
            }
        }
        return (int) (h ^ (h >>> 32));
    }

    private static long hashSlice(long h, byte[] b, int off, int count) {
        int end = off + count;
        int i = off;
        while (i + 8 <= end) {
            long word = (long) LONG_LE.get(b, i);
            h = mix(h ^ word);
            i += 8;
        }
        while (i < end) {
            h = mix(h ^ ((long) b[i] & 0xFFL));
            i++;
        }
        return h;
    }

    /**
     * The native-span twin of {@link #computeFastHash}: identical mixing and
     * identical slice sampling over a capture ring span, so a ring-backed
     * draw and a heap-backed draw over the same bytes hash to the same key
     * and dedup against each other. The sampled words are assembled byte by
     * byte in little-endian order - the same words {@code LONG_LE} reads out
     * of the array form - so the equality is by construction, not by platform
     * byte order.
     */
    private static int computeFastHashNative(long address, int byteLength, int formatId,
                                             int drawMode, int entityId, int blockEntityId,
                                             float[] constColor, float[] constTex,
                                             float[] constLightmap, int attrHash) {
        long h = 0x9E3779B97F4A7C15L;
        h = mix(h ^ byteLength);
        h = mix(h ^ ((long) formatId << 32) ^ (drawMode & 0xFFFFFFFFL));
        h = mix(h ^ ((long) entityId << 32) ^ (attrHash & 0xFFFFFFFFL));
        h = mix(h ^ blockEntityId);
        h = mixFloats(h, constColor);
        h = mixFloats(h, constTex);
        h = mixFloats(h, constLightmap);
        int len = byteLength;
        if (len > 0) {
            h = hashSliceNative(h, address, 0, Math.min(len, 64));
            if (len > 96) {
                h = hashSliceNative(h, address, (len >>> 1) - 16, 32);
                h = hashSliceNative(h, address, len - 32, 32);
            } else if (len > 64) {
                h = hashSliceNative(h, address, 64, len - 64);
            }
        }
        return (int) (h ^ (h >>> 32));
    }

    private static long hashSliceNative(long h, long address, int off, int count) {
        int end = off + count;
        int i = off;
        while (i + 8 <= end) {
            long base = address + i;
            long word = (org.lwjgl.system.MemoryUtil.memGetByte(base) & 0xFFL)
                    | ((org.lwjgl.system.MemoryUtil.memGetByte(base + 1) & 0xFFL) << 8)
                    | ((org.lwjgl.system.MemoryUtil.memGetByte(base + 2) & 0xFFL) << 16)
                    | ((org.lwjgl.system.MemoryUtil.memGetByte(base + 3) & 0xFFL) << 24)
                    | ((org.lwjgl.system.MemoryUtil.memGetByte(base + 4) & 0xFFL) << 32)
                    | ((org.lwjgl.system.MemoryUtil.memGetByte(base + 5) & 0xFFL) << 40)
                    | ((org.lwjgl.system.MemoryUtil.memGetByte(base + 6) & 0xFFL) << 48)
                    | ((org.lwjgl.system.MemoryUtil.memGetByte(base + 7) & 0xFFL) << 56);
            h = mix(h ^ word);
            i += 8;
        }
        while (i < end) {
            h = mix(h ^ (org.lwjgl.system.MemoryUtil.memGetByte(address + i) & 0xFFL));
            i++;
        }
        return h;
    }

    private static long mixFloats(long h, float[] arr) {
        if (arr == null) return mix(h ^ 0x55AA55AAL);
        h = mix(h ^ arr.length);
        for (float f : arr) {
            h = mix(h ^ (Float.floatToRawIntBits(f) & 0xFFFFFFFFL));
        }
        return h;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    private static boolean floatArrayEquals(float[] a, float[] b) {
        if (a == b) return true;
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) {
            if (Float.floatToRawIntBits(a[i]) != Float.floatToRawIntBits(b[i])) return false;
        }
        return true;
    }
}
