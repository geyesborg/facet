/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.lang.foreign.MemorySegment;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.lwjgl.vulkan.VK13.*;

/**
 * Two-tier cache for repacked Lane 2 vertex buffers:
 * <ol>
 *   <li><b>Intra-frame cache</b>: deduplicates identical captured draws within the same frame
 *       (for example vanilla fancy clouds' two-pass depth+color submission, or shadow-to-main
 *       shared geometry) by pointing directly at the already-staged {@code (buffer, offset)}
 *       span with zero repack work and zero extra staging bytes.</li>
 *   <li><b>Cross-frame persistent GPU cache</b>: retains repacked vertex bytes in dedicated
 *       persistent {@link PackGpuBuffer} entries (bounded, idle entries evicted first, retired with {@code framesInFlight}
 *       delay) for draws whose captured vertex stream repeats unchanged across frames (sky dome,
 *       stars, sun/moon, static clouds, static TESRs).</li>
 * </ol>
 *
 * <p>Equality is always verified with full byte-level {@link Arrays#equals(byte[], byte[])}
 * after a fast O(1) sampled 64-bit hash lookup so a hash collision can never return stale
 * geometry, and dynamic streams miss in O(1) without scanning their full payload.
 */
final class PackRepackCache implements AutoCloseable {

    static final int DEFAULT_MIN_PERSISTENT_VERTICES = 16;
    static final long DEFAULT_MAX_PERSISTENT_BYTES = 16L * 1024L * 1024L;
    static final int DEFAULT_MAX_PERSISTENT_ENTRIES = 64;

    /**
     * An entry used within this many frames is never evicted. Above the capacity a frame walks its draws in the same
     * order every time, so evicting the oldest entry would throw out each one just before its next use and rebuild
     * them all, one device memory allocation each, every frame. The span also covers shadow maps that are redrawn
     * only every few frames.
     */
    static final int EVICTION_IDLE_FRAMES = 8;

    /**
     * Controls the cross-frame persistent tier of {@link PackRepackCache} for A/B attribution
     * of gbuffers GPU cost (q-0417 / q-0482).
     * <ul>
     *   <li>{@code host} (default): persistent {@code HOST_VISIBLE | HOST_COHERENT} vertex buffers (existing behavior).</li>
     *   <li>{@code off}: disables the persistent tier (intra-frame deduplication only).</li>
     *   <li>{@code device_local}: allocates persistent vertex buffers in {@code DEVICE_LOCAL} VRAM and uploads
     *       them via a deferred copy at the head of the next frame outside any render pass.</li>
     * </ul>
     */
    public static final String PERSISTENT_MODE_PROPERTY = "facet.pack.repackCachePersistent";

    enum PersistentMode {
        HOST_VISIBLE("host"),
        DISABLED("off"),
        DEVICE_LOCAL("device_local");

        private final String wireName;

        PersistentMode(String wireName) {
            this.wireName = wireName;
        }

        String wireName() {
            return wireName;
        }

        static PersistentMode parse(String raw) {
            if (raw == null) {
                return HOST_VISIBLE;
            }
            String norm = asciiTrim(raw).toLowerCase(Locale.ROOT);
            if (norm.isEmpty()) {
                return HOST_VISIBLE;
            }
            return switch (norm) {
                case "off", "false", "none", "disabled", "disable", "intra", "intra_only", "intra-only" -> DISABLED;
                case "device_local", "device-local", "devicelocal", "device", "vram" -> DEVICE_LOCAL;
                default -> HOST_VISIBLE;
            };
        }

        // Token whitespace is ASCII: String.trim would also strip control
        // pads and land a control-padded mode as canonical.
        private static String asciiTrim(String value) {
            int start = 0;
            int end = value.length();
            while (start < end && isAsciiWhitespace(value.charAt(start))) {
                start++;
            }
            while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
                end--;
            }
            return value.substring(start, end);
        }

        private static boolean isAsciiWhitespace(char c) {
            return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\u000c';
        }
    }

    static PersistentMode resolvePersistentMode() {
        String direct = System.getProperty(PERSISTENT_MODE_PROPERTY);
        if (direct != null && !direct.isEmpty()) {
            return PersistentMode.parse(direct);
        }
        return PersistentMode.parse(FacetDebugFlags.probeString(PERSISTENT_MODE_PROPERTY));
    }

    static String formatModeLine(PersistentMode mode) {
        return "[Facet] FACET_PACK_REPACK_CACHE_MODE mode=" + mode.wireName();
    }

    record Hit(long buffer, long offset, int vertexCount, boolean persistent) {
        Hit {
            // A hit is bound verbatim on every later lookup, so it must name a
            // real staged span: buffer 0 is VK_NULL_HANDLE, a negative offset
            // is outside any buffer, and producers refuse non-positive vertex
            // counts before recording. Refuse here instead of freezing an
            // unbindable entry into the intra-frame/persistent tables.
            if (buffer == 0L || offset < 0L || vertexCount <= 0) {
                throw new IllegalArgumentException(
                        "repack cache hit needs a non-zero buffer, non-negative offset"
                                + " and positive vertex count, got buffer=" + buffer
                                + " offset=" + offset + " vertexCount=" + vertexCount);
            }
        }
    }

    /**
     * Fast-hash lookup key. Equality verifies exact byte identity so hash collisions
     * never alias different vertex streams.
     */
    static final class CacheKey {
        /** Native-order heap word view for span equality: {@code memGetLong} reads
         * native order, so the heap side must assemble words the same way for word
         * equality to be byte equality on any platform. */
        private static final VarHandle LONG_NATIVE =
                MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.nativeOrder());

        int fastHash;
        int byteLength;
        int formatId;
        int drawMode;
        int entityId;
        int blockEntityId;
        int attrHash;
        List<PackVertexRepack.Attribute> attributes;
        float[] constColor;
        float[] constTex;
        float[] constLightmap;
        byte[] sourceBytes;
        // The direct-input form (H5, q-facet-v040-0892): a native span instead
        // of a heap array - sourceAddress != 0 (or byteLength == 0 with
        // spanBacked set) while sourceBytes == null. Only the reusable probe
        // key ever carries this form; snapshot() materializes the byte[] form
        // before a key is stored, so stored keys are always array-backed.
        long sourceAddress;
        boolean spanBacked;

        CacheKey() {
        }

        CacheKey(byte[] sourceBytes, int formatId, int drawMode, int entityId,
                 int blockEntityId, PackVertexRepack.DrawConstants constants,
                 List<PackVertexRepack.Attribute> attributes, int attrHash) {
            set(sourceBytes, formatId, drawMode, entityId, blockEntityId, constants, attributes, attrHash);
        }

        CacheKey(byte[] sourceBytes, int formatId, int drawMode, int entityId,
                 int blockEntityId,
                 float[] constColor, float[] constTex, float[] constLightmap,
                 List<PackVertexRepack.Attribute> attributes, int attrHash, int fastHash) {
            this.sourceBytes = sourceBytes;
            this.byteLength = sourceBytes.length;
            this.formatId = formatId;
            this.drawMode = drawMode;
            this.entityId = entityId;
            this.blockEntityId = blockEntityId;
            this.attrHash = attrHash;
            this.attributes = attributes;
            this.constColor = constColor;
            this.constTex = constTex;
            this.constLightmap = constLightmap;
            this.fastHash = fastHash;
        }

        void set(byte[] sourceBytes, int formatId, int drawMode, int entityId,
                 int blockEntityId, PackVertexRepack.DrawConstants constants,
                 List<PackVertexRepack.Attribute> attributes, int attrHash) {
            this.sourceBytes = sourceBytes;
            this.sourceAddress = 0L;
            this.spanBacked = false;
            this.byteLength = sourceBytes.length;
            this.formatId = formatId;
            this.drawMode = drawMode;
            this.entityId = entityId;
            this.blockEntityId = blockEntityId;
            this.attrHash = attrHash;
            this.attributes = attributes;
            this.constColor = constants != null ? constants.color() : null;
            this.constTex = constants != null ? constants.texCoord() : null;
            this.constLightmap = constants != null ? constants.lightmap() : null;
            this.fastHash = computeFastHash(sourceBytes, formatId, drawMode, entityId,
                    blockEntityId, this.constColor, this.constTex, this.constLightmap, attrHash);
        }

        /** The native-span twin of {@link #set}: identical key facts and hash. */
        void setSpan(long sourceAddress, int byteLength, int formatId, int drawMode,
                     int entityId, int blockEntityId, PackVertexRepack.DrawConstants constants,
                     List<PackVertexRepack.Attribute> attributes, int attrHash) {
            this.sourceBytes = null;
            this.sourceAddress = sourceAddress;
            this.spanBacked = true;
            this.byteLength = byteLength;
            this.formatId = formatId;
            this.drawMode = drawMode;
            this.entityId = entityId;
            this.blockEntityId = blockEntityId;
            this.attrHash = attrHash;
            this.attributes = attributes;
            this.constColor = constants != null ? constants.color() : null;
            this.constTex = constants != null ? constants.texCoord() : null;
            this.constLightmap = constants != null ? constants.lightmap() : null;
            this.fastHash = computeFastHashNative(sourceAddress, byteLength, formatId,
                    drawMode, entityId, blockEntityId, this.constColor, this.constTex,
                    this.constLightmap, attrHash);
        }

        CacheKey snapshot() {
            if (spanBacked) {
                // The one heap copy on the span path, paid only when a missed
                // probe's key is actually stored: the span aliases the capture
                // ring, whose bytes the next frame overwrites, so a stored key
                // must own its bytes exactly as a legacy payload key did.
                byte[] owned = new byte[byteLength];
                if (byteLength > 0) {
                    org.lwjgl.system.MemoryUtil.memByteBuffer(sourceAddress, byteLength)
                            .get(owned);
                }
                return new CacheKey(owned, formatId, drawMode, entityId, blockEntityId,
                        constColor, constTex, constLightmap, attributes, attrHash, fastHash);
            }
            return new CacheKey(sourceBytes, formatId, drawMode, entityId, blockEntityId,
                    constColor, constTex, constLightmap, attributes, attrHash, fastHash);
        }

        CacheKey copyForPersistence() {
            return new CacheKey(
                    Arrays.copyOf(sourceBytes, sourceBytes.length),
                    formatId, drawMode, entityId, blockEntityId,
                    new PackVertexRepack.DrawConstants(
                            constColor != null ? Arrays.copyOf(constColor, constColor.length) : null,
                            constTex != null ? Arrays.copyOf(constTex, constTex.length) : null,
                            constLightmap != null ? Arrays.copyOf(constLightmap, constLightmap.length) : null),
                    List.copyOf(attributes), attrHash);
        }

        @Override
        public int hashCode() {
            return fastHash;
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(otherMatch(o))) {
                return false;
            }
            CacheKey other = (CacheKey) o;
            if (this.sourceBytes != null && other.sourceBytes != null) {
                return Arrays.equals(this.sourceBytes, other.sourceBytes);
            }
            // Cross-form equality (span probe against a stored array key, or
            // the reverse): byte identity read in place, no copy either way.
            return spanBytesEqual(this, other);
        }

        private static boolean spanBytesEqual(CacheKey a, CacheKey b) {
            if (a.byteLength != b.byteLength) {
                return false;
            }
            // Whole words first (both sides read native order, so word
            // equality is byte equality), then the sub-word tail byte by
            // byte: a hit scans the whole payload, and this cross-form
            // probe runs per captured draw per frame, so the per-byte form
            // paid one memGetByte per payload byte on every repeat draw.
            int wordEnd = a.byteLength & ~7;
            for (int i = 0; i < wordEnd; i += 8) {
                if (a.wordAt(i) != b.wordAt(i)) {
                    return false;
                }
            }
            for (int i = wordEnd; i < a.byteLength; i++) {
                if (a.byteAt(i) != b.byteAt(i)) {
                    return false;
                }
            }
            return true;
        }

        private byte byteAt(int i) {
            return spanBacked
                    ? org.lwjgl.system.MemoryUtil.memGetByte(sourceAddress + i)
                    : sourceBytes[i];
        }

        /**
         * The eight bytes at {@code i} as one native-order word, whichever store backs
         * them; the caller keeps {@code i + 8} within {@code byteLength}. The span read
         * is unaligned (a capture ring entry starts at any offset), matching the
         * {@code PackGpuVertexRepack.DedupKey} word compare.
         */
        private long wordAt(int i) {
            return spanBacked
                    ? org.lwjgl.system.MemoryUtil.memGetLong(sourceAddress + i)
                    : (long) LONG_NATIVE.get(sourceBytes, i);
        }

        private boolean otherMatch(Object o) {
            if (!(o instanceof CacheKey other)) {
                return false;
            }
            return this.fastHash == other.fastHash
                    && this.byteLength == other.byteLength
                    && this.formatId == other.formatId
                    && this.drawMode == other.drawMode
                    && this.entityId == other.entityId
                    && this.blockEntityId == other.blockEntityId
                    && this.attrHash == other.attrHash
                    && floatArrayEquals(this.constColor, other.constColor)
                    && floatArrayEquals(this.constTex, other.constTex)
                    && floatArrayEquals(this.constLightmap, other.constLightmap)
                    && this.attributes.equals(other.attributes);
        }
    }

    private static final class PersistentEntry {
        final PackGpuBuffer buffer;
        final int vertexCount;
        final long byteSize;
        final Hit hit;

        // Only persistence-owned copies may be shared with intraFrame.
        final CacheKey ownedKey;
        long lastUsedFrame;

        PersistentEntry(CacheKey ownedKey, PackGpuBuffer buffer, int vertexCount, long byteSize,
                        long frameSerial) {
            this.lastUsedFrame = frameSerial;
            this.ownedKey = ownedKey;
            this.buffer = buffer;
            this.vertexCount = vertexCount;
            this.byteSize = byteSize;
            this.hit = new Hit(buffer.bufferHandle(), 0L, vertexCount, true);
        }
    }

    record RetiredBuffer(PackGpuBuffer buffer, long retiredAtFrame) {
    }

    private record PendingUpload(CacheKey ownedKey, PackGpuBuffer staging,
                                 PackGpuBuffer deviceBuffer, int vertexCount, long byteSize) {
    }

    private final VkPhysicalDevice physicalDevice;
    private final VkDevice device;
    private final int framesInFlight;
    private final int minPersistentVertices;
    private final long maxPersistentBytes;
    private final int maxPersistentEntries;
    private final PersistentMode persistentMode;

    private final Map<CacheKey, Hit> intraFrame = new HashMap<>(64);
    private final LinkedHashMap<CacheKey, PersistentEntry> persistent =
            new LinkedHashMap<>(64, 0.75f, true);
    private final List<RetiredBuffer> retired = new ArrayList<>();
    private final List<PendingUpload> pendingUploads = new ArrayList<>();
    private final Set<CacheKey> pendingUploadKeys = new HashSet<>();
    private final Map<List<PackVertexRepack.Attribute>, Integer> attrHashCache =
            new java.util.IdentityHashMap<>();
    /** Reusable mutable probe key for zero-allocation steady-state cache hits. */
    private final CacheKey probeKey = new CacheKey();
    // Two-hit cross-frame admission filter: only hashes observed on the immediately preceding
    // frame are promoted to persistent GPU buffers, preventing per-frame allocations on
    // dynamic streams (such as moving clouds).
    private IntOpenHashSet prevFrameHashes = new IntOpenHashSet(64);
    private IntOpenHashSet currFrameHashes = new IntOpenHashSet(64);

    private long persistentBytes;
    private long frameSerial;

    // Telemetry counters
    private long intraFrameHits;
    private long persistentHits;
    private long misses;
    private long evictions;
    private long deviceLocalUploads;

    PackRepackCache(VkPhysicalDevice physicalDevice, VkDevice device, int framesInFlight) {
        this(physicalDevice, device, framesInFlight,
                DEFAULT_MIN_PERSISTENT_VERTICES, DEFAULT_MAX_PERSISTENT_BYTES,
                DEFAULT_MAX_PERSISTENT_ENTRIES, resolvePersistentMode());
    }

    PackRepackCache(VkPhysicalDevice physicalDevice, VkDevice device, int framesInFlight,
                    int minPersistentVertices, long maxPersistentBytes, int maxPersistentEntries) {
        this(physicalDevice, device, framesInFlight, minPersistentVertices, maxPersistentBytes,
                maxPersistentEntries, resolvePersistentMode());
    }

    PackRepackCache(VkPhysicalDevice physicalDevice, VkDevice device, int framesInFlight,
                    int minPersistentVertices, long maxPersistentBytes, int maxPersistentEntries,
                    PersistentMode persistentMode) {
        this.physicalDevice = physicalDevice;
        this.device = device;
        this.framesInFlight = Math.max(1, framesInFlight);
        this.minPersistentVertices = minPersistentVertices;
        this.maxPersistentBytes = maxPersistentBytes;
        this.maxPersistentEntries = maxPersistentEntries;
        this.persistentMode = persistentMode != null ? persistentMode : PersistentMode.HOST_VISIBLE;
        if (this.persistentMode != PersistentMode.HOST_VISIBLE) {
            System.out.println(formatModeLine(this.persistentMode));
        }
    }

    void beginFrame() {
        frameSerial++;
        intraFrame.clear();
        IntOpenHashSet tmp = prevFrameHashes;
        prevFrameHashes = currFrameHashes;
        tmp.clear();
        currFrameHashes = tmp;
        sweepRetiredBuffers(retired, frameSerial, framesInFlight,
                PackRepackCache::closeRetiredBuffer);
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

    private int resolveAttrHash(List<PackVertexRepack.Attribute> attributes) {
        Integer cachedHash = attrHashCache.get(attributes);
        if (cachedHash != null) {
            return cachedHash;
        }
        int attrHash = attributes.hashCode();
        attrHashCache.put(attributes, attrHash);
        return attrHash;
    }

    CacheKey buildKey(byte[] sourceBytes, int formatId, int drawMode, int entityId,
                      int blockEntityId, PackVertexRepack.DrawConstants constants,
                      List<PackVertexRepack.Attribute> attributes) {
        return new CacheKey(sourceBytes, formatId, drawMode, entityId, blockEntityId,
                constants, attributes, resolveAttrHash(attributes));
    }

    /**
     * Zero-allocation lookup using the cache's reusable probe key. On a cache miss,
     * callers that subsequently insert into the cache must materialize an owned key
     * via {@link #materializeProbeKey()}.
     */
    Hit lookupProbe(byte[] sourceBytes, int formatId, int drawMode, int entityId,
                    int blockEntityId, PackVertexRepack.DrawConstants constants,
                    List<PackVertexRepack.Attribute> attributes) {
        probeKey.set(sourceBytes, formatId, drawMode, entityId, blockEntityId,
                constants, attributes, resolveAttrHash(attributes));
        Hit intra = intraFrame.get(probeKey);
        if (intra != null) {
            intraFrameHits++;
            return intra;
        }
        if (persistentMode != PersistentMode.DISABLED) {
            PersistentEntry entry = persistent.get(probeKey);
            if (entry != null) {
                persistentHits++;
                entry.lastUsedFrame = frameSerial;
                intraFrame.put(entry.ownedKey, entry.hit);
                return entry.hit;
            }
        }
        misses++;
        return null;
    }

    CacheKey materializeProbeKey() {
        return probeKey.snapshot();
    }

    /**
     * The direct-input twin of {@link #lookupProbe(byte[], int, int, int,
     * PackVertexRepack.DrawConstants, List)}: the source is a native span (a
     * capture ring entry) probed in place, so a ring-backed draw pays no heap
     * copy of its vertices on a cache hit or miss alike (H5, q-facet-v040-0892).
     * On a miss the caller materializes the owned key through
     * {@link #materializeProbeKey()} as with the array form.
     */
    Hit lookupProbe(MemorySegment source, int formatId, int drawMode, int entityId,
                    int blockEntityId, PackVertexRepack.DrawConstants constants,
                    List<PackVertexRepack.Attribute> attributes) {
        probeKey.setSpan(source.address(), (int) source.byteSize(), formatId, drawMode,
                entityId, blockEntityId, constants, attributes, resolveAttrHash(attributes));
        Hit intra = intraFrame.get(probeKey);
        if (intra != null) {
            intraFrameHits++;
            return intra;
        }
        if (persistentMode != PersistentMode.DISABLED) {
            PersistentEntry entry = persistent.get(probeKey);
            if (entry != null) {
                persistentHits++;
                entry.lastUsedFrame = frameSerial;
                intraFrame.put(entry.ownedKey, entry.hit);
                return entry.hit;
            }
        }
        misses++;
        return null;
    }

    Hit lookup(CacheKey key) {
        Hit intra = intraFrame.get(key);
        if (intra != null) {
            intraFrameHits++;
            return intra;
        }
        if (persistentMode != PersistentMode.DISABLED) {
            PersistentEntry entry = persistent.get(key);
            if (entry != null) {
                persistentHits++;
                entry.lastUsedFrame = frameSerial;
                intraFrame.put(key, entry.hit);
                return entry.hit;
            }
        }
        misses++;
        return null;
    }

    void recordIntraFrame(CacheKey key, long buffer, long offset, int vertexCount) {
        intraFrame.put(key, new Hit(buffer, offset, vertexCount, false));
    }

    /**
     * Attempts to allocate a persistent GPU buffer for a newly repacked draw so subsequent
     * frames can bind it directly. Returns the allocated buffer's mapped segment (and records
     * the entry in both caches) when eligible, or null when the caller should use the
     * per-frame staging chain instead - also when the cache is full of entries still in use.
     */
    Hit storePersistentIfAdmitted(CacheKey key, int expandedVertexCount, long byteSize,
                                  MemorySegment repackedSource) {
        if (persistentMode == PersistentMode.DISABLED
                || expandedVertexCount < minPersistentVertices) {
            // Below the persistent floor storePersistent refuses
            // unconditionally, so the two-hit admission probes are dead work
            // for this draw - and its hash in the current-frame set could
            // seed next-frame admission for an unrelated eligible draw that
            // shares the fast hash. Eligible draws keep the filter as-is.
            return null;
        }
        boolean admitted = prevFrameHashes.contains(key.fastHash);
        currFrameHashes.add(key.fastHash);
        if (!admitted) {
            return null;
        }
        return storePersistent(key, expandedVertexCount, byteSize, repackedSource);
    }

    Hit storePersistent(CacheKey key, int expandedVertexCount, long byteSize,
                        MemorySegment repackedSource) {
        if (persistentMode == PersistentMode.DISABLED
                || physicalDevice == null || device == null
                || expandedVertexCount < minPersistentVertices
                || byteSize <= 0L
                || byteSize > maxPersistentBytes / 2L) {
            return null;
        }
        if (persistentMode == PersistentMode.DEVICE_LOCAL) {
            if (pendingUploadKeys.contains(key) || !evictIdleToFit(byteSize)) {
                return null;
            }
            PackGpuBuffer staging = new PackGpuBuffer(physicalDevice, device,
                    byteSize, PackGpuBuffer.USAGE_TRANSFER_SRC);
            MemorySegment.copy(repackedSource, 0L, staging.mapped(), 0L, byteSize);
            PackGpuBuffer deviceBuf = PackGpuBuffer.deviceLocal(physicalDevice, device,
                    byteSize, PackGpuBuffer.USAGE_VERTEX);
            CacheKey ownedKey = key.copyForPersistence();
            pendingUploads.add(new PendingUpload(ownedKey, staging, deviceBuf, expandedVertexCount, byteSize));
            pendingUploadKeys.add(ownedKey);
            // Caller uses the current frame's staged span for this frame; the DEVICE_LOCAL
            // buffer becomes visible in persistent at the head of the next frame after copy.
            return null;
        }
        if (!evictIdleToFit(byteSize)) {
            return null;
        }
        PackGpuBuffer gpuBuffer = new PackGpuBuffer(physicalDevice, device,
                byteSize, PackGpuBuffer.USAGE_VERTEX);
        MemorySegment.copy(repackedSource, 0L, gpuBuffer.mapped(), 0L, byteSize);
        CacheKey ownedKey = key.copyForPersistence();
        PersistentEntry entry = new PersistentEntry(ownedKey, gpuBuffer, expandedVertexCount, byteSize,
                frameSerial);
        PersistentEntry prev = persistent.put(ownedKey, entry);
        if (prev != null) {
            persistentBytes -= prev.byteSize;
            retired.add(new RetiredBuffer(prev.buffer, frameSerial));
        }
        persistentBytes += byteSize;
        intraFrame.put(ownedKey, entry.hit);
        return entry.hit;
    }

    /**
     * Flushes deferred {@code DEVICE_LOCAL} persistent buffer uploads outside any render pass,
     * followed by a single {@code COPY -> VERTEX_ATTRIBUTE_INPUT} barrier. No-op in the default
     * {@link PersistentMode#HOST_VISIBLE} and {@link PersistentMode#DISABLED} modes.
     */
    void flushPendingUploads(VkCommandBuffer cmd) {
        if (pendingUploads.isEmpty()) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkBufferCopy.Buffer region = VkBufferCopy.calloc(1, stack);
            for (int i = 0; i < pendingUploads.size(); i++) {
                PendingUpload u = pendingUploads.get(i);
                region.get(0).srcOffset(0L).dstOffset(0L).size(u.byteSize());
                vkCmdCopyBuffer(cmd, u.staging().bufferHandle(), u.deviceBuffer().bufferHandle(), region);
                retired.add(new RetiredBuffer(u.staging(), frameSerial));
                if (!evictIdleToFit(u.byteSize())) {
                    // Admitted beside others that took the remaining room; the copy above still names the buffer.
                    retired.add(new RetiredBuffer(u.deviceBuffer(), frameSerial));
                    continue;
                }
                PersistentEntry entry = new PersistentEntry(u.ownedKey(), u.deviceBuffer(), u.vertexCount(),
                        u.byteSize(), frameSerial);
                PersistentEntry prev = persistent.put(u.ownedKey(), entry);
                if (prev != null) {
                    persistentBytes -= prev.byteSize;
                    retired.add(new RetiredBuffer(prev.buffer, frameSerial));
                }
                persistentBytes += u.byteSize();
                deviceLocalUploads++;
            }
            VkMemoryBarrier2.Buffer barrier = VkMemoryBarrier2.calloc(1, stack);
            barrier.get(0)
                    .sType$Default()
                    .srcStageMask(VK_PIPELINE_STAGE_2_COPY_BIT)
                    .srcAccessMask(VK_ACCESS_2_TRANSFER_WRITE_BIT)
                    .dstStageMask(VK_PIPELINE_STAGE_2_VERTEX_ATTRIBUTE_INPUT_BIT)
                    .dstAccessMask(VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT);
            VkDependencyInfo dep = VkDependencyInfo.calloc(stack)
                    .sType$Default()
                    .pMemoryBarriers(barrier);
            vkCmdPipelineBarrier2(cmd, dep);
            org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();
        } finally {
            pendingUploads.clear();
            pendingUploadKeys.clear();
        }
    }

    /**
     * Evicts entries idle for more than {@link #EVICTION_IDLE_FRAMES} frames, oldest first, until the new one fits.
     *
     * @return whether it fits; if not, the entries still in use stay and the draw takes the per-frame staging chain
     */
    private boolean evictIdleToFit(long neededBytes) {
        var it = persistent.entrySet().iterator();
        while (it.hasNext()
                && (persistentBytes + neededBytes > maxPersistentBytes
                || persistent.size() >= maxPersistentEntries)) {
            var oldest = it.next();
            if (frameSerial - oldest.getValue().lastUsedFrame <= EVICTION_IDLE_FRAMES) {
                return false;
            }
            it.remove();
            persistentBytes -= oldest.getValue().byteSize;
            retired.add(new RetiredBuffer(oldest.getValue().buffer, frameSerial));
            evictions++;
        }
        return persistentBytes + neededBytes <= maxPersistentBytes && persistent.size() < maxPersistentEntries;
    }

    long intraFrameHits() {
        return intraFrameHits;
    }

    long persistentHits() {
        return persistentHits;
    }

    long misses() {
        return misses;
    }

    long evictions() {
        return evictions;
    }

    PersistentMode persistentMode() {
        return persistentMode;
    }

    long deviceLocalUploads() {
        return deviceLocalUploads;
    }

    int pendingUploadCount() {
        return pendingUploads.size();
    }

    /** Distinct admission hashes recorded this frame (two-hit filter census). */
    int admissionHashesThisFrame() {
        return currFrameHashes.size();
    }

    @Override
    public void close() {
        intraFrame.clear();
        for (PendingUpload u : pendingUploads) {
            u.staging().close();
            u.deviceBuffer().close();
        }
        pendingUploads.clear();
        pendingUploadKeys.clear();
        for (PersistentEntry entry : persistent.values()) {
            entry.buffer.close();
        }
        persistent.clear();
        persistentBytes = 0L;
        for (RetiredBuffer r : retired) {
            r.buffer().close();
        }
        retired.clear();
    }

    /**
     * Fast O(1) sampled 64-bit-folded hash over head, middle, and tail of {@code bytes}
     * plus metadata. Full byte equality is still checked in {@link CacheKey#equals(Object)}.
     */
    static int computeFastHash(byte[] bytes, int formatId, int drawMode, int entityId,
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
            // Sample up to 64 bytes at start, 32 bytes at mid, and 32 bytes at end.
            h = hashSlice(h, bytes, 0, Math.min(len, 64));
            if (len > 96) {
                int mid = (len >>> 1) - 16;
                h = hashSlice(h, bytes, mid, 32);
                h = hashSlice(h, bytes, len - 32, 32);
            } else if (len > 64) {
                h = hashSlice(h, bytes, 64, len - 64);
            }
        }
        return (int) (h ^ (h >>> 32));
    }

    /**
     * The native-span twin of {@link #computeFastHash}: identical mixing and
     * identical slice sampling over a capture ring span, so a ring-backed draw
     * and a heap-backed draw over the same bytes hash to the same key. The
     * sampled words are assembled byte by byte in little-endian order - the
     * same words the array form composes - so the equality is by construction,
     * not by platform byte order.
     */
    static int computeFastHashNative(long address, int byteLength, int formatId,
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
                int mid = (len >>> 1) - 16;
                h = hashSliceNative(h, address, mid, 32);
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
            h = mix(h ^ ((long) org.lwjgl.system.MemoryUtil.memGetByte(address + i) & 0xFFL));
            i++;
        }
        return h;
    }

    private static long hashSlice(long h, byte[] b, int off, int count) {
        int end = off + count;
        int i = off;
        while (i + 8 <= end) {
            long word = ((long) b[i] & 0xFFL)
                    | (((long) b[i + 1] & 0xFFL) << 8)
                    | (((long) b[i + 2] & 0xFFL) << 16)
                    | (((long) b[i + 3] & 0xFFL) << 24)
                    | (((long) b[i + 4] & 0xFFL) << 32)
                    | (((long) b[i + 5] & 0xFFL) << 40)
                    | (((long) b[i + 6] & 0xFFL) << 48)
                    | (((long) b[i + 7] & 0xFFL) << 56);
            h = mix(h ^ word);
            i += 8;
        }
        while (i < end) {
            h = mix(h ^ ((long) b[i] & 0xFFL));
            i++;
        }
        return h;
    }

    private static long mixFloats(long h, float[] arr) {
        if (arr == null) {
            return mix(h ^ 0x55AA55AAL);
        }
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
        if (a == b) {
            return true;
        }
        if (a == null || b == null || a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (Float.floatToRawIntBits(a[i]) != Float.floatToRawIntBits(b[i])) {
                return false;
            }
        }
        return true;
    }
}
