package org.soutalab.facet.vulkan.terrain.lane1;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Everything Culling CPU-side coordinator for shared Hi-Z occlusion results across Lane 1 sections
 * and Lane 2 entities / block entities (ledger R-19 / R-173).
 *
 * <p>Zero-stall design: GPU compute writes 1-bit-per-item visibility masks into per-frame-slot
 * host-visible buffers during {@code recordCullDispatch}. Results are drained only when the same
 * frame slot returns after {@code FrameSubmissionScheduler} has already waited on its fence, so
 * CPU readback never stalls the GPU.
 *
 * <p>Conservatism guarantees:
 * <ul>
 *   <li>Hysteresis: an item is reported occluded only after {@link #OCCLUDE_HYSTERESIS} consecutive
 *       occluded GPU verdicts; any single visible verdict or camera guard ({@code hiZGuarded})
 *       immediately resets occlusion state to visible.
 *   <li>Velocity padding: queued AABBs are expanded by {@code 0.5 + max(|v|) * 3.0} blocks so fast
 *       entities emerging from behind walls over the 2-frame async pipeline are not popped.
 *   <li>Hard exemptions: boxes within {@link #NEAR_CAMERA_EXEMPT_BLOCKS} blocks of the camera,
 *       sections within 1 section of the camera, infinite/non-finite boxes, and boxes larger than
 *       {@link #MAX_BOX_EXTENT} blocks on any axis are always visible.
 * </ul>
 */
public final class OcclusionCullManager {

    /** Maximum number of individual Lane 2 AABBs tested per frame in one GPU compute dispatch. */
    public static final int MAX_OCCLUSION_BOXES = 4096;
    /** Byte size of one box query (vec4 minPos + vec4 maxPos). */
    public static final int BOX_RECORD_BYTES = 32;
    /** Total byte size of the per-slot box query SSBO. */
    public static final long BOX_BUFFER_BYTES = (long) MAX_OCCLUSION_BOXES * BOX_RECORD_BYTES;
    /** Total byte size of the per-slot box visibility bitset SSBO (1 bit per box, 4B aligned). */
    public static final long BOX_BITS_BYTES = ((long) MAX_OCCLUSION_BOXES / 32L) * Integer.BYTES;
    /** Consecutive occluded GPU verdicts required before CPU skips rendering an item. */
    public static final int OCCLUDE_HYSTERESIS = 2;
    /** Camera-proximity exemption radius in blocks for individual boxes. */
    public static final double NEAR_CAMERA_EXEMPT_BLOCKS = 6.0;
    private static final double NEAR_CAMERA_EXEMPT_SQ =
            NEAR_CAMERA_EXEMPT_BLOCKS * NEAR_CAMERA_EXEMPT_BLOCKS;
    /** Any box larger than this on any axis is exempt (bosses, beacons, large multiblocks). */
    public static final double MAX_BOX_EXTENT = 32.0;
    private static final double BASE_AABB_MARGIN = 0.5;
    private static final double VELOCITY_LEAD_FRAMES = 3.0;
    private static final byte MAX_STREAK = 8;
    private static final long BOX_TTL_FRAMES = 128L;
    private static final long PRUNE_INTERVAL_FRAMES = 64L;

    private final Long2ByteOpenHashMap sectionOccludedStreak = new Long2ByteOpenHashMap();
    private final Long2ByteOpenHashMap boxOccludedStreak = new Long2ByteOpenHashMap();
    private final Long2LongOpenHashMap boxLastSeenFrame = new Long2LongOpenHashMap();

    // Pending individual AABB queries gathered on the render thread for the next cull dispatch.
    private final long[] pendingKeys = new long[MAX_OCCLUSION_BOXES];
    private final double[] pendingBounds = new double[MAX_OCCLUSION_BOXES * 6];
    private int pendingCount;

    private long currentFrameId;
    private double camX;
    private double camY;
    private double camZ;
    private int camSectionX;
    private int camSectionY;
    private int camSectionZ;
    private boolean occlusionActive;

    public OcclusionCullManager() {
        sectionOccludedStreak.defaultReturnValue((byte) 0);
        boxOccludedStreak.defaultReturnValue((byte) 0);
        boxLastSeenFrame.defaultReturnValue(Long.MIN_VALUE);
    }

    /** Packs section coordinates into a 64-bit key (21 bits each signed). */
    public static long sectionKey(int sx, int sy, int sz) {
        return ((long) (sx & 0x1FFFFF) << 42)
                | ((long) (sy & 0x1FFFFF) << 21)
                | (sz & 0x1FFFFFL);
    }

    /**
     * Advances frame state. When {@code hiZActive} is false or {@code hiZGuarded} fired (teleport,
     * FOV jump, resize), all occlusion streaks are cleared so nothing can stay spuriously culled.
     */
    public void onFrameBegin(long frameId, boolean hiZActive, boolean hiZGuarded,
                             double camX, double camY, double camZ) {
        this.currentFrameId = frameId;
        this.camX = camX;
        this.camY = camY;
        this.camZ = camZ;
        this.camSectionX = Math.floorDiv((int) Math.floor(camX), 16);
        this.camSectionY = Math.floorDiv((int) Math.floor(camY), 16);
        this.camSectionZ = Math.floorDiv((int) Math.floor(camZ), 16);
        this.occlusionActive = hiZActive && !hiZGuarded;
        if (!this.occlusionActive) {
            sectionOccludedStreak.clear();
            boxOccludedStreak.clear();
            boxLastSeenFrame.clear();
            pendingCount = 0;
        } else if ((frameId % PRUNE_INTERVAL_FRAMES) == 0L && !boxLastSeenFrame.isEmpty()) {
            ObjectIterator<Long2LongMap.Entry> it = boxLastSeenFrame.long2LongEntrySet().fastIterator();
            while (it.hasNext()) {
                Long2LongMap.Entry entry = it.next();
                if (frameId - entry.getLongValue() > BOX_TTL_FRAMES) {
                    boxOccludedStreak.remove(entry.getLongKey());
                    it.remove();
                }
            }
        }
    }

    /** Removes occlusion streak for an unloaded/removed section. */
    public void removeSection(int sx, int sy, int sz) {
        sectionOccludedStreak.remove(sectionKey(sx, sy, sz));
    }

    /** Clears all cached occlusion state on world change. */
    public void clearWorld() {
        sectionOccludedStreak.clear();
        boxOccludedStreak.clear();
        boxLastSeenFrame.clear();
        pendingCount = 0;
        occlusionActive = false;
    }

    /**
     * Drains section visibility bits written by a previously completed {@code CULL_COMPUTE}
     * dispatch on the now-reused frame slot.
     */
    public void drainSectionVisibility(MemorySegment visibleBits, long[] slotSectionKeys, int count) {
        if (!occlusionActive || visibleBits == null || slotSectionKeys == null || count <= 0) {
            return;
        }
        int limit = Math.min(count, slotSectionKeys.length);
        for (int i = 0; i < limit; i++) {
            int word = visibleBits.get(ValueLayout.JAVA_INT, (long) (i >>> 5) * Integer.BYTES);
            boolean visible = (word & (1 << (i & 31))) != 0;
            long key = slotSectionKeys[i];
            if (visible) {
                sectionOccludedStreak.remove(key);
            } else {
                byte prev = sectionOccludedStreak.get(key);
                if (prev < MAX_STREAK) {
                    sectionOccludedStreak.put(key, (byte) (prev + 1));
                }
            }
        }
    }

    /**
     * Drains individual box visibility bits written by a previously completed
     * {@code OCCLUSION_BOX_COMPUTE} dispatch on the now-reused frame slot.
     */
    public void drainBoxVisibility(MemorySegment boxVisibleBits, long[] slotBoxKeys, int count) {
        if (!occlusionActive || boxVisibleBits == null || slotBoxKeys == null || count <= 0) {
            return;
        }
        int limit = Math.min(count, slotBoxKeys.length);
        for (int i = 0; i < limit; i++) {
            int word = boxVisibleBits.get(ValueLayout.JAVA_INT, (long) (i >>> 5) * Integer.BYTES);
            boolean visible = (word & (1 << (i & 31))) != 0;
            long key = slotBoxKeys[i];
            if (visible) {
                boxOccludedStreak.remove(key);
            } else {
                byte prev = boxOccludedStreak.get(key);
                if (prev < MAX_STREAK) {
                    boxOccludedStreak.put(key, (byte) (prev + 1));
                }
            }
        }
    }

    /**
     * Whether a section should be considered visible for coarse Lane 2 block-entity / entity
     * skipping. Sections adjacent to the camera are unconditionally exempt.
     */
    public boolean isSectionVisible(int sx, int sy, int sz) {
        if (!occlusionActive) {
            return true;
        }
        if (Math.abs(sx - camSectionX) <= 1
                && Math.abs(sy - camSectionY) <= 1
                && Math.abs(sz - camSectionZ) <= 1) {
            return true;
        }
        return sectionOccludedStreak.get(sectionKey(sx, sy, sz)) < OCCLUDE_HYSTERESIS;
    }

    /**
     * Queries whether an individual Lane 2 entity or block entity should be rendered this frame
     * and enqueues its velocity-padded AABB for the next GPU Hi-Z batch test (with temporal
     * staggering for already-occluded objects).
     */
    public boolean queryBoxVisible(long objectKey,
                                   double minX, double minY, double minZ,
                                   double maxX, double maxY, double maxZ,
                                   double vx, double vy, double vz) {
        if (!occlusionActive) {
            return true;
        }
        if (!Double.isFinite(minX) || !Double.isFinite(minY) || !Double.isFinite(minZ)
                || !Double.isFinite(maxX) || !Double.isFinite(maxY) || !Double.isFinite(maxZ)) {
            return true;
        }
        double sizeX = maxX - minX;
        double sizeY = maxY - minY;
        double sizeZ = maxZ - minZ;
        if (sizeX <= 0.0 || sizeY <= 0.0 || sizeZ <= 0.0
                || sizeX > MAX_BOX_EXTENT || sizeY > MAX_BOX_EXTENT || sizeZ > MAX_BOX_EXTENT) {
            return true;
        }
        // Camera proximity exemption (distance from camera to AABB).
        double dx = Math.max(0.0, Math.max(minX - camX, camX - maxX));
        double dy = Math.max(0.0, Math.max(minY - camY, camY - maxY));
        double dz = Math.max(0.0, Math.max(minZ - camZ, camZ - maxZ));
        if (dx * dx + dy * dy + dz * dz <= NEAR_CAMERA_EXEMPT_SQ) {
            boxOccludedStreak.remove(objectKey);
            boxLastSeenFrame.remove(objectKey);
            return true;
        }
        long prevSeen = boxLastSeenFrame.put(objectKey, currentFrameId);
        byte streak = boxOccludedStreak.get(objectKey);
        boolean occluded = streak >= OCCLUDE_HYSTERESIS;
        if (prevSeen == currentFrameId && currentFrameId != Long.MIN_VALUE) {
            // Already queried/enqueued this frame (e.g. render pass 0 -> pass 1); avoid duplicate
            // GPU tests that would double-increment boxOccludedStreak and break hysteresis.
            return !occluded;
        }
        // Temporal staggering: already-occluded objects retest every other frame based on key parity;
        // visible objects retest every frame to catch newly occluded items quickly.
        boolean shouldEnqueue = !occluded || (((currentFrameId ^ objectKey) & 1L) == 0L);
        if (shouldEnqueue && pendingCount < MAX_OCCLUSION_BOXES) {
            double speed = Math.max(Math.abs(vx), Math.max(Math.abs(vy), Math.abs(vz)));
            if (!Double.isFinite(speed)) {
                speed = 0.0;
            }
            double pad = BASE_AABB_MARGIN + Math.min(speed * VELOCITY_LEAD_FRAMES, 8.0);
            int idx = pendingCount++;
            pendingKeys[idx] = objectKey;
            int base = idx * 6;
            pendingBounds[base] = minX - pad;
            pendingBounds[base + 1] = minY - pad;
            pendingBounds[base + 2] = minZ - pad;
            pendingBounds[base + 3] = maxX + pad;
            pendingBounds[base + 4] = maxY + pad;
            pendingBounds[base + 5] = maxZ + pad;
        }
        return !occluded;
    }

    /**
     * Stages all pending box queries into the slot's host-visible SSBO as previous-camera-relative
     * float4 pairs and clears the pending queue. Returns the number of staged boxes.
     */
    public int stageBoxQueries(MemorySegment dstBoxes, long[] outSlotKeys,
                               double prevCamX, double prevCamY, double prevCamZ) {
        int count = pendingCount;
        pendingCount = 0;
        if (count <= 0 || !occlusionActive) {
            return 0;
        }
        for (int i = 0; i < count; i++) {
            outSlotKeys[i] = pendingKeys[i];
            int b = i * 6;
            long off = (long) i * BOX_RECORD_BYTES;
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off, (float) (pendingBounds[b] - prevCamX));
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off + 4L, (float) (pendingBounds[b + 1] - prevCamY));
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off + 8L, (float) (pendingBounds[b + 2] - prevCamZ));
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off + 12L, 0.0f);
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off + 16L, (float) (pendingBounds[b + 3] - prevCamX));
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off + 20L, (float) (pendingBounds[b + 4] - prevCamY));
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off + 24L, (float) (pendingBounds[b + 5] - prevCamZ));
            dstBoxes.set(ValueLayout.JAVA_FLOAT, off + 28L, 0.0f);
        }
        return count;
    }

    public boolean isOcclusionActive() {
        return occlusionActive;
    }

    public int pendingBoxCount() {
        return pendingCount;
    }
}
