package org.soutalab.facet.vulkan.terrain.lane1;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * A first-fit sub-allocator over one fixed byte range of a resident slab (design V040-FINAL-PLAN
 * section 2.1, Lane 1): the terrain store carves its axis, general and auxiliary regions out of
 * slab memory with this ledger, so a {@code SectionDesc}'s offsets are stable for the section's
 * whole residency. Frees are timeline-deferred - a range handed back while a submission may still
 * read it becomes reusable only once {@link #collectCompleted(long)} proves the GPU passed the
 * release's timeline value, the same rule the HAL slab allocator lives by.
 * <p>
 * The free runs live in an offset-ordered map (offset to size): first fit is a scan in offset
 * order exactly as the run list before it, but insertion, removal and neighbour coalescing are
 * logarithmic instead of a linear scan plus an array shift per operation (earlyS7 rank 4).
 * <p>
 * Pure ledger: no memory, no Vulkan. Thread confinement is the caller's (the store synchronizes).
 */
public final class SlabRegion {

    private final long capacity;
    private final TreeMap<Long, Long> freeRuns = new TreeMap<>(); // offset -> size, ordered by offset
    private final List<long[]> pendingFrees = new ArrayList<>(); // [offset, size, timelineValue]
    private long usedBytes;

    public SlabRegion(long capacityBytes) {
        if (capacityBytes <= 0L) {
            throw new IllegalArgumentException("capacity must be positive, was " + capacityBytes);
        }
        this.capacity = capacityBytes;
        this.freeRuns.put(0L, capacityBytes);
    }

    public long capacity() {
        return capacity;
    }

    public long usedBytes() {
        return usedBytes;
    }

    public long freeBytes() {
        long free = 0L;
        for (Long size : freeRuns.values()) {
            free += size.longValue();
        }
        return free;
    }

    /**
     * Allocates {@code sizeBytes} aligned to {@code alignment}; returns the offset, or -1 when
     * no run fits. The alignment need not be a power of two: the general slab's record stride is
     * 84 since the GeneralQuad shade word, and section ranges must start on a record boundary.
     */
    public long allocate(long sizeBytes, long alignment) {
        if (sizeBytes <= 0L) {
            throw new IllegalArgumentException("sizeBytes must be positive, was " + sizeBytes);
        }
        if (alignment < 1L) {
            throw new IllegalArgumentException("alignment must be positive, was " + alignment);
        }
        // First fit in offset order. The scan itself never mutates the map: the winning
        // run is taken out only after the scan has settled on it, so no entry copy is
        // needed to iterate safely.
        long fitOffset = -1L;
        long fitStart = 0L;
        long fitEnd = 0L;
        long fitRunEnd = 0L;
        for (Map.Entry<Long, Long> run : freeRuns.entrySet()) {
            long runOffset = run.getKey().longValue();
            long runEnd = runOffset + run.getValue().longValue();
            long start = alignUp(runOffset, alignment);
            long end = start + sizeBytes;
            if (end > runEnd) {
                continue;
            }
            fitOffset = runOffset;
            fitStart = start;
            fitEnd = end;
            fitRunEnd = runEnd;
            break;
        }
        if (fitOffset < 0L) {
            return -1L;
        }
        freeRuns.remove(fitOffset);
        if (fitStart > fitOffset) {
            insertRun(fitOffset, fitStart - fitOffset);
        }
        if (fitEnd < fitRunEnd) {
            insertRun(fitEnd, fitRunEnd - fitEnd);
        }
        usedBytes += sizeBytes;
        return fitStart;
    }

    /** Defers the return of a range until the completion currency passes {@code timelineValue}. */
    public void releaseDeferred(long offset, long sizeBytes, long timelineValue) {
        if (offset < 0L || sizeBytes <= 0L || offset + sizeBytes > capacity) {
            throw new IllegalArgumentException("release range [" + offset + ", +" + sizeBytes
                    + ") is outside the region of " + capacity + " bytes");
        }
        pendingFrees.add(new long[]{offset, sizeBytes, timelineValue});
    }

    /** Makes every deferred release whose timeline value has completed reusable, coalescing neighbours. */
    public void collectCompleted(long completedTimelineValue) {
        // The pending list is a bag (its order carries no meaning - each release is
        // independent and insertRun coalesces by offset), so a completed entry is
        // removed by swapping the tail into its slot instead of shifting the list.
        for (int i = pendingFrees.size() - 1; i >= 0; i--) {
            long[] pending = pendingFrees.get(i);
            if (pending[2] <= completedTimelineValue) {
                int last = pendingFrees.size() - 1;
                pendingFrees.set(i, pendingFrees.get(last));
                pendingFrees.remove(last);
                usedBytes -= pending[1];
                insertRun(pending[0], pending[1]);
            }
        }
    }

    public int pendingFreeCount() {
        return pendingFrees.size();
    }

    private void insertRun(long offset, long size) {
        // Coalesce with the following run.
        Map.Entry<Long, Long> following = freeRuns.ceilingEntry(offset);
        if (following != null && offset + size == following.getKey().longValue()) {
            size += following.getValue().longValue();
            freeRuns.remove(following.getKey());
        }
        // Coalesce with the preceding run.
        Map.Entry<Long, Long> preceding = freeRuns.lowerEntry(offset);
        if (preceding != null
                && preceding.getKey().longValue() + preceding.getValue().longValue() == offset) {
            freeRuns.put(preceding.getKey(), preceding.getValue().longValue() + size);
            return;
        }
        freeRuns.put(offset, size);
    }

    /** Rounds {@code value} up to a multiple of {@code alignment} (the division form: any positive alignment). */
    private static long alignUp(long value, long alignment) {
        return ((value + alignment - 1L) / alignment) * alignment;
    }
}
