package org.soutalab.facet.vulkan;

import java.util.ArrayList;
import java.util.List;

/**
 * Holds of packets the worker has replayed whose commands have not reached the queue yet.
 * <p>
 * A flush in the middle of a frame replays a packet into a frame buffer that stays open, and a finished frame first
 * waits in the shared submit batch, which takes its timeline value when it is flushed. A retirement let go earlier
 * would be stamped with an older submission, so {@link QueuedFrameHolds} is closed here, after that flush.
 */
final class RecordedFrameHolds {
    private static final class Entry {
        final long hold;
        /** The batch the commands wait in, or null while their buffer is still recording. */
        Object batch;

        Entry(long hold, Object batch) {
            this.hold = hold;
            this.batch = batch;
        }
    }

    private final List<Entry> entries = new ArrayList<>();
    /**
     * Set by {@link #closeAll()}: the terminal state. A worker still replaying a packet when the
     * teardown gave up on it hands its hold over afterwards, from its packet's finally block; with
     * no terminal state that hold was registered with an instance nothing will ever settle or close
     * again, and every later retirement in the JVM waited behind it for good.
     */
    private boolean closed;

    /** Keeps the hold of a packet replayed into the frame's own buffer. {@link #settle} decides when it ends. */
    void addRecorded(long hold) {
        if (hold == 0L) {
            return;
        }
        synchronized (this) {
            if (!this.closed) {
                this.entries.add(new Entry(hold, null));
                return;
            }
        }
        QueuedFrameHolds.close(hold);
    }

    /** Keeps the hold of a packet that submitted its own commands, until {@code pendingBatch} is flushed. */
    void addSubmitted(long hold, Object pendingBatch) {
        if (pendingBatch == null) {
            QueuedFrameHolds.close(hold);
            return;
        }
        synchronized (this) {
            if (!this.closed) {
                this.entries.add(new Entry(hold, pendingBatch));
                return;
            }
        }
        QueuedFrameHolds.close(hold);
    }

    /**
     * Ends every hold whose commands were flushed to the queue or discarded. Only for the thread that owns the frame's
     * recording: it alone sees a finished buffer and the batch it went into together.
     *
     * @param recordingOpen whether the frame's buffer is still recording
     * @param pendingBatch  the batch waiting for its flush, or null when nothing waits
     */
    void settle(boolean recordingOpen, Object pendingBatch) {
        List<Entry> ready = null;
        synchronized (this) {
            for (int i = 0; i < this.entries.size(); i++) {
                Entry entry = this.entries.get(i);
                if (entry.batch == null) {
                    if (recordingOpen) {
                        continue;
                    }
                    entry.batch = pendingBatch;
                }
                if (entry.batch == null || entry.batch != pendingBatch) {
                    if (ready == null) {
                        ready = new ArrayList<>();
                    }
                    ready.add(entry);
                }
            }
            if (ready != null) {
                this.entries.removeAll(ready);
            }
        }
        close(ready);
    }

    /** Ends every hold; for a coordinator that will never submit again. */
    void closeAll() {
        List<Entry> ready;
        synchronized (this) {
            this.closed = true;
            ready = new ArrayList<>(this.entries);
            this.entries.clear();
        }
        close(ready);
    }

    /** The held retirements run without this object's lock. */
    private static void close(List<Entry> ready) {
        if (ready == null) {
            return;
        }
        for (Entry entry : ready) {
            QueuedFrameHolds.close(entry.hold);
        }
    }
}
