package org.soutalab.facet.vulkan;

/**
 * The texture upload service: one shared staging pool and one batch transfer queue for the
 * texture uploads {@code VulkanGlTexture} routes here - its verbatim whole-image and
 * single-level uploads - replacing the per-texture staging buffers and per-texture
 * submit-and-drain uploads those uploads used before (design OVERHAUL-S3-REMAINDER-2026-11-26
 * &sect;3.2). Uploads the service cannot take verbatim (a write-time transform armed, or one
 * upload larger than the pool) keep the per-texture path. The read-back direction is not this
 * class's business: the existing
 * {@code TextureCopyService} keeps {@code glCopyTexImage} copies, and the plan's M11 wording
 * naming that class for the upload side is disposed of in the design record - the upload side
 * lives here so the two directions never share one owner.
 * <p>
 * <b>Wiring.</b> {@code VulkanContext} owns the service: it creates it lazily with a dedicated
 * 128 MiB staging buffer bound into the context's host-visible slab pool ({@link
 * TextureStagingPool} speaks only in offsets, so the binding does not change this class), and
 * supplies the {@link BatchSubmitter} - write each request's bytes into the slice the batch
 * resolved for it, record the batch's layout transitions, buffer-to-image copies and mip
 * generation into one command buffer, and hand it to the context's deferred-submit mechanism,
 * returning the frame timeline value the batch completes at - and the {@link DeferralGate},
 * the context's upload budget ledger. The context drives {@link #flush(long, BatchSubmitter,
 * DeferralGate)} at the texture call sites and from the deferred poll's tail, and wait-drives
 * the queue dry at the synchronous seats (image destroy/recreate, the patch paths). The
 * enqueue entry is NOT one of those seats (audit U1, 2026-12-09): a request the budget gate
 * or staging space leaves queued stays queued for the budget path - the frame-head prelude
 * flush and the deferred poll - with its bytes held in a service-owned snapshot
 * ({@link #snapshotQueuedSource}) so the caller's buffer lifetime no longer forces an
 * ungated drain at the enqueue seat.
 * <ul>
 *   <li>{@code VulkanGlTexture} enqueues its whole-image (level 0, with mip regeneration) and
 *   single-level uploads through {@link #enqueue}, as {@link Urgency#DEFERRABLE}, when no
 *   write-time transform is armed and the upload fits the pool.</li>
 *   <li>The four counters below are read by {@code BackendDiagnostics}' texture upload
 *   summary, which prints unconditionally.</li>
 *   <li>Every production enqueue today is {@link Urgency#DEFERRABLE}: the {@link
 *   Urgency#IMMEDIATE} class is implemented in the flush policy below and in the owner's
 *   blocked-flush driver, but no caller enqueues it yet.</li>
 * </ul>
 * <b>Flush policy.</b> {@link #flush(long, BatchSubmitter)} drains the queue in strict FIFO
 * order into as many batches as the pool's reusable space requires. Order is never rearranged:
 * uploads to one image (its levels, then its patches) must land in issue order, and a global
 * FIFO is the simplest form that guarantees it. A batch ends at the first request whose slice
 * does not fit the space reusable <em>now</em>. What happens then depends on the head request's
 * class:
 * <ul>
 *   <li><b>Deferrable</b> (a texture's first, full-level upload at load time): the flush stops.
 *   The request and everything behind it stay queued and their bytes are counted as deferred.
 *   Load-time uploads may arrive a frame later; that is the upload budget's deferral point.</li>
 *   <li><b>Immediate</b> (dynamic texture updates and patches - animated sprites, the Xaero
 *   minimap): the flush also stops, but reports {@link FlushResult#blockedOnValue()}: the
 *   timeline value whose completion frees the oldest staging data. The owner awaits that value
 *   on the frame timeline and calls flush again. An immediate upload is never silently deferred
 *   past a frame boundary, because a stale minimap or a frozen animation is a visible defect,
 *   not a load-time tail.</li>
 * </ul>
 * A single request larger than the pool is refused at {@link #enqueue} - the caller keeps the
 * legacy per-texture path for it - rather than deadlocking every flush behind it.
 * <p>
 * Not thread-safe: the queue is written by the one thread recording uploads, and flush runs on
 * that same thread.
 */
public final class TextureUploadService {

    /** Whether an upload may wait for staging space or must be submitted in this flush. */
    public enum Urgency {
        /** First, full-level uploads at load time; may be deferred by staging pressure. */
        DEFERRABLE,
        /** Dynamic updates and patches; the flush reports what to await instead of deferring. */
        IMMEDIATE
    }

    /** One copy region of an upload: the sub-rectangle of one mip level of one layer. */
    public static final class Region {
        public final int mipLevel;
        public final int baseLayer;
        public final int layerCount;
        public final int x;
        public final int y;
        public final int z;
        public final int width;
        public final int height;
        public final int depth;

        public Region(int mipLevel, int baseLayer, int layerCount,
                      int x, int y, int z, int width, int height, int depth) {
            if (mipLevel < 0 || baseLayer < 0 || layerCount <= 0) {
                throw new IllegalArgumentException("region level/layers out of range: level " + mipLevel
                        + ", baseLayer " + baseLayer + ", layerCount " + layerCount);
            }
            if (x < 0 || y < 0 || z < 0 || width <= 0 || height <= 0 || depth <= 0) {
                throw new IllegalArgumentException("region extent out of range: (" + x + "," + y + "," + z
                        + ") " + width + "x" + height + "x" + depth);
            }
            this.mipLevel = mipLevel;
            this.baseLayer = baseLayer;
            this.layerCount = layerCount;
            this.x = x;
            this.y = y;
            this.z = z;
            this.width = width;
            this.height = height;
            this.depth = depth;
        }
    }

    /**
     * One queued upload: the pixel bytes at {@code sourceAddress} (a native address owned by
     * the caller until the batch that carries this request is submitted) go to {@code region} of
     * {@code image}, moving the image from {@code oldLayout} to {@code newLayout}, optionally
     * followed by mip generation over the uploaded levels. The layouts are raw
     * {@code VkImageLayout} values; this class never interprets them, it hands them to the
     * submitter with the request.
     */
    public static final class UploadRequest {
        public final long image;
        public final int oldLayout;
        public final int newLayout;
        public final boolean generateMips;
        public final Urgency urgency;
        public final Region region;
        /**
         * The address the batch submitter copies from. Initially the caller's address;
         * {@link #snapshotSource()} repoints it at a service-owned copy so a deferred
         * request no longer depends on the caller's buffer staying alive and unchanged.
         */
        public long sourceAddress;
        /** The service-owned source copy from {@link #snapshotSource()}, or 0 for none. */
        private long ownedSourceCopy;
        public final long byteCount;
        /**
         * The image's total mip level count, needed by the submitter only when
         * {@link #generateMips} is set (the chain's barriers and blits span every level).
         * 1 for a single-level upload.
         */
        public final int imageLevels;

        public UploadRequest(long image, int oldLayout, int newLayout, boolean generateMips,
                             Urgency urgency, Region region, long sourceAddress, long byteCount) {
            this(image, oldLayout, newLayout, generateMips, urgency, region, sourceAddress, byteCount, 1);
        }

        public UploadRequest(long image, int oldLayout, int newLayout, boolean generateMips,
                             Urgency urgency, Region region, long sourceAddress, long byteCount,
                             int imageLevels) {
            if (image == 0L) {
                throw new IllegalArgumentException("upload image must not be VK_NULL_HANDLE");
            }
            if (urgency == null) {
                throw new IllegalArgumentException("upload urgency must not be null");
            }
            if (region == null) {
                throw new IllegalArgumentException("upload region must not be null");
            }
            if (sourceAddress == 0L) {
                throw new IllegalArgumentException("upload source address must not be null");
            }
            if (byteCount <= 0L) {
                throw new IllegalArgumentException("upload byte count must be positive, was " + byteCount);
            }
            this.image = image;
            this.oldLayout = oldLayout;
            this.newLayout = newLayout;
            this.generateMips = generateMips;
            this.urgency = urgency;
            this.region = region;
            this.sourceAddress = sourceAddress;
            this.byteCount = byteCount;
            this.imageLevels = Math.max(1, imageLevels);
        }

        /**
         * Detaches this request's bytes from the caller's buffer: copies them into a
         * service-owned native allocation and repoints {@link #sourceAddress} at it. This
         * is what makes budget deferral safe for a queued request - the caller is free to
         * reuse or release its buffer the moment its enqueue returns, while the queued
         * bytes stay exactly the ones it supplied. The copy is released by the service
         * once the batch carrying this request has been submitted (the submitter copies
         * the bytes into staging during submission), or by
         * {@link TextureUploadService#releaseQueuedSnapshots()} when a still-queued
         * request is abandoned at teardown.
         *
         * @return false when the allocation failed, leaving the caller's address in place
         */
        boolean snapshotSource() {
            if (this.ownedSourceCopy != 0L) {
                return true;
            }
            long copy = org.lwjgl.system.MemoryUtil.nmemAlloc(this.byteCount);
            if (copy == 0L) {
                return false;
            }
            org.lwjgl.system.MemoryUtil.memCopy(this.sourceAddress, copy, this.byteCount);
            this.ownedSourceCopy = copy;
            this.sourceAddress = copy;
            return true;
        }

        /** Frees the owned source copy, if any. The request must not be read afterwards. */
        void releaseOwnedSource() {
            if (this.ownedSourceCopy != 0L) {
                org.lwjgl.system.MemoryUtil.nmemFree(this.ownedSourceCopy);
                this.ownedSourceCopy = 0L;
            }
        }

        /** {@return whether this request's bytes live in a service-owned copy}. */
        boolean hasOwnedSource() {
            return this.ownedSourceCopy != 0L;
        }
    }

    /** A request paired with the staging slice the flush resolved for it. */
    public static final class ResolvedUpload {
        public final UploadRequest request;
        public final long stagingOffset;

        public ResolvedUpload(UploadRequest request, long stagingOffset) {
            this.request = request;
            this.stagingOffset = stagingOffset;
        }
    }

    /**
     * The device seam of a flush: record one batch and submit it. Implementations write each
     * request's bytes into its resolved staging slice, record the layout transitions and
     * buffer-to-image copies (and mip generation where asked) into one command buffer, and
     * submit it through the context's deferred-submit mechanism.
     *
     * @return the frame timeline value the batch completes at; the pool retires the batch's
     *         slices when the completed value reaches it
     */
    public interface BatchSubmitter {
        /**
         * The submit result for a batch that was recorded into the frame's own command
         * buffer instead of a submission of its own (final-form Step 3 / H6): no completion
         * stamp exists yet - the frame's submission carries it, and the owner resolves the
         * batch's slices at that submission's reclaim
         * ({@link TextureStagingPool#resolveFrameRiding(long, long)}). A submitter returns
         * this only when it actually recorded the batch into a live frame buffer.
         */
        long FRAME_RIDING = -1L;

        /**
         * Records and submits one batch. Throwing means the batch was not accepted and
         * leaves every request queued with its source snapshot intact for a retry. The
         * service returns every slice still RESERVED to free; a submitter that records a
         * batch incrementally must therefore hold any slice it has already referenced in
         * recorded work (for example by marking it {@code FRAME_RIDING} and registering it
         * with the submission that carries the recorded commands) before throwing, so the
         * service does not return GPU-referenced bytes to FREE for the retry to overwrite.
         *
         * @return the frame timeline value the batch completes at, or {@link #FRAME_RIDING}
         */
        long submit(java.util.List<ResolvedUpload> batch);
    }

    /** What one {@link #flush(long, BatchSubmitter)} call did. */
    public static final class FlushResult {
        private final int batchesSubmitted;
        private final int requestsSubmitted;
        private final long bytesSubmitted;
        private final int deferredRequests;
        private final long deferredBytes;
        private final long blockedOnValue;

        FlushResult(int batchesSubmitted, int requestsSubmitted, long bytesSubmitted,
                    int deferredRequests, long deferredBytes, long blockedOnValue) {
            this.batchesSubmitted = batchesSubmitted;
            this.requestsSubmitted = requestsSubmitted;
            this.bytesSubmitted = bytesSubmitted;
            this.deferredRequests = deferredRequests;
            this.deferredBytes = deferredBytes;
            this.blockedOnValue = blockedOnValue;
        }

        /** {@return how many batches this flush submitted}. */
        public int batchesSubmitted() {
            return this.batchesSubmitted;
        }

        /** {@return how many queued requests this flush submitted}. */
        public int requestsSubmitted() {
            return this.requestsSubmitted;
        }

        /** {@return the pixel bytes this flush submitted}. */
        public long bytesSubmitted() {
            return this.bytesSubmitted;
        }

        /** {@return how many requests this flush left queued behind a deferrable head}. */
        public int deferredRequests() {
            return this.deferredRequests;
        }

        /** {@return the pixel bytes this flush left queued behind a deferrable head}. */
        public long deferredBytes() {
            return this.deferredBytes;
        }

        /**
         * {@return the timeline value whose completion frees staging space for the immediate
         * head this flush could not place, or {@code 0} when the flush was not blocked on an
         * immediate request}. The owner awaits this value and flushes again.
         */
        public long blockedOnValue() {
            return this.blockedOnValue;
        }
    }

    private final TextureStagingPool pool;
    private final java.util.ArrayDeque<UploadRequest> queue = new java.util.ArrayDeque<UploadRequest>();
    private long pendingBytes;
    private long submits;
    private long uploadedBytes;
    private long deferredBytesTotal;
    private long cancelledRequestsTotal;

    /**
     * @param stagingCapacityBytes the shared staging pool's fixed size
     * @param stagingAlignment     the alignment every staging offset satisfies (16 matches the
     *                             per-texture staging cursor {@code VulkanGlTexture} keeps today)
     */
    public TextureUploadService(long stagingCapacityBytes, long stagingAlignment) {
        this.pool = new TextureStagingPool(stagingCapacityBytes, stagingAlignment);
    }

    /** {@return the staging pool this service hands slices out of}. */
    public TextureStagingPool stagingPool() {
        return this.pool;
    }

    /**
     * Queues one upload behind everything already queued.
     *
     * @throws IllegalArgumentException when the request alone exceeds the staging pool - the
     *         caller keeps the legacy per-texture path for such an upload instead of the queue
     *         deadlocking behind a request that can never fit
     */
    public void enqueue(UploadRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("upload request must not be null");
        }
        if (request.byteCount > this.pool.capacity()) {
            throw new IllegalArgumentException("upload of " + request.byteCount
                    + " bytes exceeds the staging pool capacity of " + this.pool.capacity()
                    + " bytes; the caller must use a dedicated path for it");
        }
        this.queue.addLast(request);
        this.pendingBytes += request.byteCount;
    }

    /** {@return how many uploads are queued}. */
    public int pendingRequests() {
        return this.queue.size();
    }

    /** {@return the pixel bytes queued}. */
    public long pendingBytes() {
        return this.pendingBytes;
    }

    /**
     * Snapshots the source bytes of a request that is staying queued (the U1 deferral
     * seat): after this call the request no longer reads the caller's buffer, so the
     * caller may return and reuse or release that buffer while the budget path issues
     * the upload on a later drive.
     *
     * @return false when {@code request} is not queued here or the snapshot allocation
     *         failed (the request then still points at the caller's buffer)
     */
    public boolean snapshotQueuedSource(UploadRequest request) {
        if (!isQueued(request)) {
            return false;
        }
        return request.snapshotSource();
    }

    /**
     * Drops every queued request naming {@code image}, releasing each dropped request's
     * owned source snapshot. The destroy seat ({@code VulkanGlTexture.destroyImageResources})
     * calls this for its own image before draining: a queued request freezes the raw
     * {@code VkImage} handle it was enqueued with, and the drain that otherwise protects the
     * destroy has early exits (the frame-riding yield, the re-entrant no-op) that can leave
     * the queue non-empty - a request left behind would later be recorded against an image
     * the destroy already retired (q-facet-v040-1086). Dropping the requests here makes the
     * invariant "no queued request names a retired handle" independent of the drain's
     * completeness. The drop loses no content: a pending upload to an image being destroyed
     * would land in storage the destroy is erasing anyway, and the texture re-uploads
     * against its new image if it is recreated. The surviving requests keep their FIFO
     * order.
     *
     * @return how many requests were dropped
     */
    public int cancelRequestsFor(long image) {
        int removed = 0;
        java.util.Iterator<UploadRequest> it = this.queue.iterator();
        while (it.hasNext()) {
            UploadRequest request = it.next();
            if (request.image == image) {
                it.remove();
                this.pendingBytes -= request.byteCount;
                request.releaseOwnedSource();
                removed++;
            }
        }
        this.cancelledRequestsTotal += removed;
        return removed;
    }

    /** Frees the source snapshots of every still-queued request (teardown abandon). */
    public void releaseQueuedSnapshots() {
        for (UploadRequest queued : this.queue) {
            queued.releaseOwnedSource();
        }
    }

    /** {@return the last queued request naming {@code image}}, or null when none is queued. */
    public UploadRequest lastQueuedFor(long image) {
        java.util.Iterator<UploadRequest> it = this.queue.descendingIterator();
        while (it.hasNext()) {
            UploadRequest request = it.next();
            if (request.image == image) {
                return request;
            }
        }
        return null;
    }

    /**
     * {@return a gate that lets everything up to and including {@code last} through, then asks {@code gate}}. The
     * queue is strictly first in, first out, so what stands ahead of a request goes with it; what stands behind it
     * keeps waiting for the budget.
     */
    static DeferralGate throughRequest(UploadRequest last, DeferralGate gate) {
        boolean[] passed = { false };
        return request -> {
            if (request == last) {
                passed[0] = true;
                return true;
            }
            return !passed[0] || gate.mayIssue(request);
        };
    }

    /** {@return whether this exact request instance is still queued} (identity, not equality). */
    public boolean isQueued(UploadRequest request) {
        for (UploadRequest queued : this.queue) {
            if (queued == request) {
                return true;
            }
        }
        return false;
    }

    /**
     * The owner's deferral gate, consulted by the gated flush for each {@link Urgency#DEFERRABLE}
     * request at batch-formation time. Returning {@code false} ends batch formation at that
     * request: the batches already formed in this call still submit, and the refused request and
     * everything behind it stay queued and are reported as deferred, exactly like the
     * staging-space deferral. The gate owns its accounting (the upload budget ledger, in the
     * production wiring); the service only reports.
     */
    public interface DeferralGate {
        /** {@return whether {@code request} may be issued by this flush} */
        boolean mayIssue(UploadRequest request);
    }

    /**
     * Retires the staging slices {@code completedValue} has completed, then submits the queue
     * in FIFO batches as far as the reusable space reaches, under the class-level flush policy.
     *
     * @param completedValue the frame timeline's completed value, from device evidence
     * @param submitter      the batch recording/submission seam
     */
    public FlushResult flush(long completedValue, BatchSubmitter submitter) {
        return flush(completedValue, submitter, null);
    }

    /**
     * The gated form of {@link #flush(long, BatchSubmitter)}: {@code gate} (nullable) is asked
     * about each DEFERRABLE request before its staging slice is allocated; a refusal ends batch
     * formation for this call without disturbing FIFO order.
     */
    public FlushResult flush(long completedValue, BatchSubmitter submitter, DeferralGate gate) {
        if (submitter == null) {
            throw new IllegalArgumentException("batch submitter must not be null");
        }
        this.pool.releaseCompleted(completedValue);
        int batches = 0;
        int requests = 0;
        long bytes = 0L;
        int deferredRequests = 0;
        long deferredBytes = 0L;
        long blockedOn = 0L;
        while (!this.queue.isEmpty()) {
            java.util.ArrayList<ResolvedUpload> batch = new java.util.ArrayList<ResolvedUpload>();
            long batchBytes = 0L;
            for (UploadRequest request : this.queue) {
                if (gate != null && request.urgency == Urgency.DEFERRABLE && !gate.mayIssue(request)) {
                    break;
                }
                long offset = this.pool.allocate(request.byteCount);
                if (offset < 0L) {
                    break;
                }
                batch.add(new ResolvedUpload(request, offset));
                batchBytes += request.byteCount;
            }
            if (batch.isEmpty()) {
                UploadRequest head = this.queue.peekFirst();
                if (head.urgency == Urgency.DEFERRABLE) {
                    deferredRequests = this.queue.size();
                    deferredBytes = this.pendingBytes;
                    this.deferredBytesTotal += deferredBytes;
                } else {
                    blockedOn = this.pool.oldestInFlightValue();
                    if (blockedOn == 0L) {
                        // Nothing is in flight, so waiting cannot free space: with the enqueue
                        // capacity check this is unreachable unless alignment waste strands a
                        // request, and that is a sizing bug to name, not a state to wait in.
                        throw new IllegalStateException("immediate upload of " + head.byteCount
                                + " bytes does not fit the staging pool (capacity "
                                + this.pool.capacity() + ", largest free run "
                                + this.pool.largestFreeRun() + ") with nothing in flight");
                    }
                }
                break;
            }
            long stamp;
            try {
                stamp = submitter.submit(java.util.Collections.unmodifiableList(batch));
            } catch (RuntimeException | Error failure) {
                // The batch was not accepted: give back every slice still RESERVED for it and
                // leave the queue (and the requests' source snapshots) untouched for a retry.
                // A submitter that recorded commands incrementally holds the slices it already
                // referenced (no longer RESERVED), so those stay out of the free runs.
                for (ResolvedUpload resolved : batch) {
                    if (this.pool.isReserved(resolved.stagingOffset)) {
                        this.pool.releaseReserved(resolved.stagingOffset);
                    }
                }
                throw failure;
            }
            for (ResolvedUpload resolved : batch) {
                if (stamp == BatchSubmitter.FRAME_RIDING) {
                    this.pool.markSubmittedFrameRiding(resolved.stagingOffset);
                } else {
                    this.pool.markSubmitted(resolved.stagingOffset, stamp);
                }
                this.queue.pollFirst();
                this.pendingBytes -= resolved.request.byteCount;
                // The submitter has copied this request's bytes into its staging slice,
                // so a deferred request's owned source copy has no reader left.
                resolved.request.releaseOwnedSource();
            }
            batches++;
            requests += batch.size();
            bytes += batchBytes;
            this.submits++;
            this.uploadedBytes += batchBytes;
        }
        return new FlushResult(batches, requests, bytes, deferredRequests, deferredBytes, blockedOn);
    }

    /** {@return whether nothing is queued any more}. Issued uploads may still be running on the GPU. */
    public boolean allIssued() {
        return this.queue.isEmpty();
    }

    /** {@return batches submitted since creation - the {@code textureUploadSubmits} instrument}. */
    public long submits() {
        return this.submits;
    }

    /** {@return pixel bytes submitted since creation - the {@code textureUploadBytes} instrument}. */
    public long uploadedBytes() {
        return this.uploadedBytes;
    }

    /**
     * {@return pixel bytes left queued by deferral, summed over flush calls - the
     * {@code textureUploadDeferredBytes} instrument}. A request deferred by two flush calls
     * counts in both: the instrument measures deferral pressure, not distinct requests.
     */
    public long deferredBytesTotal() {
        return this.deferredBytesTotal;
    }

    /**
     * {@return requests dropped by {@link #cancelRequestsFor(long)} since creation - the
     * {@code textureUploadCancelled} instrument}. It exists so a leg can read, after the
     * fact, how many requests a destroy had to cancel past the drain's early exits; it is
     * not part of the fix's own verdict.
     */
    public long cancelledRequests() {
        return this.cancelledRequestsTotal;
    }
}
