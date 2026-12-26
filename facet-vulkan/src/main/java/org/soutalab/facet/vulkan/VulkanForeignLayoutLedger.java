package org.soutalab.facet.vulkan;

import org.lwjgl.vulkan.VkCommandBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * The foreign (shared) image layout ledger, split out of {@link VulkanGlTexture} (#449): the per-image
 * confirmed-layout facts, the per-command-buffer recordings that move them only when a submission is
 * accepted, and the handshake counters. {@code VulkanGlTexture} keeps delegating entry points for every
 * method here, so existing callers are unchanged; the behaviour is exactly the one the ledger had inline.
 */
final class VulkanForeignLayoutLedger {

    /** Layout handshakes recorded and skipped for shared images, so a run says whether the caller's calls arrived. */
    static long foreignLayoutTransitions;
    /** Monotonic epoch incremented on every foreign layout recording, commit, abandon, declare, or release (prodscan18). */
    static volatile long foreignLayoutEpoch;
    static long foreignLayoutSkips;
    /**
     * Skips answered from the shared fact alone, without reading the ledger.
     * <p>
     * Counted apart from foreignLayoutSkips because the two say different things: a ledger skip means the
     * image was already in the layout in this recording, a fast skip means nothing had asked for another layout at
     * all. The published-name walk is the caller that reaches this hundreds of times a frame.
     */
    static long foreignLayoutFastSkips;
    /** Recordings whose submission was accepted, and recordings that were dropped with their transitions rolled back. */
    static long foreignLayoutCommits;
    static long foreignLayoutAbandons;
    static long foreignLayoutDroppedTransitions;
    /**
     * Transitions recorded with no submission token open for their command buffer.
     * <p>
     * The pre-N05 fallback: nothing can confirm such a recording, so the fact is taken as soon as the barrier is
     * recorded. A run that reports this above zero is running without the token binding, which is exactly the state
     * the audit describes - the number is what says whether the fix is in effect.
     */
    static long foreignLayoutUnbound;
    /** Wrappers of one image that declared a layout contradicting the shared fact; the recorded handshake wins. */
    static long foreignLayoutDeclaredMismatches;
    /**
     * How many handshake lines a run prints. The order matters more than the count: a hand-back recorded after the
     * chain's forward transition and before the pass that samples the image is exactly the sequence that leaves a
     * sampled image in GENERAL, and it is visible only as lines in sequence. Bounded so a per-frame handshake cannot
     * flood a log, with a periodic line afterwards so a long run still shows the counters.
     */
    static final int SHARED_LAYOUT_LOGS = 24;
    static final int SHARED_LAYOUT_PERIODIC = 200;
    static int sharedLayoutLogs;

    static final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<VulkanGlTexture.ForeignLayoutState> FOREIGN_STATES =
            new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<VulkanGlTexture.ForeignLayoutState>();

    /**
     * The transitions recorded into one command buffer and not yet accepted by the queue.
     * <p>
     * A recording is one command-buffer recording session: {@link #beginLayoutRecording(VkCommandBuffer)} opens it,
     * {@link #commitLayoutRecording(VkCommandBuffer)} makes its transitions fact, and abandoning it - explicitly, or
     * implicitly when the next recording opens on the same handle - drops them. Within a recording, a second
     * transition for the same image chains from the first one's target ({@link #pending}), which is valid because
     * both barriers execute in the same submission, in order.
     */
    static final class LayoutRecording {
        final long commandBuffer;
        final long id;
        /**
         * Per image: {@code {oldLayout, newLayout}} of the last transition recorded for it, where {@code oldLayout} is
         * the layout the image is in at the start of the recording and {@code newLayout} the layout the recording
         * leaves it in. {@code newLayout} is what a later transition in the same recording must name as its
         * {@code oldLayout}.
         */
        final it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap<int[]> pending =
                new it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap<int[]>();
        /** True for the fallback recording opened when the caller never declared one; see {@link #foreignLayoutUnbound}. */
        final boolean unbound;

        LayoutRecording(long commandBuffer, long id, boolean unbound) {
            this.commandBuffer = commandBuffer;
            this.id = id;
            this.unbound = unbound;
        }
    }

    static final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<LayoutRecording> RECORDINGS =
            new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<LayoutRecording>();
    static long layoutRecordingIds;

    /** {@return one line with the shared-image layout handshake counters}, for the run's report. */
    public static String foreignLayoutSummary() {
        synchronized (VulkanForeignLayoutLedger.class) {
            return "transitions=" + foreignLayoutTransitions + " skips=" + foreignLayoutSkips
                    + " fastSkips=" + foreignLayoutFastSkips
                    + " commits=" + foreignLayoutCommits + " abandons=" + foreignLayoutAbandons
                    + " dropped=" + foreignLayoutDroppedTransitions + " open=" + RECORDINGS.size()
                    + " unbound=" + foreignLayoutUnbound + " declaredMismatches=" + foreignLayoutDeclaredMismatches;
        }
    }

    /**
     * Opens a layout recording for a command buffer, so the transitions recorded into it become fact only when the
     * submission that carries them is accepted (audit N05).
     * <p>
     * Call this from the recording entry point of the command buffer the handshake is recorded into, and
     * {@link #commitLayoutRecording(VkCommandBuffer)} once {@code vkQueueSubmit} has returned success. A recording
     * that is abandoned rather than committed - the submit was refused, the buffer was reset, or the next recording
     * opened first - drops its transitions, and the next {@link #ensureSampledLayout} or
     * {@link #ensureGeneralLayout} re-records the barrier that never executed.
     * <p>
     * Opening a recording on a handle that already has an uncommitted one abandons the previous one, counted as
     * {@code abandons} in {@link #foreignLayoutSummary()}. It is safe to call this per frame, and it is the only way
     * the wrapper can distinguish "the previous submission carried my barrier" from "the previous recording was
     * thrown away": both leave the same command buffer handle behind.
     */
    public static void beginLayoutRecording(VkCommandBuffer commandBuffer) {
        if (commandBuffer == null || commandBuffer.address() == 0L) {
            throw new IllegalArgumentException("A layout recording needs a live command buffer");
        }
        beginLayoutRecording(commandBuffer.address(), "frame recording");
    }

    /**
     * Device-free form of {@link #beginLayoutRecording(VkCommandBuffer)}, so the rollback rule can be exercised
     * without a GPU.
     *
     * @param commandBuffer the command buffer address the recording belongs to
     * @param label         what opened the recording, printed by the abandon line
     */
    static void beginLayoutRecording(long commandBuffer, String label) {
        synchronized (VulkanForeignLayoutLedger.class) {
            LayoutRecording previous = RECORDINGS.remove(commandBuffer);
            if (previous != null && !previous.pending.isEmpty()) {
                // The previous recording was never confirmed. Its barriers may never have executed, so its
                // transitions are dropped and the layouts stay where the last accepted submission left them.
                foreignLayoutDroppedTransitions += previous.pending.size();
                foreignLayoutAbandons++;
                foreignLayoutEpoch++;
                // The dropped barriers leave no pending transition behind, so the images they named may trust the
                // shared fact again (see VulkanGlTexture.ForeignLayoutState.openPending).
                for (it.unimi.dsi.fastutil.longs.Long2ObjectMap.Entry<int[]> entry
                        : previous.pending.long2ObjectEntrySet()) {
                    LAST_DROPPED_LAYOUT.put(entry.getLongKey(), entry.getValue()[1]);
                    if (isOwnedFrameImage(entry.getLongKey())) {
                        facet$journalOwned("DROP_REOPEN cmd=0x" + Long.toHexString(commandBuffer)
                                + " token=" + previous.id + " droppedTo=" + entry.getValue()[1]);
                    }
                    VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(entry.getLongKey());
                    if (state != null && state.openPending > 0) {
                        state.openPending--;
                    }
                }
                System.out.println("[Facet] FACET_SHARED_LAYOUT_ABANDON cmd=0x" + Long.toHexString(commandBuffer)
                        + " token=" + previous.id + " dropped=" + previous.pending.size()
                        + " reason=[a new recording began before this one was confirmed: " + label + "]"
                        + " abandons=" + foreignLayoutAbandons);
            }
            RECORDINGS.put(commandBuffer,
                    new LayoutRecording(commandBuffer, ++layoutRecordingIds, false));
        }
    }

    /**
     * Makes every transition recorded into this command buffer fact: the submission that carries them was accepted by
     * the queue.
     * <p>
     * Call this immediately after {@code vkQueueSubmit} returned success - not before it, and not for a recovery
     * submission that re-records the buffer, because the transitions were in the recording that was discarded.
     */
    public static void commitLayoutRecording(VkCommandBuffer commandBuffer) {
        if (commandBuffer != null) {
            commitLayoutRecording(commandBuffer.address());
        }
    }

    /** Device-free form of {@link #commitLayoutRecording(VkCommandBuffer)}, so the ledger can be tested without a GPU. */
    static void commitLayoutRecording(long address) {
        if (address == 0L) {
            return;
        }
        synchronized (VulkanForeignLayoutLedger.class) {
            LayoutRecording recording = RECORDINGS.remove(address);
            if (recording == null) {
                return;
            }
            int applied = 0;
            for (it.unimi.dsi.fastutil.longs.Long2ObjectMap.Entry<int[]> entry
                    : recording.pending.long2ObjectEntrySet()) {
                VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(entry.getLongKey());
                if (state == null) {
                    // The last wrapper of this image was deleted between recording and commit; the image is retired,
                    // so there is no fact left to move.
                    continue;
                }
                state.confirmed = entry.getValue()[1];
                COMMITTED_LAYOUT_HISTORY
                        .computeIfAbsent(entry.getLongKey(), key -> new java.util.HashSet<>())
                        .add(entry.getValue()[1]);
                if (isOwnedFrameImage(entry.getLongKey())) {
                    facet$journalOwned("COMMIT cmd=0x" + Long.toHexString(address)
                            + " token=" + recording.id + " appliedTo=" + entry.getValue()[1]);
                }
                if (state.openPending > 0) {
                    state.openPending--;
                }
                applied++;
            }
            foreignLayoutCommits++;
            if (applied > 0) {
                foreignLayoutEpoch++;
            }
            if (applied > 0 && (sharedLayoutLogs < SHARED_LAYOUT_LOGS
                    || (foreignLayoutCommits % SHARED_LAYOUT_PERIODIC == 0 && PeriodicLog.enabled()))) {
                sharedLayoutLogs++;
                System.out.println("[Facet] FACET_SHARED_LAYOUT_COMMIT cmd=0x" + Long.toHexString(address)
                        + " token=" + recording.id + " applied=" + applied + " commits=" + foreignLayoutCommits);
            }
        }
    }

    /**
     * Drops the transitions recorded into a command buffer without applying them, because the submission that would
     * have carried them was refused or its recording thrown away. The reason is printed once so a failed run says
     * which path abandoned the recording.
     */
    public static void abandonLayoutRecording(VkCommandBuffer commandBuffer, String reason) {
        if (commandBuffer != null) {
            abandonLayoutRecording(commandBuffer.address(), reason);
        }
    }

    /** Device-free form of {@link #abandonLayoutRecording(VkCommandBuffer, String)}. */
    static void abandonLayoutRecording(long address, String reason) {
        if (address == 0L) {
            return;
        }
        synchronized (VulkanForeignLayoutLedger.class) {
            LayoutRecording recording = RECORDINGS.remove(address);
            if (recording == null) {
                return;
            }
            foreignLayoutAbandons++;
            if (!recording.pending.isEmpty()) {
                foreignLayoutDroppedTransitions += recording.pending.size();
                foreignLayoutEpoch++;
                // The dropped barriers never execute, so the images they named have no pending transition left: the
                // fast path in transitionForeignLayout may trust `confirmed` for them again.
                for (it.unimi.dsi.fastutil.longs.Long2ObjectMap.Entry<int[]> entry
                        : recording.pending.long2ObjectEntrySet()) {
                    LAST_DROPPED_LAYOUT.put(entry.getLongKey(), entry.getValue()[1]);
                    if (isOwnedFrameImage(entry.getLongKey())) {
                        facet$journalOwned("DROP_ABANDON cmd=0x" + Long.toHexString(address)
                                + " token=" + recording.id + " droppedTo=" + entry.getValue()[1]);
                    }
                    VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(entry.getLongKey());
                    if (state != null && state.openPending > 0) {
                        state.openPending--;
                    }
                }
            }
            System.out.println("[Facet] FACET_SHARED_LAYOUT_ABANDON cmd=0x" + Long.toHexString(address)
                    + " token=" + recording.id + " dropped=" + recording.pending.size()
                    + " reason=[" + reason + "] abandons=" + foreignLayoutAbandons);
        }
    }

    /**
     * Declares the layout a foreign image is in and returns the fact all its wrappers share.
     * <p>
     * The first wrapper of an image establishes the fact from the owner's declaration. A later wrapper of the same
     * image does not get a second, private belief: it shares this one, and a declaration that contradicts it is
     * counted and printed rather than silently adopted, because two wrappers disagreeing about their barrier's
     * {@code oldLayout} is the class of fault this exists to remove. Only the recorded handshake moves the fact.
     */
    static VulkanGlTexture.ForeignLayoutState declareForeignImage(long image, int declaredLayout) {
        synchronized (VulkanForeignLayoutLedger.class) {
            long key = image;
            VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(key);
            if (state == null) {
                state = new VulkanGlTexture.ForeignLayoutState(image, declaredLayout);
                // A handle can be reused once the image it named was destroyed, and a recording opened before this
                // declaration may still hold a pending transition for that handle. Counting those here keeps
                // openPending exact, so the fast path in transitionForeignLayout cannot skip a barrier the ledger
                // would record. Only the first declaration of an image pays for the scan.
                for (LayoutRecording recording : RECORDINGS.values()) {
                    if (recording.pending.containsKey(key)) {
                        state.openPending++;
                    }
                }
                FOREIGN_STATES.put(key, state);
                foreignLayoutEpoch++;
            } else if (state.confirmed != declaredLayout) {
                foreignLayoutDeclaredMismatches++;
                if (foreignLayoutDeclaredMismatches <= 4) {
                    System.out.println("[Facet] FACET_SHARED_LAYOUT_DECLARED image=0x" + Long.toHexString(image)
                            + " declared=" + VulkanGlTexture.facet$layoutName(declaredLayout) + " known=" + VulkanGlTexture.facet$layoutName(state.confirmed)
                            + " (the wrappers of one image share one layout fact and the recorded handshake wins)"
                            + " mismatches=" + foreignLayoutDeclaredMismatches);
                }
            }
            state.wrappers++;
            return state;
        }
    }

    /** {@return the confirmed layout of a foreign image, or {@code UNDEFINED} when nothing has declared it}. */
    static int foreignLayoutOf(long image) {
        synchronized (VulkanForeignLayoutLedger.class) {
            VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(image);
            return state == null ? VK_IMAGE_LAYOUT_UNDEFINED : state.confirmed;
        }
    }

    /**
     * {@return the layout the image will be in once the open recording for this command buffer executes}, falling
     * back to the confirmed layout when no transition for it is pending there.
     */
    static int recordingLayoutOf(long commandBuffer, long image) {
        synchronized (VulkanForeignLayoutLedger.class) {
            LayoutRecording recording = RECORDINGS.get(commandBuffer);
            if (recording != null) {
                int[] pending = recording.pending.get(image);
                if (pending != null) {
                    return pending[1];
                }
            }
            VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(image);
            return state == null ? VK_IMAGE_LAYOUT_UNDEFINED : state.confirmed;
        }
    }

    /**
     * Records a layout transition that an image's owner (such as {@link GllessFrameTarget} on the frame colour
     * image or a shared depth image) recorded directly into {@code commandBuffer}, so published wrappers over the
     * same {@code VkImage} stay in step and do not emit a stale {@code oldLayout} barrier
     * ({@code VUID-VkImageMemoryBarrier-oldLayout-01197}) or skip a needed sampling transition
     * ({@code VUID-vkCmdDrawIndexed-imageLayout-00344}).
     */
    static void noteExternalForeignLayout(VkCommandBuffer commandBuffer, long image, int newLayout) {
        if (commandBuffer == null) {
            return;
        }
        noteExternalForeignLayout(commandBuffer.address(), image, newLayout);
    }

    /**
     * Command-address form of {@link #noteExternalForeignLayout(VkCommandBuffer, long, int)}, device-free so
     * unit tests can drive the owner-to-ledger sync directly without a native {@code VkCommandBuffer}.
     */
    static void noteExternalForeignLayout(long commandBuffer, long image, int newLayout) {
        if (commandBuffer == 0L || image == 0L) {
            return;
        }
        synchronized (VulkanForeignLayoutLedger.class) {
            if (!FOREIGN_STATES.containsKey(image)) {
                if (!isOwnedFrameImage(image)) {
                    return;
                }
                // #1494 q-2103 seat (declaration branch): the owner's materialize note for the
                // owned frame image arrived before any wrapper declared the image, and dropping
                // it left the ledger with no fact at all for an image whose owner is
                // authoritative. The owner records its transition before noting it, so declare
                // the fact from the owner's note instead of discarding it.
                declareForeignImage(image, newLayout);
                facet$journalOwned("NOTE_EXTERNAL cmd=0x" + Long.toHexString(commandBuffer)
                        + " token=-1 from=" + VK_IMAGE_LAYOUT_UNDEFINED + " to=" + newLayout);
                return;
            }
            int oldLayout = recordingLayoutOf(commandBuffer, image);
            if (oldLayout == newLayout) {
                if (isOwnedFrameImage(image) && confirmedOf(image) != newLayout) {
                    // #1494 q-2103 seat (swallowed-note branch): the q-2103 leg's journal shows
                    // OWNER_ADVANCE site=materializeBorrowedColorToOwned layout=5 as its last
                    // entry, with no NOTE_EXTERNAL, COMMIT or DROP at all - the pending route
                    // already read 5 for this command buffer, so this early return swallowed
                    // the owner's note, and the recording holding that pending was never
                    // committed through the ledger before the next reconcile, leaving the
                    // confirmed fact at 2 while the owner (and the queue) stood at 5. For the
                    // owned frame image the owner is authoritative, so move the confirmed fact
                    // from its note; a later ledger commit of that recording applies its own
                    // final target over this, in submission order.
                    noteExternalConfirmedForeignLayout(image, newLayout);
                }
                return;
            }
            noteForeignTransition(commandBuffer, image, oldLayout, newLayout);
            if (isOwnedFrameImage(image)) {
                LayoutRecording recording = RECORDINGS.get(commandBuffer);
                facet$journalOwned("NOTE_EXTERNAL cmd=0x" + Long.toHexString(commandBuffer)
                        + " token=" + (recording == null ? -1 : recording.id)
                        + " from=" + oldLayout + " to=" + newLayout);
            }
        }
    }

    /**
     * Records a confirmed layout transition that already reached the queue outside an open layout recording
     * (for example a pre-recorded composed-present blit returning the frame colour image to
     * {@link GllessFrameTarget#COLOR_RENDER_LAYOUT}), so published wrappers see the image's true resting layout
     * on the next frame instead of a stale {@code SHADER_READ_ONLY_OPTIMAL}.
     */
    static void noteExternalConfirmedForeignLayout(long image, int newLayout) {
        if (image == 0L) {
            return;
        }
        synchronized (VulkanForeignLayoutLedger.class) {
            VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(image);
            if (state == null || state.confirmed == newLayout) {
                return;
            }
            state.confirmed = newLayout;
            COMMITTED_LAYOUT_HISTORY
                    .computeIfAbsent(image, key -> new java.util.HashSet<>())
                    .add(newLayout);
            foreignLayoutEpoch++;
            if (isOwnedFrameImage(image)) {
                facet$journalOwned("NOTE_CONFIRMED to=" + newLayout);
            }
        }
    }

    /**
     * Reconciles the confirmed layout of one image with its owner's own layout record, for the one
     * image whose owner record is authoritative over the ledger: the frame target's owned colour
     * image (#1494, VUID-VkImageMemoryBarrier-oldLayout-01197).
     * <p>
     * The owned image's moves are tracked by {@link GllessFrameTarget} in its own fields at record
     * time, and are reported to this ledger only as per-command-buffer pending notes. A pending note
     * whose recording is dropped or re-recorded never reaches {@code confirmed}, while the present
     * path's confirmed notes stop running for the owned image once presents borrow the swapchain
     * image - so {@code confirmed} can keep naming {@code COLOR_ATTACHMENT_OPTIMAL} over an image
     * that actually rests in {@code SHADER_READ_ONLY_OPTIMAL}, and the published-name walk's first
     * sampling barrier then declares the stale layout. The walk therefore drives the frame-owned
     * name's transition from the owner's record: before it transitions that name, it calls this with
     * the owner's layout, and the barrier that follows declares the owner's fact.
     *
     * @return whether the confirmed layout changed
     */
    static boolean syncConfirmedFromOwner(long image, int ownerLayout) {
        if (image == 0L || ownerLayout == VK_IMAGE_LAYOUT_UNDEFINED) {
            return false;
        }
        synchronized (VulkanForeignLayoutLedger.class) {
            VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(image);
            if (state == null || state.confirmed == ownerLayout) {
                return false;
            }
            state.confirmed = ownerLayout;
            foreignLayoutEpoch++;
            return true;
        }
    }

    // -- The owned frame image's choke-point reconcile (#1494, 01197 redesign, facet-01197redesign-1217) --
    //
    // PR #1894 put the owner reconcile in exactly one place: the published-name walk's sampling-side
    // branch in PresentSwapchain, reached only when a published name over the owned image is visited
    // there, is not pair-backed, and is not diverted to the hand-back or attach-skip branches. The
    // 1995-recipe acceptance leg (facet-01197leg-1217, 2026-12-17) still recorded one 01197 per run at
    // pause open, as transition #1 of the run, from VulkanGlTexture.transitionForeignLayout - the one
    // method every ensure*Layout call on a foreign wrapper funnels through, including callers outside
    // the walk (Lane2ImmediateRecorder's publishedChainOutput sampling, VulkanDirectGlSink's external
    // sampler preparation and side-rendering hand-backs). A reconcile that lives in one walk branch
    // cannot cover a barrier recorded by any other caller, and the walk's own divergence instrument
    // could not see it either: Discrim1957Probe is gated on -Dfacet.debug.probes containing
    // discrim1957, which the leg recipe does not set, and logOwnedDivergence also suppresses the
    // ledger==owner case even when both records are stale against the image's true resting layout.
    //
    // The redesign therefore moves the reconcile to the choke point: GllessFrameTarget registers its
    // owned colour image and a live source for its owner layout record (the saved owned layout while
    // a present borrow is live, the live tracked layout otherwise - the same definition the walk
    // used), and transitionForeignLayout reconciles the ledger's confirmed fact from that source
    // before it decides any barrier's oldLayout, whichever caller recorded it. The reconcile is
    // reported on this class's own bounded log channel (FACET_OWNED_LAYOUT_RECONCILE), not on the
    // probe-gated instrument, so a leg that never enables discrim1957 still shows every divergence
    // the choke point repaired.

    /** The frame target's owned colour image, registered by {@link GllessFrameTarget}; 0 when none is live. */
    static long ownedFrameImage;
    /** Live read of the owned image's owner layout record; see {@link #registerOwnedFrameImage}. */
    static java.util.function.IntSupplier ownedFrameLayoutSource;
    /**
     * Repair sink for the owned image's owner layout record, invoked when the choke-point reconcile
     * rejects the record as stale (#1494 residual after PR #1940): the record is reset to the
     * ledger's confirmed fact, so the stale value cannot propagate into the target's live tracked
     * layout when the borrow ends. Null when the registrant offered no sink.
     */
    static java.util.function.IntConsumer ownedFrameLayoutApplier;
    /** Choke-point reconciles rejected for lack of corroboration (the dropped-recording seat). */
    static long ownedFrameReconcileRejections;
    /**
     * Every layout a recording commit has ever applied to an image's confirmed fact (#1494
     * follow-up diagnostics, facet-2082follow-1217): a rejected owner advance whose layout is in
     * this set did reach the queue at some point, so the confirmed fact was lost or overtaken
     * after the fact - it was not an abandoned recording whose move never executed.
     */
    private static final java.util.Map<Long, java.util.Set<Integer>> COMMITTED_LAYOUT_HISTORY =
            new java.util.HashMap<>();
    /** The last pending target dropped for an image when a recording was abandoned or re-opened. */
    private static final java.util.Map<Long, Integer> LAST_DROPPED_LAYOUT = new java.util.HashMap<>();
    /**
     * Bounded journal of every ledger-visible event for the registered owned frame image
     * (#1494 q-2102 follow-up): the q-2101 acceptance leg's rejection carried
     * {@code ownerEverCommitted=false lastDropped=-1}, a signature three different seats share -
     * an owner advance written with no ledger note at all, a pending note replaced by a later
     * transition in the same recording before its commit (the commit then applies and remembers
     * only the final target), and a note placed on a recording that was removed by a path that
     * is neither commit nor abandon. The journal keeps the last events with their recording
     * tokens, and the rejection line prints it, so one leg run names the seat instead of the
     * signature. Only events for the registered owned image are kept, so the cost is bounded
     * and unrelated images pay nothing.
     */
    private static final int OWNED_JOURNAL_CAPACITY = 24;
    private static final java.util.ArrayDeque<String> OWNED_JOURNAL = new java.util.ArrayDeque<>();

    /** Appends one event to the owned image's journal; called only for that image's events. */
    static void facet$journalOwned(String event) {
        synchronized (VulkanForeignLayoutLedger.class) {
            while (OWNED_JOURNAL.size() >= OWNED_JOURNAL_CAPACITY) {
                OWNED_JOURNAL.pollFirst();
            }
            OWNED_JOURNAL.addLast(event);
        }
    }

    /** {@return the owned image's journal, oldest first, for the rejection line and contracts}. */
    static String facet$ownedJournal() {
        synchronized (VulkanForeignLayoutLedger.class) {
            return String.join(" | ", OWNED_JOURNAL);
        }
    }

    /** Whether {@code image} is the registered owned frame image (journal scope). */
    private static boolean isOwnedFrameImage(long image) {
        return image != 0L && image == ownedFrameImage;
    }
    private static int ownedFrameReconcileRejectionLogs;
    /** Choke-point reconciles that changed the confirmed fact (the divergence count a leg can read). */
    static long ownedFrameReconciles;
    private static int ownedFrameReconcileLogs;

    /**
     * Registers the frame target's owned colour image and the live source of its owner's layout
     * record, so {@link #reconcileOwnedFrameFromOwner(long)} can drive every barrier recorded on
     * that image from the owner's fact. Called by {@link GllessFrameTarget#create} for the live
     * target; a later registration replaces an earlier one (the frame target is recreated on resize).
     */
    static void registerOwnedFrameImage(long image, java.util.function.IntSupplier ownerLayoutSource) {
        registerOwnedFrameImage(image, ownerLayoutSource, null);
    }

    /**
     * Full form of {@link #registerOwnedFrameImage(long, java.util.function.IntSupplier)} with the
     * repair sink the reconcile calls when it rejects the owner record as stale.
     */
    static void registerOwnedFrameImage(long image, java.util.function.IntSupplier ownerLayoutSource,
            java.util.function.IntConsumer ownerLayoutApplier) {
        synchronized (VulkanForeignLayoutLedger.class) {
            ownedFrameImage = image;
            ownedFrameLayoutSource = ownerLayoutSource;
            ownedFrameLayoutApplier = ownerLayoutApplier;
        }
    }

    /** Drops the registration when the target that owned {@code image} is deleted. */
    static void clearOwnedFrameImage(long image) {
        synchronized (VulkanForeignLayoutLedger.class) {
            if (ownedFrameImage == image) {
                ownedFrameImage = 0L;
                ownedFrameLayoutSource = null;
                ownedFrameLayoutApplier = null;
            }
        }
    }

    /**
     * {@return whether an owner layout that disagrees with the confirmed fact is corroborated}:
     * some open layout recording still holds a pending transition of {@code image} to
     * {@code ownerLayout}, so the barrier that moves the image there is recorded in a live
     * recording and the owner's record-time advance describes a move that will execute.
     * <p>
     * The owner's record advances at record time (for example
     * {@code GllessFrameTarget.materializeBorrowedColorToOwned} sets the owned layout to
     * SHADER_READ_ONLY_OPTIMAL as it records its blit), while the ledger side of the same move is
     * only a pending note on that recording. A recording that is abandoned - explicitly, or
     * implicitly when the next recording opens on the same command-buffer handle - drops the
     * pending note but has no hook into the owner's field, and the recording snapshot's rollback
     * fires only on the frame coordinator's discard seats, not on this ledger-level abandon. The
     * uncorroborated residue is exactly the measured #1494 residual after PR #1940: owner=5 over
     * a confirmed (and real) layout of 2, which the reconcile then wrote into the ledger so the
     * next barrier declared a false oldLayout (VUID-01197). Device-free and package-private so
     * the rule can be tested without a GPU.
     */
    static boolean facet$ownerLayoutCorroborated(long image, int ownerLayout) {
        synchronized (VulkanForeignLayoutLedger.class) {
            VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(image);
            if (state != null && state.confirmed == ownerLayout) {
                return true;
            }
            for (LayoutRecording recording : RECORDINGS.values()) {
                int[] pending = recording.pending.get(image);
                if (pending != null && pending[1] == ownerLayout) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * {@return whether a recording commit has ever applied {@code layout} to {@code image}'s
     * confirmed fact} (#1494 follow-up diagnostics): at a choke-point rejection, this separates an
     * owner advance that reached the queue and was later lost or overtaken (this returns true)
     * from the abandoned-recording seat of PR #1941, whose move never executed (false, with the
     * dropped target in {@link #facet$lastDroppedLayout(long)}). Device-free, for contracts.
     */
    static boolean facet$everCommittedLayout(long image, int layout) {
        synchronized (VulkanForeignLayoutLedger.class) {
            java.util.Set<Integer> history = COMMITTED_LAYOUT_HISTORY.get(image);
            return history != null && history.contains(layout);
        }
    }

    /** {@return the last pending target dropped for {@code image}, or -1 when none was dropped}. */
    static int facet$lastDroppedLayout(long image) {
        synchronized (VulkanForeignLayoutLedger.class) {
            Integer dropped = LAST_DROPPED_LAYOUT.get(image);
            return dropped == null ? -1 : dropped;
        }
    }

    /** {@return the registered owned frame image, or 0 when none is registered} (device-free, for contracts). */
    static long registeredOwnedFrameImage() {
        synchronized (VulkanForeignLayoutLedger.class) {
            return ownedFrameImage;
        }
    }

    /**
     * Reconciles the confirmed layout of the registered owned frame image from its owner's record,
     * at the one point every foreign-layout barrier on it passes through
     * ({@link VulkanGlTexture}'s transition recording). A no-op for any other image, when no owner
     * source is registered, or when the owner has no fact ({@code UNDEFINED}). The owner's record
     * is read outside the ledger monitor (it is the frame target's own field read), the confirmed
     * fact is then repaired under it through {@link #syncConfirmedFromOwner}.
     *
     * @return whether the confirmed layout changed
     */
    static boolean reconcileOwnedFrameFromOwner(long image) {
        java.util.function.IntSupplier source;
        synchronized (VulkanForeignLayoutLedger.class) {
            if (image == 0L || image != ownedFrameImage || ownedFrameLayoutSource == null) {
                return false;
            }
            source = ownedFrameLayoutSource;
        }
        int ownerLayout = source.getAsInt();
        if (ownerLayout == VK_IMAGE_LAYOUT_UNDEFINED) {
            return false;
        }
        int ledgerWas = foreignLayoutOf(image);
        if (ownerLayout != ledgerWas && !facet$ownerLayoutCorroborated(image, ownerLayout)) {
            // #1494 residual after PR #1940: the owner record advanced at record time for a
            // recording that was then abandoned at this ledger's level (a re-opened or dropped
            // layout recording), so the move never executed and the confirmed fact - not the
            // owner record - names the image's real layout. Syncing here would manufacture the
            // divergence the reconcile exists to repair (measured: ledgerWas=2 owner=5 at pause
            // open, then one VUID-01197). Reject the stale record and repair it to the confirmed
            // fact through the registered sink, so it cannot propagate when the borrow ends.
            java.util.function.IntConsumer applier;
            synchronized (VulkanForeignLayoutLedger.class) {
                ownedFrameReconcileRejections++;
                applier = ownedFrameLayoutApplier;
                if (ownedFrameReconcileRejectionLogs < SHARED_LAYOUT_LOGS
                        || (ownedFrameReconcileRejections % SHARED_LAYOUT_PERIODIC == 0
                                && PeriodicLog.enabled())) {
                    ownedFrameReconcileRejectionLogs++;
                    System.out.println("[Facet] FACET_OWNED_LAYOUT_RECONCILE_REJECTED image=0x"
                            + Long.toHexString(image)
                            + " ledgerWas=" + ledgerWas + " owner=" + ownerLayout
                            + " ownerEverCommitted=" + facet$everCommittedLayout(image, ownerLayout)
                            + " lastDropped=" + facet$lastDroppedLayout(image)
                            + " count=" + ownedFrameReconcileRejections
                            + " journal=[" + facet$ownedJournal() + "]");
                }
            }
            if (applier != null) {
                applier.accept(ledgerWas);
            }
            return false;
        }
        boolean changed = syncConfirmedFromOwner(image, ownerLayout);
        if (changed) {
            synchronized (VulkanForeignLayoutLedger.class) {
                ownedFrameReconciles++;
                if (ownedFrameReconcileLogs < SHARED_LAYOUT_LOGS
                        || ownedFrameReconciles % SHARED_LAYOUT_PERIODIC == 0) {
                    boolean bounded = ownedFrameReconcileLogs < SHARED_LAYOUT_LOGS;
                    ownedFrameReconcileLogs++;
                    long second = System.currentTimeMillis() / 1000L;
                    // Bounded first lines stay; periodic repeats are opt-in. The probe below runs either way.
                    if (bounded || PeriodicLog.enabled()) {
                        System.out.println("[Facet] FACET_OWNED_LAYOUT_RECONCILE image=0x"
                                + Long.toHexString(image)
                                + " ledgerWas=" + ledgerWas + " owner=" + ownerLayout
                                + " count=" + ownedFrameReconciles + " eventSecond=" + second);
                    }
                    Discrim1494WalkProbe.reconcile(second);
                }
            }
        }
        return changed;
    }

    /**
     * {@return the {@code oldLayout} an owner-side barrier recorder may declare for {@code image}}:
     * the confirmed fact, after the choke-point reconcile has had its say over the owner's tracked
     * record ({@code ownerTrackedLayout}).
     * <p>
     * The frame target's own acquire recorder ({@code GllessFrameTarget.recordLayoutBarriers})
     * records its colour barrier directly from the owner's tracked layout field and never passes
     * through {@code VulkanGlTexture.transitionForeignLayout}, so the choke-point reconcile inside
     * that method cannot repair a stale owner record before this barrier reads it - and the
     * acquire's own {@code noteColorImageLayout} report resets the record right after the barrier,
     * erasing the divergence before any wrapper transition can see it. The q-2105 acceptance leg
     * (facet-1494recover-1218) measured exactly that shape: one VUID-01197 at pause open declaring
     * {@code SHADER_READ_ONLY_OPTIMAL} over an image resting in {@code COLOR_ATTACHMENT_OPTIMAL},
     * with zero FACET_OWNED_LAYOUT_RECONCILE and zero REJECTED lines in the whole run. Running the
     * reconcile here first applies the same corroboration rule as at the choke point: a
     * corroborated owner advance syncs the confirmed fact (the 2014 acceptance shape), an
     * uncorroborated one is rejected and the owner record is repaired through the registered sink,
     * and in both cases the two records agree afterwards, so the confirmed fact is the layout a
     * barrier recorded now may declare. Any other image (including the borrowed swapchain image
     * the target names while a present borrow is live) keeps the caller's tracked layout.
     * Device-free and package-private so the rule can be tested without a GPU.
     */
    static int facet$ownedBarrierSourceLayout(long image, int ownerTrackedLayout) {
        synchronized (VulkanForeignLayoutLedger.class) {
            if (image == 0L || image != ownedFrameImage || ownedFrameLayoutSource == null) {
                return ownerTrackedLayout;
            }
        }
        reconcileOwnedFrameFromOwner(image);
        synchronized (VulkanForeignLayoutLedger.class) {
            VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(image);
            return state == null ? ownerTrackedLayout : state.confirmed;
        }
    }

    /**
     * Whether the shared fact alone answers "the image is already in {@code wanted}".
     * <p>
     * True only when the accepted layout is {@code wanted} <em>and</em> no open recording holds a pending transition
     * for the image: a pending entry means some command buffer has asked for a different layout, and that request wins
     * when its submission is accepted, so the ledger still has to be read. The two facts are read without the class
     * monitor - {@code confirmed} is written under it and {@code openPending} is volatile - which is what makes this
     * the cheap form of {@link #foreignTransitionFrom} for a caller that only needs the skip decision.
     * <p>
     * Device-free and package-private so the rule can be tested without a GPU, like the rest of the ledger.
     */
    static boolean facet$layoutSettled(VulkanGlTexture.ForeignLayoutState state, int wanted) {
        return state != null && state.openPending == 0 && state.confirmed == wanted;
    }

    /**
     * Decides the {@code oldLayout} of a barrier that must leave a foreign image in {@code wanted}.
     * <p>
     * Pure: it changes nothing, so a barrier whose recording then fails leaves the ledger exactly as it was and the
     * retry declares the same source layout. The transition is registered by {@link #noteForeignTransition} once the
     * barrier is actually in the command buffer.
     *
     * @return the layout the barrier must declare as its source, or {@code -1} when the image is already (or will
     *         already be, through a barrier recorded earlier in this same command buffer) in {@code wanted}
     */
    static int foreignTransitionFrom(long commandBuffer, long image, int wanted) {
        synchronized (VulkanForeignLayoutLedger.class) {
            long key = image;
            LayoutRecording recording = RECORDINGS.get(commandBuffer);
            int current = confirmedOf(key);
            if (recording != null) {
                int[] pending = recording.pending.get(key);
                if (pending != null) {
                    current = pending[1];
                }
            }
            return current == wanted ? -1 : current;
        }
    }

    /**
     * Registers a barrier that was just recorded: the image will be in {@code to} if the submission carrying this
     * command buffer is accepted, and this is the layout a later transition in the same recording must chain from.
     * <p>
     * With no recording open for the command buffer one is opened as {@code unbound} and the fact is applied
     * immediately - the pre-N05 contract, kept so a caller that has not adopted the token API still works, and
     * counted in {@link #foreignLayoutSummary()} so a run says the binding is not in effect.
     *
     * @param from       the layout the barrier declared as its source
     * @param to         the layout the barrier leaves the image in
     * @param unboundOut receives whether the recording was unbound, for the caller's log line; may be {@code null}
     */
    static void noteForeignTransition(long commandBuffer, long image, int from, int to, boolean[] unboundOut) {
        boolean unbound = noteForeignTransition(commandBuffer, image, from, to);
        if (unboundOut != null) {
            unboundOut[0] = unbound;
        }
    }

    static boolean noteForeignTransition(long commandBuffer, long image, int from, int to) {
        synchronized (VulkanForeignLayoutLedger.class) {
            long key = image;
            long address = commandBuffer;
            LayoutRecording recording = RECORDINGS.get(address);
            if (recording == null) {
                recording = new LayoutRecording(commandBuffer, ++layoutRecordingIds, true);
                RECORDINGS.put(address, recording);
                foreignLayoutUnbound++;
                if (foreignLayoutUnbound <= 3 || (foreignLayoutUnbound % 500 == 0 && PeriodicLog.enabled())) {
                    System.out.println("[Facet] FACET_SHARED_LAYOUT_UNBOUND cmd=0x"
                            + Long.toHexString(commandBuffer) + " image=0x" + Long.toHexString(image)
                            + " (no submission token is open for this command buffer, so a recorded transition is"
                            + " treated as accepted at recording time; call VulkanGlTexture.beginLayoutRecording /"
                            + " commitLayoutRecording around the submission to bind it) count=" + foreignLayoutUnbound);
                }
            }
            int[] existing = recording.pending.get(key);
            if (existing != null) {
                existing[0] = from;
                existing[1] = to;
            } else {
                recording.pending.put(key, new int[] {from, to});
                VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(key);
                if (state != null) {
                    // A second transition for the same image in one recording replaces the entry rather than adding one:
                    // the pair of barriers executes in order, so only the last one decides the layout the recording leaves.
                    state.openPending++;
                }
            }
            if (recording.unbound) {
                VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(key);
                if (state != null) {
                    state.confirmed = to;
                }
            }
            foreignLayoutEpoch++;
            return recording.unbound;
        }
    }

    private static int confirmedOf(long image) {
        VulkanGlTexture.ForeignLayoutState state = FOREIGN_STATES.get(image);
        return state == null ? VK_IMAGE_LAYOUT_UNDEFINED : state.confirmed;
    }


    /**
     * Drops one wrapper's reference to its image's shared fact, removing the fact with the last wrapper.
     * <p>
     * A state the table no longer holds is a stale release: its fact was already removed with its last
     * wrapper, and the handle may since have been reused by a new image whose own fact now sits under the
     * same key. Removing by handle alone would evict that new fact, so a stale release changes nothing -
     * the same identity rule {@link #clearOwnedFrameImage(long)} applies to the owned-image registration.
     */
    static void releaseForeignImage(VulkanGlTexture.ForeignLayoutState state) {
        synchronized (VulkanForeignLayoutLedger.class) {
            if (state == null || FOREIGN_STATES.get(state.image) != state) {
                return;
            }
            state.wrappers--;
            if (state.wrappers <= 0) {
                FOREIGN_STATES.remove(state.image);
                foreignLayoutEpoch++;
            }
        }
    }
}
