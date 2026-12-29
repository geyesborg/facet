package org.soutalab.facet.glcompat.streaming;

/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import java.util.NoSuchElementException;

/**
 * The streaming ring's fence ledger: each entry pairs a sync object with the byte count
 * reclaim returns to the ring when that sync signals. An entry reclaim cannot honour must
 * never be recorded: a zero id is no sync object (nothing to wait on or delete, so the
 * entry would stall reclaim until the forced path), a non-positive byte count returns
 * nothing or runs the ring's remaining count backwards, and a second live entry for one
 * sync would delete it twice and return its bytes twice, handing out ranges still in
 * flight. {@link #enqueue} refuses all three before any state moves. An id may be
 * enqueued again once its entry has been dequeued (the sync was deleted then, so the
 * name is free to be reused); ids are otherwise unchecked, as a sync handle is an
 * opaque value whose sign carries no meaning here.
 */
final class FenceQueue {
    private long[] ids = new long[8];
    private int[] bytes = new int[8];
    private int head;
    private int size;

    void enqueue(long id, int byteCount) {
        if (id == 0L) {
            throw new IllegalArgumentException("fence id must not be 0 (no sync object)");
        }
        if (byteCount <= 0) {
            throw new IllegalArgumentException("byteCount must be positive, was " + byteCount);
        }
        for (int i = 0; i < size; i++) {
            if (ids[(head + i) & (ids.length - 1)] == id) {
                throw new IllegalStateException("fence id " + id + " is already queued");
            }
        }
        if (size == ids.length) grow();
        final int tail = (head + size) & (ids.length - 1);
        ids[tail] = id;
        bytes[tail] = byteCount;
        size++;
    }

    boolean isEmpty() { return size == 0; }

    int size() { return size; }

    long firstId() {
        if (size == 0) throw new NoSuchElementException();
        return ids[head];
    }

    int firstBytes() {
        if (size == 0) throw new NoSuchElementException();
        return bytes[head];
    }

    void dequeue() {
        if (size == 0) throw new NoSuchElementException();
        head = (head + 1) & (ids.length - 1);
        size--;
    }

    private void grow() {
        final int len = ids.length;
        final long[] newIds = new long[len * 2];
        final int[] newBytes = new int[len * 2];
        for (int i = 0; i < size; i++) {
            final int src = (head + i) & (len - 1);
            newIds[i] = ids[src];
            newBytes[i] = bytes[src];
        }
        ids = newIds;
        bytes = newBytes;
        head = 0;
    }
}
