package org.soutalab.facet.vulkan;

/**
 * Issue #1878 instrument (PREREG-1878-SUBMITSEAT, instrument 2): the most recent
 * {@value #CAPACITY} batches accepted by {@code VulkanContext.submitBatch}, held as
 * (serial, timelineValue, nanoTime) triples in submission order. When a later batch
 * fails and is abandoned, the ring is printed as {@code FACET_LAST_ACCEPTED_BATCHES}:
 * the gap between the last accepted serial it holds and the failed batch's serial is
 * the range of graphics submissions that can hold the fault. Record-only: nothing in
 * the submit path reads the ring, so recording cannot change behaviour.
 */
final class AcceptedBatchRing {
    static final int CAPACITY = 64;

    private final long[] serials = new long[CAPACITY];
    private final long[] timelineValues = new long[CAPACITY];
    private final long[] nanos = new long[CAPACITY];
    private int head;
    private int size;

    void record(long serial, long timelineValue, long nanoTime) {
        this.serials[this.head] = serial;
        this.timelineValues[this.head] = timelineValue;
        this.nanos[this.head] = nanoTime;
        this.head = (this.head + 1) % CAPACITY;
        if (this.size < CAPACITY) {
            this.size++;
        }
    }

    int size() {
        return this.size;
    }

    /** The most recently accepted batch's serial, or -1 while nothing was accepted. */
    long lastSerial() {
        return this.size == 0 ? -1L : this.serials[(this.head + CAPACITY - 1) % CAPACITY];
    }

    /** Renders the ring oldest-first as one {@code FACET_LAST_ACCEPTED_BATCHES} line body. */
    String format() {
        StringBuilder out = new StringBuilder("FACET_LAST_ACCEPTED_BATCHES lastSerial=")
                .append(lastSerial()).append(" count=").append(this.size).append(" entries=[");
        int start = (this.head + CAPACITY - this.size) % CAPACITY;
        for (int i = 0; i < this.size; i++) {
            int idx = (start + i) % CAPACITY;
            if (i > 0) {
                out.append(' ');
            }
            out.append(this.serials[idx]).append(':')
                    .append(this.timelineValues[idx]).append(':')
                    .append(this.nanos[idx]);
        }
        return out.append(']').toString();
    }
}
