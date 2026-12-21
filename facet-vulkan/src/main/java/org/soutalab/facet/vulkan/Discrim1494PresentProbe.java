package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.FacetDebugFlags;

/**
 * Diagnostic instrument for issue #1494's remaining question: the pause-open pure-black frame.
 * <p>
 * The walk2046 leg (2026-12-17) reproduced the black frame at frame 99 with every sampling-walk
 * visit on a pair image taking the by-design PAIR_SKIP route (dest GENERAL) and no published name
 * standing for the owned frame image, so neither the walk's transitions nor its borrow-live owned
 * rescue can be the seat, and the existing content probe - which only fires when a walk visit
 * names the owned image - structurally cannot fire on that frame. What no instrument recorded
 * is the present side: which image the black frame's present actually served, and whether that
 * image is the one the frame drew into.
 * <p>
 * This probe closes that blind spot at the two present seats in {@link PresentSwapchain}: one
 * bounded line per present naming the presented candidate, how it classifies against the
 * borrowed / frame-colour / owned images, and whether a present borrow was live. A leg that
 * reproduces the black frame can then read the flicker frame's own line and separate
 * "the present served an image the frame never drew" (present-side seat) from "the present
 * served the drawn image and it was still black" (draw-side seat).
 * <p>
 * Default OFF. Enable with -Dfacet.debug.probes=discrim1494present
 * (token inside the consolidated probes property; no new direct property).
 * All logs are bounded.
 */
public final class Discrim1494PresentProbe {
    public static final String TOKEN = "discrim1494present";
    private static final int PRESENT_LIMIT = 4096;
    private static int presentLines;
    private static boolean enabledCache;
    private static boolean enabledChecked;

    private Discrim1494PresentProbe() {}

    public static synchronized boolean enabled() {
        if (!enabledChecked) {
            enabledCache = FacetDebugFlags.probeBool(TOKEN);
            enabledChecked = true;
        }
        return enabledCache;
    }

    /**
     * Classifies the image a present serves against the images the frame could have drawn into.
     * Pure and device-free so the decision table is contract-testable.
     *
     * @param presented the image the present serves
     * @param borrowed  the live borrowed swapchain image, or 0 when no borrow is live
     * @param frameColor the frame target's current colour image
     * @param owned     the frame target's owned colour image, or 0 when unknown
     * @return one of {@code NONE}, {@code BORROWED}, {@code OWNED}, {@code FRAME_COLOR},
     *         {@code OTHER}
     */
    static String classify(long presented, long borrowed, long frameColor, long owned) {
        if (presented == 0L) {
            return "NONE";
        }
        if (borrowed != 0L && presented == borrowed) {
            return "BORROWED";
        }
        if (owned != 0L && presented == owned) {
            return "OWNED";
        }
        if (frameColor != 0L && presented == frameColor) {
            return "FRAME_COLOR";
        }
        return "OTHER";
    }

    public static synchronized void logPresent(long frameId, long presented, boolean borrowedFlag,
            long borrowedImage, long frameColor, long owned, boolean borrowLive) {
        if (!enabled() || presentLines >= PRESENT_LIMIT) return;
        presentLines++;
        System.out.println("[Facet] FACET_PRESENT_IDENTITY frame=" + frameId
                + " presented=0x" + Long.toHexString(presented)
                + " class=" + classify(presented, borrowedImage, frameColor, owned)
                + " borrowedFlag=" + borrowedFlag
                + " borrowed=0x" + Long.toHexString(borrowedImage)
                + " frameColor=0x" + Long.toHexString(frameColor)
                + " owned=0x" + Long.toHexString(owned)
                + " borrowLive=" + borrowLive);
    }

    // --- #1494 discrimination instruments (facet-1494instr-1218) ---
    // Three facts the earlier instruments could not separate, all recorded only while
    // this probe is enabled and all bounded/reset at each direct present:
    // (1) attach *declaration* (GllessFrameTarget.recordAcquireBarriers standing
    //     borrowedColorWritten) vs a real window pass *begin* on the borrowed image
    //     (Lane2ImmediateRecorder's vkCmdBeginRendering seat);
    // (2) which pending-batch entry kind/sequence received a folded present signal
    //     (VulkanContext.facet$attachPresentSignalToLastPending);
    // (3) the clearTarget / clear colour of the window pass that began on the
    //     borrowed image (a clear-only pass writes the fixed (0,0,0,0)).
    private static int instrLines;
    private static final int INSTR_LIMIT = 4096;
    private static int attachDeclares;
    private static boolean lastAttachClearPending;
    private static int borrowPassBegins;
    private static int borrowPassClearOnly;
    private static boolean lastBorrowPassClearTarget;

    // --- #1494 K1-K3 instruments (facet-1494instr2162b-1218, PREREG in
    // facet-1494seat2161-1218/RESULT.md) ---
    // K2: declare/begin seats. The declare seat is carried by a hint the acquire
    // caller sets around its recordAcquireBarriers call (PACK at the pack
    // recording seat, LANE1 at the Lane 1 stream's begin funnel); begins through
    // the shared dynamic-rendering funnel (Lane 1 + pack executor) are counted
    // under the same hint, and the Lane 2 window begin keeps the original seat.
    public static final int SEAT_OTHER = 0;
    public static final int SEAT_LANE1 = 1;
    public static final int SEAT_LANE2 = 2;
    public static final int SEAT_PACK = 3;
    private static final int SEAT_COUNT = 4;
    private static final int[] attachDeclaresBySeat = new int[SEAT_COUNT];
    private static final int[] borrowPassBeginsBySeat = new int[SEAT_COUNT];
    private static int declareSeatHint = SEAT_OTHER;
    private static int lastDeclareSeat = SEAT_OTHER;
    // K1/K3: the most recent folded-signal outcome, so the BLACK_AUDIT line for
    // the same present can carry it (K3) and the FOLDED_SIGNAL line itself
    // carries both slots (K1).
    private static boolean lastFolded;
    private static int lastFoldSlot = -1;
    private static int lastFoldPresentSlot = -1;

    /** Pure: names a declare/begin seat code. */
    static String seatName(int seat) {
        switch (seat) {
            case SEAT_LANE1: return "LANE1";
            case SEAT_LANE2: return "LANE2";
            case SEAT_PACK: return "PACK";
            default: return "OTHER";
        }
    }

    /** Pure: whether a folded signal's target slot is the presented frame's slot (K1 verdict). */
    static boolean slotsMatch(int foldSlot, int presentSlot) {
        return foldSlot >= 0 && presentSlot >= 0 && foldSlot == presentSlot;
    }

    // --- #1494 K4-K6 instruments (facet-1494instr-next-1218, PREREG in
    // facet-1494seat2169-1218/RESULT.md) ---
    // K4: the folded entry's batch serial and the recording frame generation it was
    // recorded for, joined against the presented frame's own generation: slot
    // equality (K1) cannot separate a previous generation's entry on the same
    // slot, a generation mismatch can (seat C').
    // K5: every borrow pass begin in the present interval records the acquire
    // serial of the borrow live at that moment, so begins carried over an
    // invalid/dropped present (whose early return skips the K2 counter reset)
    // name a different generation than the presented borrow (seat E').
    // K6: whether the folded entry carried a deferred (worker-resolved) command
    // batch, the last static check on seat D'.
    private static long lastFoldBatchSerial;
    private static long lastFoldEntryRecordingFrameId = -1L;
    private static long lastFoldPresentRecordingFrameId = -1L;
    private static boolean lastFoldHasDeferredBatch;
    private static int auditPendingCount = -1;
    private static long auditLastSubmittedBatchSerial;
    private static long borrowAcquireSequence;
    private static long currentBorrowAcquireSerial;
    private static long currentBorrowImage;
    private static long currentBorrowView;
    private static final int BEGIN_GENERATION_CAP = 8;
    private static final long[] beginAcquireSerials = new long[BEGIN_GENERATION_CAP];
    private static int beginAcquireSerialCount;
    private static boolean beginAcquireSerialOverflow;

    // --- #1494 K7-K9 instruments (facet-1494k7k9-1218, PREREG in
    // facet-1494nextseat-1218/RESULT.md) ---
    // K7: each borrow begin also records the VkCommandBuffer handle it was
    // recorded into; submitBatch reports, per batch serial, the CB handles it
    // actually submitted. The audit snapshot then names, for the black frame's
    // interval, the batch serial each begin CB was submitted in (or that it
    // was never submitted). K4/K5 proved recording facts only; this is the
    // submission fact seat F' turns on.
    // K8: after the interval's first borrow begin, a census of the three
    // content-destroying recordings that can target the borrowed image:
    // vkCmdClearColorImage, vkCmdClearAttachments (colour), and an
    // oldLayout=UNDEFINED image barrier, each with its recording seat (seat G').
    // K9: the draw total (DrawCounters) accumulated between each borrow
    // begin and its matching funnel endRendering, summed over the interval's
    // borrow passes (seat H': a begin with no draws behind it).
    private static final int BEGIN_CB_CAP = 16;
    private static final long[] beginCbHandles = new long[BEGIN_CB_CAP];
    private static int beginCbCount;
    private static boolean beginCbOverflow;
    // K7 registry cap: 128 in the leg2180 run, where the registry filled and
    // submitCbOverflow made already-submitted CBs read as unsubmitted (seat F'
    // left undecided for exactly that reason). 8192 entries cover a full leg's
    // submits (leg2180: 465 batches) with wide headroom; overflow past it still
    // flags rather than silently evicting.
    private static final int SUBMIT_CB_CAP = 8192;
    private static final long[] submittedCbHandles = new long[SUBMIT_CB_CAP];
    private static final long[] submittedCbBatches = new long[SUBMIT_CB_CAP];
    private static int submittedCbCount;
    private static boolean submittedCbOverflow;
    public static final int CLEAR_COLOR_IMAGE = 0;
    public static final int CLEAR_ATTACHMENTS = 1;
    public static final int UNDEFINED_BARRIER = 2;
    private static final int CLEAR_KIND_COUNT = 3;
    private static final int[] postBeginClears = new int[CLEAR_KIND_COUNT];
    private static String lastPostBeginClearSeat = "none";
    private static long openBorrowPassCb;
    private static long openBorrowPassDrawSnapshot;
    private static long borrowPassDraws;
    private static int borrowPassesClosed;
    // Audit snapshot, taken in logPresentInstr (which runs before the
    // BLACK_AUDIT line of the same present, exactly like the K4 fold fields).
    private static String auditK7Text = "beginBatches=none unsubmittedBegins=0 beginCbOverflow=false submitCbOverflow=false";
    private static String auditK8Text = "postBeginClearColorImage=0 postBeginClearAttachments=0 postBeginUndefinedBarrier=0 lastPostBeginClearSeat=none";
    private static String auditK9Text = "borrowPassDraws=0 borrowPassesClosed=0 borrowPassOpen=false";

    // --- #1494 K9b/K10 instruments (facet-1494k9bk10-1218, PREREG in
    // facet-1494vis-1218/RESULT.md) ---
    // K9b: per-CB draw windows over the recorded-draw census (DrawCounters'
    // Lane1/Lane2/pack issuance seats). The K9 single window kept only the
    // first begin's snapshot and its source counter never saw the borrow
    // pass's real draws; K9b keeps one snapshot per begin CB (bounded) and
    // sums each window's delta at its matching end.
    private static final int WINDOW_CB_CAP = 16;
    private static final long[] windowCbs = new long[WINDOW_CB_CAP];
    private static final long[] windowSnapshots = new long[WINDOW_CB_CAP];
    private static int windowCount;
    private static boolean windowOverflow;
    private static long borrowPassDrawsK9b;
    private static int borrowPassesClosedK9b;
    // K10: batch serial -> timeline value registry (fed by submitBatch via
    // noteSubmittedBatch), and the frame timeline's GPU-completed value read
    // immediately after each direct present returns, keyed by that present's
    // fold batch serial. The audit snapshot joins the two for the black
    // frame's fold batch: completed < foldTimeline means the fold batch had
    // not completed when its present returned.
    private static final int BATCH_TIMELINE_CAP = 8192;
    private static final long[] submittedBatchSerials = new long[BATCH_TIMELINE_CAP];
    private static final long[] submittedBatchTimelineValues = new long[BATCH_TIMELINE_CAP];
    private static int submittedBatchCount;
    private static boolean submittedBatchOverflow;
    private static final int PRESENT_RETURN_CAP = 256;
    private static final long[] presentReturnSerials = new long[PRESENT_RETURN_CAP];
    private static final long[] presentReturnCompletedValues = new long[PRESENT_RETURN_CAP];
    private static int presentReturnCount;
    private static String auditK10Text = "foldTimelineValue=0 presentCompletedValue=-1"
            + " beginCbRegistered=0 beginCbMatched=0 beginCbCrossCheckDiff=0";

    // --- #1494 K11 instrument (facet-1494k11-1218, PREREG in
    // facet-1494nextseat2-1218/RESULT.md) ---
    // K9b counts the draws recorded while a borrow window was open, with no
    // target or submission filter; K7 joins only the begin CBs. K11 keeps a
    // per-begin table (begin CB x attachment image/view x per-CB draw count,
    // the draw side fed by DrawCounters' CB attribution) and joins each
    // target CB against the K7 submission registry at present time, splitting
    // the interval's draws into submitted-by-fold / not-submitted / late /
    // other-target, plus the writers K9b cannot see at all (Lane 3 sink,
    // HUD composite, vanilla post chain) as interval deltas of their own
    // counters.
    private static final int K11_BEGIN_CAP = 32;
    private static final long[] k11BeginCbs = new long[K11_BEGIN_CAP];
    private static final long[] k11BeginImages = new long[K11_BEGIN_CAP];
    private static final long[] k11BeginViews = new long[K11_BEGIN_CAP];
    private static final long[] k11BeginSnapshots = new long[K11_BEGIN_CAP];
    private static int k11BeginCount;
    private static boolean k11BeginOverflow;
    private static long k11PrevRecordedDraws = -1L;
    private static long k11PrevLane3Draws = -1L;
    private static long k11PrevHudComposites = -1L;
    private static long k11PrevVanillaPostPasses = -1L;
    private static String auditK11Text = "k11TargetDrawsSubmittedByFold=0 k11TargetDrawsNotSubmitted=0"
            + " k11OtherTargetDraws=0 k11LateDraws=0 k11UncountedWriterDraws=0 k11Band=INSTRUMENT_FAIL";

    /** Pure: K11 submission class of a CB's batch against the fold batch (0 submitted, 1 never, 2 late). */
    static int classifyK11Batch(long batch, long foldBatch) {
        if (batch <= 0L) return 1;
        if (foldBatch > 0L && batch > foldBatch) return 2;
        return 0;
    }

    /**
     * Pure: the PREREG verdict band for one interval's K11 sums. All-zero is
     * an instrument failure (the leg must not judge); a submitted target draw
     * rejects the record/submit/target gap only when no uncounted writer
     * fired in the same interval.
     */
    static String k11Band(long submitted, long notSubmitted, long other, long late, long uncounted) {
        if (submitted + notSubmitted + other + late == 0L) return "INSTRUMENT_FAIL";
        if (submitted >= 1L) {
            return uncounted == 0L ? "RESIDUAL_REJECTED" : "SUBMITTED_WITH_UNCOUNTED_WRITERS";
        }
        if (other >= 1L && notSubmitted + late == 0L) return "OTHER_TARGET";
        if (notSubmitted + late >= 1L && other == 0L) return "NOT_SUBMITTED";
        return "MIXED_TARGET_AND_SUBMISSION_GAP";
    }

    /**
     * K11: records one pass begin (any target) into the attribution table:
     * the CB, its first colour attachment image/view, and the CB's per-CB
     * recorded-draw count at begin time. A repeat begin on a CB already in
     * the table keeps the first entry. An image of 0 is resolved against the
     * live borrow when the view is the borrowed view.
     */
    public static synchronized void noteK11Begin(long cbHandle, long image, long view) {
        if (!enabled()) return;
        if (cbHandle == 0L) return;
        if (windowIndexOf(k11BeginCbs, k11BeginCount, cbHandle) >= 0) return;
        if (image == 0L && view != 0L && view == currentBorrowView) image = currentBorrowImage;
        if (k11BeginCount < K11_BEGIN_CAP) {
            k11BeginCbs[k11BeginCount] = cbHandle;
            k11BeginImages[k11BeginCount] = image;
            k11BeginViews[k11BeginCount] = view;
            k11BeginSnapshots[k11BeginCount] = DrawCounters.recordedDrawsForCb(cbHandle);
            k11BeginCount++;
        } else {
            k11BeginOverflow = true;
        }
    }

    private static long k11Delta(long now, long prev) {
        return prev < 0L ? 0L : Math.max(0L, now - prev);
    }

    private static String computeK11Text() {
        long submitted = 0L;
        long notSubmitted = 0L;
        long other = 0L;
        long late = 0L;
        long accounted = 0L;
        for (int i = 0; i < k11BeginCount; i++) {
            long delta = Math.max(0L,
                    DrawCounters.recordedDrawsForCb(k11BeginCbs[i]) - k11BeginSnapshots[i]);
            accounted += delta;
            boolean target = (currentBorrowView != 0L && k11BeginViews[i] == currentBorrowView)
                    || (currentBorrowImage != 0L && k11BeginImages[i] == currentBorrowImage);
            if (!target) {
                other += delta;
                continue;
            }
            long batch = submittedBatchFor(submittedCbHandles, submittedCbBatches,
                    submittedCbCount, k11BeginCbs[i]);
            int cls = classifyK11Batch(batch, lastFoldBatchSerial);
            if (cls == 0) submitted += delta;
            else if (cls == 1) notSubmitted += delta;
            else late += delta;
        }
        // Recorded draws no begun CB in this interval accounts for cannot be
        // shown to target the presented image; they join the other-target sum.
        long intervalRecorded = k11Delta(DrawCounters.recordedDraws(), k11PrevRecordedDraws);
        other += Math.max(0L, intervalRecorded - accounted);
        long lane3 = k11Delta(BackendCallCounters.lane3Draws(), k11PrevLane3Draws);
        long hud = k11Delta(org.soutalab.facet.vulkan.hud.HudCacheRuntime.compositesRecorded(),
                k11PrevHudComposites);
        long post = k11Delta(VanillaPostExecutor.totalPassesExecuted(), k11PrevVanillaPostPasses);
        long uncounted = lane3 + hud + post;
        return "k11TargetDrawsSubmittedByFold=" + submitted
                + " k11TargetDrawsNotSubmitted=" + notSubmitted
                + " k11OtherTargetDraws=" + other
                + " k11LateDraws=" + late
                + " k11UncountedWriterDraws=" + uncounted
                + " k11Lane3Draws=" + lane3
                + " k11HudComposites=" + hud
                + " k11VanillaPostPasses=" + post
                + " k11BeginOverflow=" + k11BeginOverflow
                + " k11CbDrawOverflow=" + DrawCounters.cbDrawOverflow()
                + " k11Band=" + k11Band(submitted, notSubmitted, other, late, uncounted);
    }

    // --- #1494 K12 instrument (facet-1494k12-1218, PREREG in
    // facet-1494k12-1218/PREREG.md) ---
    // K11 counts the uncounted writers (Lane 3 DirectGL sink draws, HUD
    // composites) only as interval deltas of global counters: no target
    // image, no timing against the fold. K12 records one event per writer
    // firing at record time (writer kind x CB handle x target image, the
    // image 0 when the seat cannot name it) and joins each event's CB
    // against the K7 submission registry at audit time, splitting the
    // events per writer into target-by-fold / target-not-submitted /
    // target-late / other-target / unknown-target.
    static final int K12_WRITER_LANE3 = 1;
    static final int K12_WRITER_HUD = 2;
    // K13b: the deferred-replay HUD composite seat (writer kind REPLAY) records
    // through the same K12 event table but is reported in its own fields, so the
    // pre-registered K12 band over LANE3/HUD sums is unchanged.
    static final int K12_WRITER_REPLAY = 3;
    private static final int K12_EVENT_CAP = 4096;
    private static final int[] k12EventWriters = new int[K12_EVENT_CAP];
    private static final long[] k12EventCbs = new long[K12_EVENT_CAP];
    private static final long[] k12EventImages = new long[K12_EVENT_CAP];
    private static int k12EventCount;
    private static boolean k12Overflow;
    private static String auditK12Text = "k12Band=INSTRUMENT_FAIL";

    /** Pure: the PREREG K12 verdict band for one interval's writer sums. */
    static String k12Band(long targetByFold, long targetNotSubmitted, long targetLate,
                          long other, long unknown) {
        if (targetByFold + targetNotSubmitted + targetLate + other + unknown == 0L) {
            return "INSTRUMENT_FAIL";
        }
        if (targetByFold >= 1L) return "WRITER_TARGET_BYFOLD";
        if (targetNotSubmitted + targetLate >= 1L) return "WRITER_TARGET_UNSUBMITTED";
        return "WRITER_OVERWRITE_REJECTED";
    }

    private static synchronized void noteK12Event(int writer, long cbHandle, long image) {
        if (!enabled()) return;
        if (k12EventCount < K12_EVENT_CAP) {
            k12EventWriters[k12EventCount] = writer;
            k12EventCbs[k12EventCount] = cbHandle;
            k12EventImages[k12EventCount] = image;
            k12EventCount++;
        } else {
            k12Overflow = true;
        }
    }

    /** K12: one accepted Lane 3 DirectGL sink draw (the Lane3FrameTargetCensus seat). */
    public static void noteK12Lane3Draw(long cbHandle, long image) {
        noteK12Event(K12_WRITER_LANE3, cbHandle, image);
    }

    /** K12: one HUD cache composite whose destination identity was captured. */
    public static void noteK12HudComposite(long cbHandle, long image) {
        noteK12Event(K12_WRITER_HUD, cbHandle, image);
    }

    /** K13b: one deferred-replay HUD composite that actually composited. */
    public static void noteK12HudReplayComposite(long cbHandle, long image) {
        noteK12Event(K12_WRITER_REPLAY, cbHandle, image);
    }

    private static String computeK12Text() {
        // Per writer: [targetByFold, targetNotSubmitted, targetLate, other, unknown]
        long[][] sums = new long[4][5];
        for (int i = 0; i < k12EventCount; i++) {
            int w = k12EventWriters[i];
            if (w < 1 || w > 3) continue;
            long image = k12EventImages[i];
            int slot;
            if (image == 0L) {
                slot = 4;
            } else if (currentBorrowImage != 0L && image == currentBorrowImage) {
                long batch = submittedBatchFor(submittedCbHandles, submittedCbBatches,
                        submittedCbCount, k12EventCbs[i]);
                slot = classifyK11Batch(batch, lastFoldBatchSerial);
            } else {
                slot = 3;
            }
            sums[w][slot]++;
        }
        long targetByFold = sums[1][0] + sums[2][0];
        long targetNot = sums[1][1] + sums[2][1];
        long targetLate = sums[1][2] + sums[2][2];
        long other = sums[1][3] + sums[2][3];
        long unknown = sums[1][4] + sums[2][4];
        return "k12Lane3TargetByFold=" + sums[1][0]
                + " k12Lane3TargetNotSubmitted=" + sums[1][1]
                + " k12Lane3TargetLate=" + sums[1][2]
                + " k12Lane3Other=" + sums[1][3]
                + " k12Lane3Unknown=" + sums[1][4]
                + " k12HudTargetByFold=" + sums[2][0]
                + " k12HudTargetNotSubmitted=" + sums[2][1]
                + " k12HudTargetLate=" + sums[2][2]
                + " k12HudOther=" + sums[2][3]
                + " k12HudUnknown=" + sums[2][4]
                + " k12ReplayTargetByFold=" + sums[3][0]
                + " k12ReplayTargetNotSubmitted=" + sums[3][1]
                + " k12ReplayTargetLate=" + sums[3][2]
                + " k12ReplayOther=" + sums[3][3]
                + " k12ReplayUnknown=" + sums[3][4]
                + " k12Overflow=" + k12Overflow
                + " k12Band=" + k12Band(targetByFold, targetNot, targetLate, other, unknown);
    }

    static String clearKindName(int kind) {
        switch (kind) {
            case CLEAR_COLOR_IMAGE: return "ClearColorImage";
            case CLEAR_ATTACHMENTS: return "ClearAttachments";
            case UNDEFINED_BARRIER: return "UndefinedBarrier";
            default: return "Unknown";
        }
    }

    /** Pure: the batch serial a CB handle was last submitted in, or 0 when never submitted. */
    static long submittedBatchFor(long[] handles, long[] batches, int count, long handle) {
        if (handle == 0L) return 0L;
        for (int i = count - 1; i >= 0; i--) {
            if (handles[i] == handle) return batches[i];
        }
        return 0L;
    }

    /** Pure: whether every begin CB in the interval was submitted at or before the fold batch (K7 verdict helper). */
    static boolean allBeginsSubmittedBy(long[] beginBatches, int count, boolean overflow, long foldBatch) {
        if (overflow || count <= 0 || foldBatch <= 0L) return false;
        for (int i = 0; i < count; i++) {
            if (beginBatches[i] <= 0L || beginBatches[i] > foldBatch) return false;
        }
        return true;
    }

    /** Pure: index of {@code cb} in the window table, or -1 (K9b window lookup). */
    static int windowIndexOf(long[] cbs, int count, long cb) {
        if (cb == 0L) return -1;
        for (int i = 0; i < count; i++) {
            if (cbs[i] == cb) return i;
        }
        return -1;
    }

    /** Pure: the timeline value a batch serial will signal, or 0 when unregistered (K10). */
    static long timelineValueForSerial(long[] serials, long[] values, int count, long serial) {
        if (serial <= 0L) return 0L;
        for (int i = count - 1; i >= 0; i--) {
            if (serials[i] == serial) return values[i];
        }
        return 0L;
    }

    /** Pure: the GPU-completed timeline value read just after the present of {@code serial}'s fold batch returned, or -1 when unrecorded (K10). */
    static long presentCompletedForSerial(long[] serials, long[] values, int count, long serial) {
        if (serial <= 0L) return -1L;
        for (int i = count - 1; i >= 0; i--) {
            if (serials[i] == serial) return values[i];
        }
        return -1L;
    }

    /** Pure: begin CBs registered in the interval minus those the K7 registry matched to a submission (K10 cross-check). */
    static int crossCheckDiff(int registered, int matched) {
        return Math.max(0, registered - matched);
    }

    /**
     * K10: records the frame timeline's GPU-completed value read immediately
     * after a direct present returned, keyed by that present's fold batch
     * serial (the probe's last recorded fold). Called from the direct-present
     * seat in VulkanSwapchain only.
     */
    public static synchronized void notePresentReturned(long completedValue) {
        if (!enabled() || lastFoldBatchSerial <= 0L) return;
        long serial = lastFoldBatchSerial;
        int existing = -1;
        for (int i = presentReturnCount - 1; i >= 0; i--) {
            if (presentReturnSerials[i] == serial) { existing = i; break; }
        }
        if (existing >= 0) {
            presentReturnCompletedValues[existing] = completedValue;
        } else if (presentReturnCount < PRESENT_RETURN_CAP) {
            presentReturnSerials[presentReturnCount] = serial;
            presentReturnCompletedValues[presentReturnCount] = completedValue;
            presentReturnCount++;
        } else {
            System.arraycopy(presentReturnSerials, 1, presentReturnSerials, 0, PRESENT_RETURN_CAP - 1);
            System.arraycopy(presentReturnCompletedValues, 1, presentReturnCompletedValues, 0,
                    PRESENT_RETURN_CAP - 1);
            presentReturnSerials[PRESENT_RETURN_CAP - 1] = serial;
            presentReturnCompletedValues[PRESENT_RETURN_CAP - 1] = completedValue;
        }
    }

    private static int beginCbMatchedCount() {
        int matched = 0;
        for (int i = 0; i < beginCbCount; i++) {
            if (submittedBatchFor(submittedCbHandles, submittedCbBatches, submittedCbCount,
                    beginCbHandles[i]) > 0L) matched++;
        }
        return matched;
    }

    private static String computeK10Text() {
        int matched = beginCbMatchedCount();
        return "foldTimelineValue=" + timelineValueForSerial(submittedBatchSerials,
                        submittedBatchTimelineValues, submittedBatchCount, lastFoldBatchSerial)
                + " presentCompletedValue=" + presentCompletedForSerial(presentReturnSerials,
                        presentReturnCompletedValues, presentReturnCount, lastFoldBatchSerial)
                + " beginCbRegistered=" + beginCbCount
                + " beginCbMatched=" + matched
                + " beginCbCrossCheckDiff=" + crossCheckDiff(beginCbCount, matched);
    }

    private static String computeK9bText() {
        long draws = borrowPassDrawsK9b;
        long now = DrawCounters.recordedDraws();
        for (int i = 0; i < windowCount; i++) {
            draws += Math.max(0L, now - windowSnapshots[i]);
        }
        return "k9bDraws=" + draws + " k9bPassesClosed=" + borrowPassesClosedK9b
                + " k9bWindowsOpen=" + windowCount + " k9bWindowOverflow=" + windowOverflow
                + " k9bLane1=" + DrawCounters.lane1Draws()
                + " k9bLane2=" + DrawCounters.lane2Draws()
                + " k9bPack=" + DrawCounters.packDraws();
    }

    /** K7: records that batch {@code batchSerial} submitted the given CB handles. Called from submitBatch only. */
    public static synchronized void noteSubmittedBatch(long batchSerial, long[] cbHandles, int cbCount) {
        noteSubmittedBatch(batchSerial, cbHandles, cbCount, 0L);
    }

    /** K10: as {@link #noteSubmittedBatch(long, long[], int)}, also registering the batch's timeline value. */
    public static synchronized void noteSubmittedBatch(long batchSerial, long[] cbHandles, int cbCount,
            long timelineValue) {
        if (!enabled() || batchSerial <= 0L) return;
        if (timelineValue > 0L) {
            int existing = -1;
            for (int i = submittedBatchCount - 1; i >= 0; i--) {
                if (submittedBatchSerials[i] == batchSerial) { existing = i; break; }
            }
            if (existing >= 0) {
                submittedBatchTimelineValues[existing] = timelineValue;
            } else if (submittedBatchCount < BATCH_TIMELINE_CAP) {
                submittedBatchSerials[submittedBatchCount] = batchSerial;
                submittedBatchTimelineValues[submittedBatchCount] = timelineValue;
                submittedBatchCount++;
            } else {
                submittedBatchOverflow = true;
            }
        }
        for (int i = 0; i < cbCount; i++) {
            long handle = cbHandles[i];
            if (handle == 0L) continue;
            if (submittedCbCount < SUBMIT_CB_CAP) {
                submittedCbHandles[submittedCbCount] = handle;
                submittedCbBatches[submittedCbCount] = batchSerial;
                submittedCbCount++;
            } else {
                // Overwrite the oldest mapping for this handle if present, else flag overflow.
                long existing = submittedBatchFor(submittedCbHandles, submittedCbBatches, submittedCbCount, handle);
                if (existing == 0L) submittedCbOverflow = true;
                for (int j = submittedCbCount - 1; j >= 0; j--) {
                    if (submittedCbHandles[j] == handle) { submittedCbBatches[j] = batchSerial; break; }
                }
            }
        }
    }

    /** K8: one content-destroying recording against the borrowed image after its first begin. */
    public static synchronized void notePostBeginClear(int kind, String seat) {
        if (!enabled() || borrowPassBegins <= 0 || kind < 0 || kind >= CLEAR_KIND_COUNT) return;
        postBeginClears[kind]++;
        lastPostBeginClearSeat = seat + "/" + clearKindName(kind);
        // K17b: every caller of this seat already gates on the borrowed
        // (presented) image, so the recording is presented-image-only; it is
        // a post-content overwrite only once content was recorded on that
        // image earlier in this interval (recording order, via live draws).
        if (k17AnyContentOnPresented(k17LedgerDraws(), k16Images, k13LedgerCount, currentBorrowImage)) {
            if (kind == UNDEFINED_BARRIER) k17PostContentUndefined++;
            else k17PostContentClears++;
        }
    }

    /** K9: closes the open borrow pass (funnel endRendering seat) and accumulates its draws. */
    public static synchronized void noteBorrowPassEnd(long cbHandle) {
        if (!enabled()) return;
        closeOpenK32PairPass(k32TotalDraws());
        noteK20BracketEnd(cbHandle);
        // K9b: close this CB's own window, whichever CB ends (the K9 single
        // window below only ever tracked the first open CB).
        if (cbHandle != 0L) {
            int idx = windowIndexOf(windowCbs, windowCount, cbHandle);
            if (idx >= 0) {
                borrowPassDrawsK9b += Math.max(0L,
                        DrawCounters.recordedDraws() - windowSnapshots[idx]);
                borrowPassesClosedK9b++;
                windowCount--;
                windowCbs[idx] = windowCbs[windowCount];
                windowSnapshots[idx] = windowSnapshots[windowCount];
            }
        }
        if (openBorrowPassCb == 0L) return;
        if (cbHandle != 0L && cbHandle != openBorrowPassCb) return;
        borrowPassDraws += Math.max(0L, DrawCounters.totalDraws() - openBorrowPassDrawSnapshot);
        borrowPassesClosed++;
        openBorrowPassCb = 0L;
    }

    private static String computeK7Text() {
        StringBuilder batches = new StringBuilder();
        int unsubmitted = 0;
        long[] resolved = new long[Math.max(1, beginCbCount)];
        for (int i = 0; i < beginCbCount; i++) {
            long b = submittedBatchFor(submittedCbHandles, submittedCbBatches, submittedCbCount, beginCbHandles[i]);
            resolved[i] = b;
            if (b <= 0L) unsubmitted++;
            boolean dup = false;
            for (int j = 0; j < i; j++) if (resolved[j] == b && b > 0L) dup = true;
            if (b > 0L && !dup) {
                if (batches.length() > 0) batches.append(',');
                batches.append(b);
            }
        }
        return "beginBatches=" + (batches.length() == 0 ? "none" : batches.toString())
                + " unsubmittedBegins=" + unsubmitted
                + " beginCbOverflow=" + beginCbOverflow
                + " submitCbOverflow=" + submittedCbOverflow
                + " allBeginsSubmittedByFold=" + allBeginsSubmittedBy(resolved, beginCbCount,
                        beginCbOverflow, lastFoldBatchSerial);
    }

    private static String computeK8Text() {
        return "postBeginClearColorImage=" + postBeginClears[CLEAR_COLOR_IMAGE]
                + " postBeginClearAttachments=" + postBeginClears[CLEAR_ATTACHMENTS]
                + " postBeginUndefinedBarrier=" + postBeginClears[UNDEFINED_BARRIER]
                + " lastPostBeginClearSeat=" + lastPostBeginClearSeat;
    }

    private static String computeK9Text() {
        long draws = borrowPassDraws;
        boolean open = openBorrowPassCb != 0L;
        if (open) draws += Math.max(0L, DrawCounters.totalDraws() - openBorrowPassDrawSnapshot);
        return "borrowPassDraws=" + draws + " borrowPassesClosed=" + borrowPassesClosed
                + " borrowPassOpen=" + open;
    }


    // --- #1494 K13 instruments (facet-1494k13-1218, PREREG in
    // facet-1494seat2217-1218/RESULT.md) ---
    // K13a: every borrow pass begin records the *actual* VkAttachmentLoadOp its
    // rendering info carried (not a proxy flag: the Lane 2 window seat used to
    // pass hudCacheClear, a HUD-cache flag, so a Lane 2 window that opened the
    // borrowed image with loadOp=CLEAR was invisible). The last 8 windows of
    // the interval are kept as a ledger (sequence x seat x loadOp x draws
    // recorded while the window was open, draws from the recorded-draw census
    // delta to the next window's snapshot), so the BLACK_AUDIT line names the
    // interval's final borrow window: seat F is a last window with
    // loadOp=CLEAR and at most one draw.
    public static final int LOADOP_LOAD = 0;
    public static final int LOADOP_CLEAR = 1;
    public static final int LOADOP_DONT_CARE = 2;
    private static final int K13_LEDGER_CAP = 8;
    private static final int[] k13Seqs = new int[K13_LEDGER_CAP];
    private static final int[] k13Seats = new int[K13_LEDGER_CAP];
    private static final int[] k13LoadOps = new int[K13_LEDGER_CAP];
    // K14 (facet-1494k14-1218, PREREG in facet-1494k13follow-1218/RESULT.md):
    // each ledger window also carries the attachment's initialLayout and
    // storeOp, so seat G (empty LOAD windows that leave only a layout
    // transition behind) can be judged on whether the added windows'
    // initialLayout was UNDEFINED and whether a transition after the last
    // content-sized draw discarded content. -1 = not recorded (legacy seats).
    private static final int[] k14InitialLayouts = new int[K13_LEDGER_CAP];
    private static final int[] k14StoreOps = new int[K13_LEDGER_CAP];
    // K16 (facet-1494k16instr-1218, PREREG in facet-1494k15seat-1218/PREREG-K16.md):
    // each ledger window also carries the target image handle its colour
    // attachment named at window begin, so the audit line can split the
    // interval's windows by whether they opened on the image this present
    // actually presented (the K13 ledger carried no image identity, which is
    // where the K15 static separation stopped). 0 = not recorded (legacy
    // seats); an unrecorded window counts as neither on- nor off-presented.
    private static final long[] k16Images = new long[K13_LEDGER_CAP];
    private static final long[] k13Snapshots = new long[K13_LEDGER_CAP];
    private static int k13LedgerCount;
    private static int k13NextSeq;
    private static boolean k13LedgerOverflow;
    private static String auditK13Text = "k13Windows=none k13LastLoadOp=NONE k13LastDraws=0"
            + " k13Band=NO_WINDOWS k13LedgerOverflow=false";

    // --- #1494 K17 instruments (facet-1494k17impl-1218, design in
    // facet-1494k17design-1218/K17-DESIGN.md, verdict bands pre-registered in
    // PREREG-K17.md and unchanged here) ---
    // K17a: each ledger window also carries the handle of the CB it was
    // recorded into, so the audit text can name the submission batch of the
    // interval's content window (the last window with at least one recorded
    // draw whose target is the presented image) and that batch's timeline
    // value / GPU-completed value read just after its present returned (the
    // K10 registry and present-return table, joined exactly as K10 joins the
    // fold batch). A batch of 0 means the content window's CB was never
    // submitted (or the window predates the registries).
    private static final long[] k17CbHandles = new long[K13_LEDGER_CAP];
    // K17b: presented-image-only post-content overwrite census. The K8 seats
    // that feed notePostBeginClear already gate on the borrowed (presented)
    // image; a seat's recording counts here only once a content window on
    // that same image has recorded draws, i.e. in recording order after the
    // content. A LOAD_OP_CLEAR window begin on the presented image after
    // content counts the same way at its begin seat. Counters, not ledger
    // entries, so windows beyond the ledger's last 8 are still counted.
    private static int k17PostContentClears;
    private static int k17PostContentUndefined;
    private static String auditK17Text = "k17ContentBatch=0 k17ContentTimelineDone=0/-1"
            + " k17PostContentClearOnPresented=0 k17PostContentUndefinedOnPresented=0";
    // RB-A: the present-number window the leg fixes before the run (PREREG:
    // computed from the pause-open transition tick). Carried as key=value
    // tokens inside the same probes property as the arming token, so no new
    // direct property exists. No window armed means RB-A never fires.
    private static boolean k17WindowChecked;
    private static int k17WindowFrom;
    private static int k17WindowTo;
    private static int k17RbaLines;
    private static final int K17_RBA_LIMIT = 64;

    /** Pure: whether {@code present} is inside the leg-fixed RB-A window (K17). */
    static boolean k17InWindow(int present, int from, int to) {
        if (from <= 0 && to <= 0) return false;
        if (from > 0 && present < from) return false;
        if (to > 0 && present > to) return false;
        return true;
    }

    /** Pure: how many of {@code pixels} are pure black (RGB all zero), the BLACK_AUDIT definition (K17). */
    static long k17CountBlackPixels(int[] pixels) {
        if (pixels == null) return 0L;
        long black = 0L;
        for (int pixel : pixels) {
            if ((pixel & 0x00FFFFFF) == 0) black++;
        }
        return black;
    }

    /** Pure: one RB-A readback line's text form (K17). */
    static String k17RbaText(int present, long frameId, long image, long blackPixels, long totalPixels) {
        return "FACET_K17_RBA present=" + present + " frame=" + frameId
                + " image=0x" + Long.toHexString(image)
                + " blackPixels=" + blackPixels + "/" + totalPixels;
    }

    /** Pure: index of the interval's content window (last, draws >= 1, on the presented image), or -1 (K17a). */
    static int k17ContentWindowIndex(long[] draws, long[] images, int count, long presented) {
        for (int i = count - 1; i >= 0; i--) {
            if (draws[i] >= 1L && k16WindowOnPresented(images[i], presented)) return i;
        }
        return -1;
    }

    /** Pure: whether any ledger window recorded content (draws >= 1) on the presented image (K17b gate). */
    static boolean k17AnyContentOnPresented(long[] draws, long[] images, int count, long presented) {
        return k17ContentWindowIndex(draws, images, count, presented) >= 0;
    }

    private static void k17LoadWindow() {
        if (!k17WindowChecked) {
            k17WindowFrom = FacetDebugFlags.probeInt("k17PresentFrom", 0);
            k17WindowTo = FacetDebugFlags.probeInt("k17PresentTo", 0);
            k17WindowChecked = true;
        }
    }

    /** RB-A gate: armed, inside the leg-fixed present window, and under the line bound. */
    public static synchronized boolean k17ShouldReadback(int present) {
        if (!enabled()) return false;
        k17LoadWindow();
        return k17InWindow(present, k17WindowFrom, k17WindowTo) && k17RbaLines < K17_RBA_LIMIT;
    }

    /**
     * RB-A: emits the pre-present readback census of the image a direct
     * present is about to serve. Called from the direct-present seat in
     * PresentSwapchain only, after {@link #k17ShouldReadback(int)} passed.
     */
    public static synchronized void logK17Readback(int present, long frameId, long image, int[] pixels) {
        if (!enabled() || pixels == null || k17RbaLines >= K17_RBA_LIMIT) return;
        k17RbaLines++;
        System.out.println("[Facet] " + k17RbaText(present, frameId, image,
                k17CountBlackPixels(pixels), pixels.length));
    }

    /** Live per-window draws of the current ledger (delta to the next window's snapshot). */
    private static long[] k17LedgerDraws() {
        long[] draws = new long[Math.max(0, k13LedgerCount)];
        long now = DrawCounters.recordedDraws();
        for (int i = 0; i < k13LedgerCount; i++) {
            long end = i + 1 < k13LedgerCount ? k13Snapshots[i + 1] : now;
            draws[i] = Math.max(0L, end - k13Snapshots[i]);
        }
        return draws;
    }

    private static String computeK17Text() {
        long[] draws = k17LedgerDraws();
        int content = k17ContentWindowIndex(draws, k16Images, k13LedgerCount, currentBorrowImage);
        long batch = content >= 0 ? submittedBatchFor(submittedCbHandles, submittedCbBatches,
                submittedCbCount, k17CbHandles[content]) : 0L;
        return "k17ContentBatch=" + batch
                + " k17ContentTimelineDone=" + timelineValueForSerial(submittedBatchSerials,
                        submittedBatchTimelineValues, submittedBatchCount, batch)
                + "/" + presentCompletedForSerial(presentReturnSerials,
                        presentReturnCompletedValues, presentReturnCount, batch)
                + " k17PostContentClearOnPresented=" + k17PostContentClears
                + " k17PostContentUndefinedOnPresented=" + k17PostContentUndefined;
    }

    // --- #1494 K18 instruments (facet-1494k18impl-1218, design in
    // facet-1494k18trace-1218/RESULT.md, verdict bands pre-registered in
    // PREREG-K18 on issue #1494 and unchanged here) ---
    // K18a: post-content touch census. K17b counted only the K8 clear seats;
    // a transfer (copy/blit/resolve/buffer-to-image) into the presented image
    // recorded by a batch submitted after the content window's batch was
    // invisible. Touch seats store (kind, CB handle, destination image); the
    // CB -> batch join and the presented-image gate are resolved at audit
    // time, exactly as K17 resolves its content batch.
    public static final int K18_TOUCH_COPY = 1;
    public static final int K18_TOUCH_BLIT = 2;
    public static final int K18_TOUCH_RESOLVE = 3;
    public static final int K18_TOUCH_BUFFER_TO_IMAGE = 4;
    private static final int K18_TOUCH_CAP = 64;
    private static final long[] k18TouchCbs = new long[K18_TOUCH_CAP];
    private static final long[] k18TouchDsts = new long[K18_TOUCH_CAP];
    private static final int[] k18TouchKinds = new int[K18_TOUCH_CAP];
    private static int k18TouchCount;
    private static boolean k18TouchOverflow;
    // K18b: per-batch entry census ring, fed by VulkanContext.submitBatch at
    // the K7 seat (the #1878 submit detail's counts, kept per serial so the
    // audit can print the batch that followed the content batch).
    private static final int K18_CENSUS_CAP = 32;
    private static final long[] k18CensusSerials = new long[K18_CENSUS_CAP];
    private static final int[] k18CensusEntries = new int[K18_CENSUS_CAP];
    private static final int[] k18CensusFrame = new int[K18_CENSUS_CAP];
    private static final int[] k18CensusExternal = new int[K18_CENSUS_CAP];
    private static final int[] k18CensusDeferred = new int[K18_CENSUS_CAP];
    private static int k18CensusCount;
    // K18c: per-ledger-window draw state recorded at the Lane2 window begin
    // seat (viewport area and scissor/render area), aligned with the ledger
    // arrays and shifted with them. The colour write mask is pipeline-static
    // and not observable at this seat; it is reported as NA (see PREREG-K18).
    private static final long[] k18ViewportAreas = new long[K13_LEDGER_CAP];
    private static final long[] k18ScissorAreas = new long[K13_LEDGER_CAP];
    private static String auditK18Text = "k18PostContentTouches=0 k18NextBatch=0 k18NextCensus=NA"
            + " k18ContentArea=0 k18ContentScissor=0";

    /** K18a seat: one transfer recorded into {@code dstImage} on {@code cbHandle}. */
    public static synchronized void noteK18TransferTouch(int kind, long cbHandle, long dstImage) {
        if (!enabled()) return;
        if (k18TouchCount < K18_TOUCH_CAP) {
            k18TouchCbs[k18TouchCount] = cbHandle;
            k18TouchDsts[k18TouchCount] = dstImage;
            k18TouchKinds[k18TouchCount] = kind;
            k18TouchCount++;
        } else {
            k18TouchOverflow = true;
        }
    }

    /** K18b seat: the entry census of one batch about to reach the queue. */
    public static synchronized void noteK18BatchCensus(long serial, int entries, int frameEntries,
            int externalEntries, int deferredEntries) {
        if (!enabled()) return;
        int idx;
        if (k18CensusCount < K18_CENSUS_CAP) {
            idx = k18CensusCount++;
        } else {
            System.arraycopy(k18CensusSerials, 1, k18CensusSerials, 0, K18_CENSUS_CAP - 1);
            System.arraycopy(k18CensusEntries, 1, k18CensusEntries, 0, K18_CENSUS_CAP - 1);
            System.arraycopy(k18CensusFrame, 1, k18CensusFrame, 0, K18_CENSUS_CAP - 1);
            System.arraycopy(k18CensusExternal, 1, k18CensusExternal, 0, K18_CENSUS_CAP - 1);
            System.arraycopy(k18CensusDeferred, 1, k18CensusDeferred, 0, K18_CENSUS_CAP - 1);
            idx = K18_CENSUS_CAP - 1;
        }
        k18CensusSerials[idx] = serial;
        k18CensusEntries[idx] = entries;
        k18CensusFrame[idx] = frameEntries;
        k18CensusExternal[idx] = externalEntries;
        k18CensusDeferred[idx] = deferredEntries;
    }

    /** K18c seat: draw state of the ledger window recorded on {@code cbHandle}. */
    public static synchronized void noteK18WindowDrawState(long cbHandle, long viewportArea,
            long scissorArea) {
        if (!enabled()) return;
        for (int i = k13LedgerCount - 1; i >= 0; i--) {
            if (k17CbHandles[i] == cbHandle) {
                k18ViewportAreas[i] = viewportArea;
                k18ScissorAreas[i] = scissorArea;
                return;
            }
        }
    }

    /** Pure: whether a touch lands on the presented image in a batch after the content batch (K18a). */
    static boolean k18IsPostContentTouch(long touchBatch, long dst, long presented, long contentBatch) {
        return contentBatch > 0L && touchBatch > contentBatch
                && dst != 0L && presented != 0L && dst == presented;
    }

    /** Pure: a K18a touch kind's name. */
    static String k18KindName(int kind) {
        switch (kind) {
            case K18_TOUCH_COPY: return "copy";
            case K18_TOUCH_BLIT: return "blit";
            case K18_TOUCH_RESOLVE: return "resolve";
            case K18_TOUCH_BUFFER_TO_IMAGE: return "bufToImg";
            default: return "unknown(" + kind + ")";
        }
    }

    /** Pure: one serial's K18b census text, or NA when the ring does not hold it. */
    static String k18CensusText(long[] serials, int[] entries, int[] frame, int[] external,
            int[] deferred, int count, long serial) {
        for (int i = 0; i < count; i++) {
            if (serials[i] == serial) {
                return "entries:" + entries[i] + ",frame:" + frame[i]
                        + ",external:" + external[i] + ",deferred:" + deferred[i];
            }
        }
        return "NA";
    }

    /** Pure: a window's effective draw area (scissor clips the viewport when both are known, K18c). */
    static long k18EffectiveArea(long viewportArea, long scissorArea) {
        if (viewportArea > 0L && scissorArea > 0L) return Math.min(viewportArea, scissorArea);
        return Math.max(viewportArea, scissorArea);
    }

    private static String computeK18Text() {
        long[] draws = k17LedgerDraws();
        int content = k17ContentWindowIndex(draws, k16Images, k13LedgerCount, currentBorrowImage);
        long batch = content >= 0 ? submittedBatchFor(submittedCbHandles, submittedCbBatches,
                submittedCbCount, k17CbHandles[content]) : 0L;
        int total = 0;
        int[] perKind = new int[5];
        for (int i = 0; i < k18TouchCount; i++) {
            long touchBatch = submittedBatchFor(submittedCbHandles, submittedCbBatches,
                    submittedCbCount, k18TouchCbs[i]);
            if (k18IsPostContentTouch(touchBatch, k18TouchDsts[i], currentBorrowImage, batch)) {
                total++;
                if (k18TouchKinds[i] >= 1 && k18TouchKinds[i] <= 4) perKind[k18TouchKinds[i]]++;
            }
        }
        long next = batch > 0L ? batch + 1L : 0L;
        return "k18PostContentTouches=" + total
                + " k18TouchCopy=" + perKind[K18_TOUCH_COPY]
                + " k18TouchBlit=" + perKind[K18_TOUCH_BLIT]
                + " k18TouchResolve=" + perKind[K18_TOUCH_RESOLVE]
                + " k18TouchBufToImg=" + perKind[K18_TOUCH_BUFFER_TO_IMAGE]
                + " k18TouchOverflow=" + k18TouchOverflow
                + " k18NextBatch=" + next
                + " k18NextCensus=" + k18CensusText(k18CensusSerials, k18CensusEntries,
                        k18CensusFrame, k18CensusExternal, k18CensusDeferred, k18CensusCount, next)
                + " k18ContentArea=" + (content >= 0 ? k18EffectiveArea(k18ViewportAreas[content],
                        k18ScissorAreas[content]) : 0L)
                + " k18ContentViewport=" + (content >= 0 ? k18ViewportAreas[content] : 0L)
                + " k18ContentScissor=" + (content >= 0 ? k18ScissorAreas[content] : 0L)
                + " k18ContentMask=NA";
    }

    // --- #1494 K19 instruments (facet-1494k19impl-1219, PREREG in
    // facet-1494k19leg-1219/PREREG-K19.md, posted as issue #1494 comment
    // 7847159893; verdict bands fixed there and unchanged here) ---
    // K19a: every recorded draw (the DrawCounters Lane 1 / Lane 2 / pack
    // issuance seats) also leaves an identity entry: the pipeline bound for
    // it, the sampled image/view its descriptor set samples (0 when the seat
    // cannot name one), its vertex/index and instance counts, its writer
    // class, and the sampled image's extent (for K19c). Entries carry the
    // recorded-draw census ordinal the draw was counted under, so the audit
    // picks the entry inside the content window's census range on the
    // content window's own CB - the K17/K18 content windows each held
    // exactly one recorded draw, unnamed until now.
    public static final int K19_CLASS_NONE = 0;
    public static final int K19_CLASS_LANE1 = 1;
    public static final int K19_CLASS_LANE2 = 2;
    public static final int K19_CLASS_PACK = 3;
    // K19 seat tags (facet-1494bandb2-1219 PREREG): the exact issuance seat
    // of a Lane 1 draw, recorded with its identity so the audit names the
    // seat directly instead of inferring it from per-window draw counts
    // (the count arithmetic that separated branch (a) from branch (b) only
    // statically). Seats outside Lane 1 keep K19_SEAT_NONE.
    public static final int K19_SEAT_NONE = 0;
    public static final int K19_SEAT_GPUCULL = 1;
    public static final int K19_SEAT_SINK_INDIRECT = 2;
    public static final int K19_SEAT_SINK_DIRECT = 3;
    private static final int K19_DRAW_CAP = 256;
    private static final long[] k19Ordinals = new long[K19_DRAW_CAP];
    private static final long[] k19Cbs = new long[K19_DRAW_CAP];
    private static final long[] k19Pipelines = new long[K19_DRAW_CAP];
    private static final long[] k19SampledImages = new long[K19_DRAW_CAP];
    private static final long[] k19SampledViews = new long[K19_DRAW_CAP];
    private static final long[] k19Vertices = new long[K19_DRAW_CAP];
    private static final long[] k19Instances = new long[K19_DRAW_CAP];
    private static final int[] k19Classes = new int[K19_DRAW_CAP];
    private static final int[] k19Seats = new int[K19_DRAW_CAP];
    // The sink-indirect seat's first staged command identity (packed
    // indexCount / firstInstance), or -1 at every other seat.
    private static final long[] k19SinkIndexCounts = new long[K19_DRAW_CAP];
    private static final long[] k19SinkFirstInstances = new long[K19_DRAW_CAP];
    private static final int[] k19SampledWidths = new int[K19_DRAW_CAP];
    private static final int[] k19SampledHeights = new int[K19_DRAW_CAP];
    private static int k19DrawCount;
    private static boolean k19DrawOverflow;
    // K19b/K19c: readbacks taken at the direct-present seat (PresentSwapchain,
    // immediately before the K17 RB-A readback, under the same arming) and
    // stored here for the audit snapshot. The PREREG's primary seat (the
    // first window begin after the content window) is a recording-time seat
    // where no synchronous readback can execute - the frame's command buffer
    // is still open there - so K19b executes at the PREREG's declared
    // fallback seat (at present, before RB-A) and the audit line discloses
    // via k19bFollowedByWindow whether a later window began after the
    // content window in this interval (that window's own draws and the
    // K17b/K18a post-content censuses ride on the same audit line).
    // -1 = not taken this interval.
    private static long k19PostContentBlack = -1L;
    private static long k19PostContentTotal;
    private static long k19SourceBlack = -1L;
    private static long k19SourceTotal;
    private static String auditK19Text = "k19DrawPipeline=0x0 k19DrawSampledImage=0x0"
            + " k19DrawSampledView=0x0 k19DrawVertices=0 k19DrawInstances=0 k19DrawClass=NONE"
            + " k19DrawSeat=NONE k19SinkIndexCount=-1 k19SinkFirstInstance=-1"
            + " k19DrawOverflow=false k19PostContentBlackPixels=-1 k19SourceBlackPixels=NA"
            + " k19bFollowedByWindow=false";

    /** Pure: a K19 draw class code's name. */
    static String k19ClassName(int cls) {
        switch (cls) {
            case K19_CLASS_LANE1: return "LANE1";
            case K19_CLASS_LANE2: return "LANE2";
            case K19_CLASS_PACK: return "PACK";
            default: return "NONE";
        }
    }

    /** Pure: a K19 seat tag's name. */
    static String k19SeatName(int seat) {
        switch (seat) {
            case K19_SEAT_GPUCULL: return "GPUCULL";
            case K19_SEAT_SINK_INDIRECT: return "SINK_INDIRECT";
            case K19_SEAT_SINK_DIRECT: return "SINK_DIRECT";
            default: return "NONE";
        }
    }

    /**
     * Pure: index of the first identity entry for a draw recorded into
     * {@code cb} whose census ordinal lies in {@code (beginOrdinal, endOrdinal]},
     * or -1 (the K19a content-draw join).
     */
    static int k19DrawIndexInWindow(long[] ordinals, long[] cbs, int count, long cb,
            long beginOrdinal, long endOrdinal) {
        if (cb == 0L) return -1;
        for (int i = 0; i < count; i++) {
            if (cbs[i] == cb && ordinals[i] > beginOrdinal && ordinals[i] <= endOrdinal) return i;
        }
        return -1;
    }

    /** K19a seat: one recorded draw's identity, called immediately after its DrawCounters note. */
    public static synchronized void noteK19Draw(long cb, long pipeline, long sampledImage,
            long sampledView, long vertices, long instances, int cls, int sampledWidth,
            int sampledHeight) {
        noteK19Draw(cb, pipeline, sampledImage, sampledView, vertices, instances, cls,
                sampledWidth, sampledHeight, K19_SEAT_NONE, -1L, -1L);
    }

    /**
     * K19a seat with the seat tag and the sink staging identity
     * (facet-1494bandb2-1219 PREREG): {@code seat} is one of the K19_SEAT_*
     * tags; {@code sinkIndexCount} / {@code sinkFirstInstance} carry the
     * sink-indirect seat's first staged command's packed words, or -1 at
     * seats that stage nothing.
     */
    public static synchronized void noteK19Draw(long cb, long pipeline, long sampledImage,
            long sampledView, long vertices, long instances, int cls, int sampledWidth,
            int sampledHeight, int seat, long sinkIndexCount, long sinkFirstInstance) {
        if (!enabled()) return;
        if (k19DrawCount < K19_DRAW_CAP) {
            int i = k19DrawCount++;
            k19Ordinals[i] = DrawCounters.recordedDraws();
            k19Cbs[i] = cb;
            k19Pipelines[i] = pipeline;
            k19SampledImages[i] = sampledImage;
            k19SampledViews[i] = sampledView;
            k19Vertices[i] = vertices;
            k19Instances[i] = instances;
            k19Classes[i] = cls;
            k19Seats[i] = seat;
            k19SinkIndexCounts[i] = sinkIndexCount;
            k19SinkFirstInstances[i] = sinkFirstInstance;
            k19SampledWidths[i] = sampledWidth;
            k19SampledHeights[i] = sampledHeight;
        } else {
            k19DrawOverflow = true;
        }
    }

    /** Index of this interval's content draw identity entry, or -1 (live ledger state). */
    private static int k19ContentDrawIndex() {
        long[] draws = k17LedgerDraws();
        int content = k17ContentWindowIndex(draws, k16Images, k13LedgerCount, currentBorrowImage);
        if (content < 0) return -1;
        long begin = k13Snapshots[content];
        long end = content + 1 < k13LedgerCount ? k13Snapshots[content + 1]
                : DrawCounters.recordedDraws();
        return k19DrawIndexInWindow(k19Ordinals, k19Cbs, k19DrawCount,
                k17CbHandles[content], begin, end);
    }

    /** K19b gate: this interval has a content window whose draw was identified. */
    public static synchronized boolean k19bDue() {
        return enabled() && k19ContentDrawIndex() >= 0;
    }

    /** The content draw's sampled image, or 0 (read by the present seat for K19c). */
    public static synchronized long k19SampledImage() {
        int i = k19ContentDrawIndex();
        return i >= 0 ? k19SampledImages[i] : 0L;
    }

    /** The content draw's sampled image width, or 0 when unnamed. */
    public static synchronized int k19SampledWidth() {
        int i = k19ContentDrawIndex();
        return i >= 0 ? k19SampledWidths[i] : 0;
    }

    /** The content draw's sampled image height, or 0 when unnamed. */
    public static synchronized int k19SampledHeight() {
        int i = k19ContentDrawIndex();
        return i >= 0 ? k19SampledHeights[i] : 0;
    }

    /** K19b: the post-content readback of the presented image, taken at the present seat. */
    public static synchronized void logK19PostContentReadback(int[] pixels) {
        if (!enabled() || pixels == null) return;
        k19PostContentBlack = k17CountBlackPixels(pixels);
        k19PostContentTotal = pixels.length;
        // K21c: the same post-content sample, normalised to the PREREG's
        // 64x64 tile denominator, is the post-sink attachment sample.
        if (pixels.length > 0) {
            k21PostSinkBlack = k19PostContentBlack * 4096L / pixels.length;
        }
    }

    /** K19c: the audit-time census of the content draw's sampled source image. */
    public static synchronized void logK19SourceCensus(int[] pixels) {
        if (!enabled() || pixels == null) return;
        k19SourceBlack = k17CountBlackPixels(pixels);
        k19SourceTotal = pixels.length;
    }

    private static String computeK19Text() {
        int i = k19ContentDrawIndex();
        long[] draws = k17LedgerDraws();
        int content = k17ContentWindowIndex(draws, k16Images, k13LedgerCount, currentBorrowImage);
        boolean followed = content >= 0 && content + 1 < k13LedgerCount;
        return "k19DrawPipeline=" + (i >= 0 ? "0x" + Long.toHexString(k19Pipelines[i]) : "0x0")
                + " k19DrawSampledImage=" + (i >= 0
                        ? "0x" + Long.toHexString(k19SampledImages[i]) : "0x0")
                + " k19DrawSampledView=" + (i >= 0
                        ? "0x" + Long.toHexString(k19SampledViews[i]) : "0x0")
                + " k19DrawVertices=" + (i >= 0 ? k19Vertices[i] : 0L)
                + " k19DrawInstances=" + (i >= 0 ? k19Instances[i] : 0L)
                + " k19DrawClass=" + (i >= 0 ? k19ClassName(k19Classes[i]) : "NONE")
                + " k19DrawSeat=" + (i >= 0 ? k19SeatName(k19Seats[i]) : "NONE")
                + " k19SinkIndexCount=" + (i >= 0 ? k19SinkIndexCounts[i] : -1L)
                + " k19SinkFirstInstance=" + (i >= 0 ? k19SinkFirstInstances[i] : -1L)
                + " k19DrawOverflow=" + k19DrawOverflow
                + " k19PostContentBlackPixels=" + (k19PostContentBlack >= 0L
                        ? k19PostContentBlack + "/" + k19PostContentTotal : "-1")
                + " k19SourceBlackPixels=" + (k19SourceBlack >= 0L
                        ? k19SourceBlack + "/" + k19SourceTotal : "NA")
                + " k19bFollowedByWindow=" + followed;
    }

    // --- #1494 K20 instruments (facet-k20impl-1219, PREREG-K20 in
    // facet-1494next2282-1219/RESULT.md, posted as issue #1494 comment
    // 7853054836; verdict bands FAIL-A/B/C/D pre-registered there) ---
    // K20a: at the sink-indirect issue seat, the section descriptor the
    // draw's vertex fetch will read (descs[firstInstance], as uploaded into
    // this frame slot's frameDescs) is snapshotted word-for-word beside the
    // CPU-side expected descriptor from the store, with both generation
    // stamps (the slot's synced mutation sequence vs the store's live one).
    // K20b: per content window, the begin/end bracket count on the content
    // window's own CB and that CB's submit serial / completion, joined from
    // the K7/K10 submit ledger. K20c: the sink draw's fragment count,
    // noted by the Lane 1 occlusion query (K20OcclusionProbe).
    public static final int K20_DESC_WORDS = 16;
    private static final int K20_BRACKET_CAP = 256;
    private static final java.util.HashMap<Integer, int[]> k20DescUploaded = new java.util.HashMap<>();
    private static final java.util.HashMap<Integer, int[]> k20DescExpected = new java.util.HashMap<>();
    private static final java.util.HashMap<Integer, long[]> k20DescGens = new java.util.HashMap<>();
    private static final long[] k20BeginCbs = new long[K20_BRACKET_CAP];
    private static final long[] k20EndCbs = new long[K20_BRACKET_CAP];
    private static int k20BeginCount;
    private static int k20EndCount;
    private static boolean k20BracketOverflow;
    private static long k20Fragments = -1L;
    private static String auditK20Text = "k20DescSlot=-1 k20DescWords=NA k20DescExpectedWords=NA"
            + " k20DescFirstDiff=-1 k20DescGen=-1"
            + " k20DescExpectedGen=-1 k20DescMatch=false k20DescAllZero=false k20DescQuadTotal=-1"
            + " k20Bracket=0 k20BracketEnds=0 k20SubmitSerial=0 k20SubmittedBeforePresent=false"
            + " k20SubmitCompletedValue=0 k20Fragments=-1";

    /** Pure: whether every descriptor word is zero (a never-written slot). */
    static boolean k20DescAllZero(int[] words) {
        if (words == null) return false;
        for (int w : words) if (w != 0) return false;
        return true;
    }

    /** Pure: whether two descriptor word snapshots are identical. */
    static boolean k20DescMatches(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return false;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return false;
        return true;
    }

    /**
     * Pure: index of the first word where two descriptor snapshots differ,
     * or -1 when they match or either side is missing (a mismatch must be
     * self-locating on the audit line, not just a boolean - facet-1494seat289-1219).
     */
    static int k20DescFirstDiff(int[] a, int[] b) {
        if (a == null || b == null || a.length != b.length) return -1;
        for (int i = 0; i < a.length; i++) if (a[i] != b[i]) return i;
        return -1;
    }

    /** Pure: a descriptor snapshot's audit text form (comma-joined words, or NA). */
    static String k20DescWordsText(int[] words) {
        if (words == null) return "NA";
        StringBuilder sb = new StringBuilder();
        for (int w = 0; w < words.length; w++) {
            if (w > 0) sb.append(',');
            sb.append(words[w]);
        }
        return sb.toString();
    }

    /** Pure: the descriptor's total quad count (words 8 + 9 of the SectionDesc layout), or -1. */
    static long k20DescQuadTotal(int[] words) {
        if (words == null || words.length < 10) return -1L;
        return (long) words[8] + (long) words[9];
    }

    /** Pure: how many entries of {@code cbs[0..count)} equal {@code cb}. */
    static int k20BracketCount(long[] cbs, int count, long cb) {
        if (cb == 0L) return 0;
        int n = 0;
        for (int i = 0; i < count; i++) if (cbs[i] == cb) n++;
        return n;
    }

    /** K20a seat: one sink draw's descriptor snapshot (uploaded vs CPU-expected). */
    public static synchronized void noteK20Desc(int sectionSlot, int[] uploadedWords,
            long uploadedGen, int[] expectedWords, long expectedGen) {
        if (!enabled() || sectionSlot < 0 || uploadedWords == null
                || uploadedWords.length != K20_DESC_WORDS) return;
        k20DescUploaded.put(sectionSlot, uploadedWords.clone());
        k20DescExpected.put(sectionSlot,
                expectedWords != null && expectedWords.length == K20_DESC_WORDS
                        ? expectedWords.clone() : null);
        k20DescGens.put(sectionSlot, new long[]{uploadedGen, expectedGen});
    }

    /** K20b seat: a borrow-pass begin on {@code cbHandle} (bracket begin). */
    static synchronized void noteK20BracketBegin(long cbHandle) {
        if (cbHandle == 0L) return;
        if (k20BeginCount < K20_BRACKET_CAP) k20BeginCbs[k20BeginCount++] = cbHandle;
        else k20BracketOverflow = true;
    }

    /** K20b seat: a borrow-pass end on {@code cbHandle} (bracket end). */
    static synchronized void noteK20BracketEnd(long cbHandle) {
        if (cbHandle == 0L) return;
        if (k20EndCount < K20_BRACKET_CAP) k20EndCbs[k20EndCount++] = cbHandle;
        else k20BracketOverflow = true;
    }

    /** K20c seat: the occlusion query's fragment count for the audited sink draw. */
    public static synchronized void noteK20Fragments(long fragments) {
        if (!enabled() || fragments < 0L) return;
        k20Fragments = fragments;
    }

    private static String computeK20Text() {
        int i = k19ContentDrawIndex();
        long slot = i >= 0 ? k19SinkFirstInstances[i] : -1L;
        int[] up = slot >= 0 && slot <= Integer.MAX_VALUE
                ? k20DescUploaded.get((int) slot) : null;
        int[] exp = slot >= 0 && slot <= Integer.MAX_VALUE
                ? k20DescExpected.get((int) slot) : null;
        long[] gens = slot >= 0 && slot <= Integer.MAX_VALUE
                ? k20DescGens.get((int) slot) : null;
        String words = k20DescWordsText(up);
        long[] draws = k17LedgerDraws();
        int content = k17ContentWindowIndex(draws, k16Images, k13LedgerCount, currentBorrowImage);
        long contentCb = content >= 0 ? k17CbHandles[content] : 0L;
        long serial = contentCb != 0L ? submittedBatchFor(submittedCbHandles,
                submittedCbBatches, submittedCbCount, contentCb) : 0L;
        return "k20DescSlot=" + slot
                + " k20DescWords=" + words
                + " k20DescExpectedWords=" + k20DescWordsText(exp)
                + " k20DescFirstDiff=" + k20DescFirstDiff(up, exp)
                + " k20DescGen=" + (gens != null ? gens[0] : -1L)
                + " k20DescExpectedGen=" + (gens != null ? gens[1] : -1L)
                + " k20DescMatch=" + k20DescMatches(up, exp)
                + " k20DescAllZero=" + k20DescAllZero(up)
                + " k20DescQuadTotal=" + k20DescQuadTotal(up)
                + " k20Bracket=" + k20BracketCount(k20BeginCbs, k20BeginCount, contentCb)
                + " k20BracketEnds=" + k20BracketCount(k20EndCbs, k20EndCount, contentCb)
                + " k20SubmitSerial=" + serial
                + " k20SubmittedBeforePresent=" + (serial > 0L)
                + " k20SubmitCompletedValue=" + (serial > 0L
                        ? presentCompletedForSerial(presentReturnSerials,
                                presentReturnCompletedValues, presentReturnCount, serial) : 0L)
                + " k20Fragments=" + k20Fragments;
    }

    // --- #1494 K21 instruments (facet-1494k21instr-1219, PREREG-K21 in
    // facet-1494faild2-1219/PREREG-K21.md): the per-draw fragment join.
    // K21a: the joined batch identity, noted at the sink seat when the
    // K20 occlusion probe opens on the frame's first sink-indirect batch
    // (fixes the K20c last-poll caveat: only that batch is read). K21b:
    // the joined batch's fragment capture aggregate (K21FragmentCapture).
    // K21c: the post-sink attachment sample, reusing the K19b post-content
    // readback restricted to this interval, normalised to the 64x64 tile
    // denominator the PREREG fixes (k21PostSinkBlack/4096).
    private static long k21JoinedIndexCount = -1L;
    private static long k21JoinedFirstInstance = -1L;
    private static int k21JoinedKind = -1;
    private static boolean k21JoinedGeneral;
    private static int k21FragN;
    private static int k21TexelBlack;
    private static int k21FragColorBlack;
    private static int k21Fogged;
    private static int k21OutBlack;
    private static long k21PostSinkBlack = -1L;
    private static String auditK21Text = "k21Joined=(-1,-1,-1,false) k21FragN=0 k21TexelBlack=0"
            + " k21FragColorBlack=0 k21Fogged=0 k21OutBlack=0 k21PostSinkBlack=-1/4096";

    /** K21a seat: identity of the batch the K20 occlusion query just opened on. */
    public static synchronized void noteK21Joined(long indexCount, long firstInstance,
            int kindOrdinal, boolean general) {
        if (!enabled() || k21JoinedIndexCount >= 0L) return;
        k21JoinedIndexCount = indexCount;
        k21JoinedFirstInstance = firstInstance;
        k21JoinedKind = kindOrdinal;
        k21JoinedGeneral = general;
    }

    // --- #1494 K22 drain seat (PREREG-K22, issue #1494 comment 7857311809):
    // the K21 capture drain used to run only from the diagnostics-summary
    // print seat (BackendDiagnostics.textureCensusSummary ->
    // Lane1TerrainFrontend.dumpK21Capture), which is not on the audit path,
    // so the snapshot below could read the reset defaults while a drain
    // landed in the next interval (or never). The frontend registers its
    // drain here when the capture family is armed, and the audit snapshot
    // invokes it before computing the K21 text, pinning drain -> snapshot
    // ordering on the present path itself.
    private static Runnable k21DrainHook;

    /** K22 seat: registers the K21 capture drain invoked by every audit snapshot. */
    public static synchronized void registerK21DrainHook(Runnable hook) {
        k21DrainHook = hook;
    }

    /** K21b seat: the joined batch's fragment capture aggregate. */
    public static synchronized void noteK21Capture(
            org.soutalab.facet.vulkan.terrain.lane1.K21FragmentCapture.Counts counts) {
        if (!enabled() || counts == null) return;
        applyK21Capture(counts);
    }

    /**
     * K22 accumulation: a drain of a freshly filled / not-yet-completed
     * buffer reads low and must not erase the interval's earlier reading,
     * so each field keeps the per-interval maximum until the audit
     * snapshot resets it. Package-private so the contract test can drive
     * the accumulation without the probe enable gate.
     */
    static synchronized void applyK21Capture(
            org.soutalab.facet.vulkan.terrain.lane1.K21FragmentCapture.Counts counts) {
        if (counts == null) return;
        k21FragN = Math.max(k21FragN, counts.fragN());
        k21TexelBlack = Math.max(k21TexelBlack, counts.texelBlack());
        k21FragColorBlack = Math.max(k21FragColorBlack, counts.fragColorBlack());
        k21Fogged = Math.max(k21Fogged, counts.fogged());
        k21OutBlack = Math.max(k21OutBlack, counts.outBlack());
    }

    /**
     * K22 audit snapshot: drains the K21 capture (via the registered hook)
     * BEFORE the K21 audit text is computed, then resets the K21 interval
     * fields. Called from {@link #logPresentInstr} on the present path, so
     * every BLACK_AUDIT snapshot is preceded by a drain in the same call.
     */
    static synchronized String snapshotK21AuditText() {
        Runnable hook = k21DrainHook;
        if (hook != null) {
            hook.run();
        }
        auditK21Text = computeK21Text();
        k21JoinedIndexCount = -1L;
        k21JoinedFirstInstance = -1L;
        k21JoinedKind = -1;
        k21JoinedGeneral = false;
        k21FragN = 0;
        k21TexelBlack = 0;
        k21FragColorBlack = 0;
        k21Fogged = 0;
        k21OutBlack = 0;
        k21PostSinkBlack = -1L;
        k30StoreCaptured = false;
        k30PostFrameCaptured = false;
        k31BranchCaptured = false;
        k31PairCaptured = false;
        k31PublishCaptured = false;
        k32CensusCount = 0;
        k32CensusOverflow = false;
        k32PairLedgerHead = 0;
        k32PairLedgerCount = 0;
        k32ProvByHandle.clear();
        k32ProvClassByHandle.clear();
        k32ProvSnapshotDone = false;
        k34LedgerHead = 0;
        k34LedgerCount = 0;
        k34NextWindowSeq = 0;
        k34NextTag = 0L;
        k34LastClearTagByImage.clear();
        resetK35State();
        resetK37State();
        return auditK21Text;
    }

    /** K21c seat: post-sink black count over the 4096-pixel tile denominator. */
    public static synchronized void noteK21PostSinkBlack(long black) {
        if (!enabled() || black < 0L) return;
        k21PostSinkBlack = black;
    }

    private static String computeK21Text() {
        return "k21Joined=(" + k21JoinedIndexCount + "," + k21JoinedFirstInstance + ","
                + k21JoinedKind + "," + k21JoinedGeneral + ")"
                + " k21FragN=" + k21FragN
                + " k21TexelBlack=" + k21TexelBlack
                + " k21FragColorBlack=" + k21FragColorBlack
                + " k21Fogged=" + k21Fogged
                + " k21OutBlack=" + k21OutBlack
                + " k21PostSinkBlack=" + k21PostSinkBlack + "/4096";
    }

    // --- #1494 K23 instruments (facet-1494k23-1219, PREREG-K23 on issue
    // #1494): the K22-D downstream split. The K13 ledger's per-window draw
    // deltas count only the recorded-draw census (Lane 1 + Lane 2 + pack);
    // Lane 3 (DirectGL) draws and the depth side of a window were invisible
    // to it, and the K20 occlusion value printed on an audit line belongs
    // to the previous frame's batch (the poll runs one frame after the
    // query), so it could never be claimed for the black frame itself.
    // K23a: each ledger window also carries the Lane 3 draw total at its
    // begin; the audit sums the deltas of the windows after the content
    // window, attributing any post-sink Lane 3 writer to its window.
    // K23b: each ledger window also carries its depth attachment's loadOp
    // and clear depth; the audit names the content window's declaration,
    // the one declaration no earlier instrument recorded.
    // K23c: the occlusion poll result is tagged with the identity of the
    // batch it queried (recording frame, indexCount, firstInstance), so
    // the value printed on the NEXT frame's audit line can be joined back
    // to the black frame's own joined batch instead of read as its own.
    private static final int[] k23DepthLoadOps = new int[K13_LEDGER_CAP];
    private static final int[] k23DepthClearMillis = new int[K13_LEDGER_CAP];
    private static final long[] k23Lane3Snapshots = new long[K13_LEDGER_CAP];
    // K23c standing tuple: updated only by a successful poll, never reset
    // by the per-interval snapshot (the value it carries belongs to an
    // earlier frame by construction and must survive the boundary).
    private static long k23OccFrame = -1L;
    private static long k23OccIndexCount = -1L;
    private static long k23OccFirstInstance = -1L;
    private static long k23OccValue = -1L;
    private static String auditK23Text = "k23PostContentLane3=-1 k23ContentDepth=NONE/-1"
            + " k23OccPrev=(-1,-1,-1,-1)";

    /** Pure: Lane 3 draws recorded into the windows after the content window, or -1 when there is none (K23a). */
    static long k23PostContentLane3(long[] draws, long[] images, long[] lane3Snapshots,
            int count, long presented, long lane3Now) {
        int content = k17ContentWindowIndex(draws, images, count, presented);
        if (content < 0) return -1L;
        long total = 0L;
        for (int i = content + 1; i < count; i++) {
            long end = i + 1 < count ? lane3Snapshots[i + 1] : lane3Now;
            total += Math.max(0L, end - lane3Snapshots[i]);
        }
        return total;
    }

    /** Pure: the content window's depth declaration text (loadOp name / clear depth), or the NONE form (K23b). */
    static String k23DepthText(int depthLoadOp, int clearMilli) {
        if (depthLoadOp < 0) return "NONE/-1";
        return loadOpName(depthLoadOp) + "/" + (clearMilli < 0 ? "-1"
                : Float.toString(clearMilli / 1000.0f));
    }

    /** Pure: one tagged occlusion poll's text form (frame, indexCount, firstInstance, value) (K23c). */
    static String k23OccText(long frame, long indexCount, long firstInstance, long value) {
        return "(" + frame + "," + indexCount + "," + firstInstance + "," + value + ")";
    }

    /** K23c seat: one successful occlusion poll, tagged with the batch it queried. */
    public static synchronized void noteK23Occlusion(long frameId, long indexCount,
            long firstInstance, long value) {
        if (!enabled() || value < 0L) return;
        applyK23Occlusion(frameId, indexCount, firstInstance, value);
    }

    /** Package-private so the contract test can drive the standing tuple without the probe enable gate. */
    static synchronized void applyK23Occlusion(long frameId, long indexCount,
            long firstInstance, long value) {
        k23OccFrame = frameId;
        k23OccIndexCount = indexCount;
        k23OccFirstInstance = firstInstance;
        k23OccValue = value;
    }

    /** The standing tagged-occlusion tuple's text form (K23c). */
    static synchronized String k23OccTupleText() {
        return k23OccText(k23OccFrame, k23OccIndexCount, k23OccFirstInstance, k23OccValue);
    }

    private static String computeK23Text() {
        long[] draws = k17LedgerDraws();
        int content = k17ContentWindowIndex(draws, k16Images, k13LedgerCount, currentBorrowImage);
        long postLane3 = k23PostContentLane3(draws, k16Images, k23Lane3Snapshots,
                k13LedgerCount, currentBorrowImage, BackendCallCounters.lane3Draws());
        String depth = content >= 0
                ? k23DepthText(k23DepthLoadOps[content], k23DepthClearMillis[content])
                : "NONE/-1";
        return "k23PostContentLane3=" + postLane3
                + " k23ContentDepth=" + depth
                + " k23OccPrev=" + k23OccTupleText();
    }

    // --- #1494 K24 instruments (facet-1494k24-1219, PREREG-K24 comment
    // 7859515864 on issue #1494): the K23-A follow-up split. K23a printed
    // only the SUM of the post-content Lane 3 deltas, so which window a
    // counted draw fell in was unrecoverable, and a draw submitted before
    // the content window but held and emitted at the settle after it was
    // invisible to the count entirely.
    // K24a: the audit prints the per-window Lane 3 deltas for the windows
    // after the content window, computed from the same K23 snapshot ring
    // (printing only; no seat changes). The last window's bucket extends
    // to the audit snapshot, exactly as in K23a, and is named tail= in
    // addition to its seq entry when it is itself a post-content window.
    // K24b: at the VulkanDirectGlSink acceptance seat (the same point as
    // the K12 / Lane3ArmCensus notes, before the direct/held split) each
    // accepted draw also records into a small ordinal-keyed ring; the
    // ordinal is the lane3Draws value the draw becomes when counted. The
    // held path re-marks its entry held at the counting point, so the
    // ring separates counted-post-content draws from held draws whose
    // emission lands after the content window. No existing counter, seat,
    // or capture path changes.
    private static final int K24_ARM_RING_CAP = 32;
    private static final long[] k24ArmOrdinals = new long[K24_ARM_RING_CAP];
    private static final boolean[] k24ArmMain = new boolean[K24_ARM_RING_CAP];
    private static final boolean[] k24ArmHeld = new boolean[K24_ARM_RING_CAP];
    private static final String[] k24ArmTopology = new String[K24_ARM_RING_CAP];
    private static final int[] k24ArmCounts = new int[K24_ARM_RING_CAP];
    private static final boolean[] k24ArmIndexed = new boolean[K24_ARM_RING_CAP];
    private static final boolean[] k24ArmDepthTest = new boolean[K24_ARM_RING_CAP];
    private static final boolean[] k24ArmBlend = new boolean[K24_ARM_RING_CAP];
    private static final int[] k24ArmMasks = new int[K24_ARM_RING_CAP];
    private static final int[] k24ArmTargets = new int[K24_ARM_RING_CAP];
    private static int k24ArmHead;
    private static int k24ArmSize;
    private static String auditK24Text = "k24PostLane3Windows=NONE k24PostLane3Arms=NONE";

    /** Pure: per-window Lane 3 deltas after the content window as seq:delta entries, or NONE (K24a). */
    static String k24WindowsText(int[] seqs, long[] draws, long[] images, long[] lane3Snapshots,
            int count, long presented, long lane3Now) {
        int content = k17ContentWindowIndex(draws, images, count, presented);
        if (content < 0 || content + 1 >= count) return "NONE";
        StringBuilder out = new StringBuilder();
        for (int i = content + 1; i < count; i++) {
            long end = i + 1 < count ? lane3Snapshots[i + 1] : lane3Now;
            long delta = Math.max(0L, end - lane3Snapshots[i]);
            if (out.length() > 0) out.append(',');
            out.append(seqs[i]).append(':').append(delta);
        }
        long tail = Math.max(0L, lane3Now - lane3Snapshots[count - 1]);
        out.append(",tail=").append(tail);
        return out.toString();
    }

    /** Pure: the Lane 3 ordinal a post-content window span starts above, or -1 without a content window (K24b range). */
    static long k24PostContentOrdinalFloor(long[] draws, long[] images, long[] lane3Snapshots,
            int count, long presented) {
        int content = k17ContentWindowIndex(draws, images, count, presented);
        if (content < 0 || content + 1 >= count) return -1L;
        return lane3Snapshots[content + 1];
    }

    /** Pure: one K24b arm entry's text form. */
    static String k24ArmEntryText(long ordinal, boolean mainTarget, boolean held, String topology,
            int count, boolean indexed, boolean depthTest, boolean blendEnabled,
            int colorWriteMask, int renderTargetId) {
        return ordinal + ":" + (mainTarget ? "main" : "side") + ":" + (held ? "held" : "direct")
                + ":" + topology + ":" + (indexed ? "idx" : "vtx") + count
                + ":dt=" + (depthTest ? 1 : 0) + ":blend=" + (blendEnabled ? 1 : 0)
                + ":mask=" + colorWriteMask + ":rt=" + renderTargetId;
    }

    /** Pure: the ring entries whose ordinals fall in (floor, now], oldest first, or NONE (K24b). */
    static String k24ArmsText(long[] ordinals, boolean[] main, boolean[] held, String[] topology,
            int[] counts, boolean[] indexed, boolean[] depthTest, boolean[] blend, int[] masks,
            int[] targets, int n, long floor, long now) {
        if (floor < 0L) return "NONE";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (ordinals[i] <= floor || ordinals[i] > now) continue;
            if (out.length() > 0) out.append(',');
            out.append(k24ArmEntryText(ordinals[i], main[i], held[i], topology[i], counts[i],
                    indexed[i], depthTest[i], blend[i], masks[i], targets[i]));
        }
        return out.length() == 0 ? "NONE" : out.toString();
    }

    /** K24b seat: one accepted Lane 3 draw at the acceptance seat, before the direct/held split. */
    public static synchronized void noteK24Lane3Draw(boolean mainTarget, String topology,
            int count, boolean indexed, boolean depthTest, boolean blendEnabled,
            int colorWriteMask, int renderTargetId) {
        if (!enabled()) return;
        applyK24Lane3Draw(BackendCallCounters.lane3Draws() + 1L, mainTarget, topology, count,
                indexed, depthTest, blendEnabled, colorWriteMask, renderTargetId);
    }

    /** K24b held mark: the pending draw counted at the held path is held, not direct. */
    public static synchronized void noteK24Lane3Held() {
        if (!enabled()) return;
        applyK24Lane3Held(BackendCallCounters.lane3Draws() + 1L);
    }

    /** Package-private so the contract test can drive the ring without the probe enable gate. */
    static synchronized void applyK24Lane3Draw(long ordinal, boolean mainTarget, String topology,
            int count, boolean indexed, boolean depthTest, boolean blendEnabled,
            int colorWriteMask, int renderTargetId) {
        int slot = -1;
        for (int i = 0; i < k24ArmSize; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - 1 - i) % K24_ARM_RING_CAP;
            if (k24ArmOrdinals[s] == ordinal) { slot = s; break; }
        }
        if (slot < 0) {
            slot = k24ArmHead;
            k24ArmHead = (k24ArmHead + 1) % K24_ARM_RING_CAP;
            if (k24ArmSize < K24_ARM_RING_CAP) k24ArmSize++;
        }
        k24ArmOrdinals[slot] = ordinal;
        k24ArmMain[slot] = mainTarget;
        k24ArmHeld[slot] = false;
        k24ArmTopology[slot] = topology;
        k24ArmCounts[slot] = count;
        k24ArmIndexed[slot] = indexed;
        k24ArmDepthTest[slot] = depthTest;
        k24ArmBlend[slot] = blendEnabled;
        k24ArmMasks[slot] = colorWriteMask;
        k24ArmTargets[slot] = renderTargetId;
        // A reused slot starts with no K25 fields; noteK25ArmFields fills
        // them for this ordinal at the same seat, or they stay absent.
        k25ArmProg[slot] = 0L;
        k25ArmNdcKnown[slot] = false;
        k25ArmVcolKnown[slot] = false;
        k25ArmTex0[slot] = 0L;
        k26ArmTex0Black[slot] = null;
        k27ArmTex0Upload[slot] = null;
        k27ArmTex0Guest[slot] = null;
        k28ArmUploadWriter[slot] = null;
    }

    /** Package-private held mark, keyed by ordinal (see {@link #applyK24Lane3Draw}). */
    static synchronized void applyK24Lane3Held(long ordinal) {
        for (int i = 0; i < k24ArmSize; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - 1 - i) % K24_ARM_RING_CAP;
            if (k24ArmOrdinals[s] == ordinal) { k24ArmHeld[s] = true; return; }
        }
    }

    /** The live ring's text form over the ordinal span (floor, now]; also the contract test's read-back. */
    static synchronized String k24RingText(long floor, long now) {
        int n = k24ArmSize;
        long[] ordinals = new long[n];
        boolean[] main = new boolean[n];
        boolean[] held = new boolean[n];
        String[] topology = new String[n];
        int[] counts = new int[n];
        boolean[] indexed = new boolean[n];
        boolean[] depthTest = new boolean[n];
        boolean[] blend = new boolean[n];
        int[] masks = new int[n];
        int[] targets = new int[n];
        for (int i = 0; i < n; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - n + i) % K24_ARM_RING_CAP;
            ordinals[i] = k24ArmOrdinals[s];
            main[i] = k24ArmMain[s];
            held[i] = k24ArmHeld[s];
            topology[i] = k24ArmTopology[s];
            counts[i] = k24ArmCounts[s];
            indexed[i] = k24ArmIndexed[s];
            depthTest[i] = k24ArmDepthTest[s];
            blend[i] = k24ArmBlend[s];
            masks[i] = k24ArmMasks[s];
            targets[i] = k24ArmTargets[s];
        }
        return k24ArmsText(ordinals, main, held, topology, counts, indexed, depthTest,
                blend, masks, targets, n, floor, now);
    }

    private static String computeK24Text() {
        long[] draws = k17LedgerDraws();
        long lane3Now = BackendCallCounters.lane3Draws();
        String windows = k24WindowsText(k13Seqs, draws, k16Images, k23Lane3Snapshots,
                k13LedgerCount, currentBorrowImage, lane3Now);
        long floor = k24PostContentOrdinalFloor(draws, k16Images, k23Lane3Snapshots,
                k13LedgerCount, currentBorrowImage);
        return "k24PostLane3Windows=" + windows
                + " k24PostLane3Arms=" + k24RingText(floor, lane3Now)
                + " k25PostLane3Arms=" + k25RingText(floor, lane3Now)
                + " k26ArmStacks=" + k26StacksRingText(floor, lane3Now)
                + " k26ArmTex0Black=" + k26Tex0BlackRingText(floor, lane3Now)
                + " k27ArmTex0Upload=" + k27Tex0UploadRingText(floor, lane3Now)
                + " k27ArmTex0Guest=" + k27Tex0GuestRingText(floor, lane3Now)
                + " k28ArmUploadWriter=" + k28WriterRingText(floor, lane3Now)
                + " k28M2Publish=" + k28M2PublishText
                + " k28M2CallSite=" + k28M2CallSiteText
                + " k29PrePublish=" + k29PrePublishText
                + " k30Store=" + k30StoreText
                + " k30PostFrame=" + k30PostFrameText
                + " k31Branch=" + k31BranchText
                + " k31Borrowed=" + k31BorrowedText
                + " k31Owned=" + k31OwnedText
                + " k31Publish=" + k31PublishText
                + " " + computeK32Text(floor, lane3Now);
    }

    // --- #1494 K25 instruments (facet-1494k25impl-1219, PREREG-K25 comment
    // 7859979448 on issue #1494): the K24b arm ring named the two post-content
    // main quads by ordinal but recorded neither what program submitted them,
    // nor where they land, nor what colour they carry, so the black writer of
    // the present=0 frame stayed unidentified. K25 extends the same ring
    // entries in place, filled at the same sink seat by noteK25ArmFields:
    // the guest program handle, the draw's NDC bounds through the existing
    // armNdcBounds path, the first drawn vertex's colour attribute value
    // (location 1, the colour attribute's fixed seat in the compat
    // transformer), and the resolved sampler-0 image. Recording only; a
    // field the seat could not read stays absent (ndc=none / vcol=none /
    // tex0=0x0) rather than invented.
    private static final long[] k25ArmProg = new long[K24_ARM_RING_CAP];
    private static final float[] k25ArmNdc = new float[K24_ARM_RING_CAP * 4];
    private static final boolean[] k25ArmNdcKnown = new boolean[K24_ARM_RING_CAP];
    private static final float[] k25ArmVcol = new float[K24_ARM_RING_CAP * 4];
    private static final boolean[] k25ArmVcolKnown = new boolean[K24_ARM_RING_CAP];
    private static final long[] k25ArmTex0 = new long[K24_ARM_RING_CAP];

    private static String k25Float(float value) {
        return Float.toString(Math.round(value * 1000.0f) / 1000.0f);
    }

    /** Pure: one K25-extended arm entry's text form (the K24 entry plus the K25 fields). */
    static String k25ArmEntryText(long ordinal, boolean mainTarget, boolean held, String topology,
            int count, boolean indexed, boolean depthTest, boolean blendEnabled,
            int colorWriteMask, int renderTargetId, long prog, float[] ndc, float[] vcol,
            long tex0) {
        StringBuilder out = new StringBuilder(k24ArmEntryText(ordinal, mainTarget, held, topology,
                count, indexed, depthTest, blendEnabled, colorWriteMask, renderTargetId));
        out.append(":prog=").append(prog);
        out.append(":ndc=").append(ndc == null ? "none"
                : "[" + k25Float(ndc[0]) + "," + k25Float(ndc[1]) + ".."
                        + k25Float(ndc[2]) + "," + k25Float(ndc[3]) + "]");
        out.append(":vcol=").append(vcol == null ? "none"
                : k25Float(vcol[0]) + "," + k25Float(vcol[1]) + ","
                        + k25Float(vcol[2]) + "," + k25Float(vcol[3]));
        out.append(":tex0=0x").append(Long.toHexString(tex0));
        return out.toString();
    }

    /** Pure: the K25-extended ring entries whose ordinals fall in (floor, now], oldest first, or NONE. */
    static String k25ArmsText(long[] ordinals, boolean[] main, boolean[] held, String[] topology,
            int[] counts, boolean[] indexed, boolean[] depthTest, boolean[] blend, int[] masks,
            int[] targets, long[] progs, float[][] ndcs, float[][] vcols, long[] tex0s,
            int n, long floor, long now) {
        if (floor < 0L) return "NONE";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (ordinals[i] <= floor || ordinals[i] > now) continue;
            if (out.length() > 0) out.append(',');
            out.append(k25ArmEntryText(ordinals[i], main[i], held[i], topology[i], counts[i],
                    indexed[i], depthTest[i], blend[i], masks[i], targets[i], progs[i],
                    ndcs[i], vcols[i], tex0s[i]));
        }
        return out.length() == 0 ? "NONE" : out.toString();
    }

    /** K25 seat: the colour-bearing fields of the draw noteK24Lane3Draw just recorded. */
    public static synchronized void noteK25ArmFields(long prog, float[] ndc, float[] vcol,
            long tex0) {
        if (!enabled()) return;
        applyK25ArmFields(BackendCallCounters.lane3Draws() + 1L, prog, ndc, vcol, tex0);
    }

    /** Package-private so the contract test can drive the extension without the probe enable gate. */
    static synchronized void applyK25ArmFields(long ordinal, long prog, float[] ndc, float[] vcol,
            long tex0) {
        for (int i = 0; i < k24ArmSize; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - 1 - i) % K24_ARM_RING_CAP;
            if (k24ArmOrdinals[s] != ordinal) continue;
            k25ArmProg[s] = prog;
            k25ArmTex0[s] = tex0;
            if (ndc == null) {
                k25ArmNdcKnown[s] = false;
            } else {
                k25ArmNdcKnown[s] = true;
                System.arraycopy(ndc, 0, k25ArmNdc, s * 4, 4);
            }
            if (vcol == null) {
                k25ArmVcolKnown[s] = false;
            } else {
                k25ArmVcolKnown[s] = true;
                System.arraycopy(vcol, 0, k25ArmVcol, s * 4, 4);
            }
            return;
        }
    }

    /** The live ring's K25-extended text form over the ordinal span (floor, now]. */
    static synchronized String k25RingText(long floor, long now) {
        int n = k24ArmSize;
        long[] ordinals = new long[n];
        boolean[] main = new boolean[n];
        boolean[] held = new boolean[n];
        String[] topology = new String[n];
        int[] counts = new int[n];
        boolean[] indexed = new boolean[n];
        boolean[] depthTest = new boolean[n];
        boolean[] blend = new boolean[n];
        int[] masks = new int[n];
        int[] targets = new int[n];
        long[] progs = new long[n];
        float[][] ndcs = new float[n][];
        float[][] vcols = new float[n][];
        long[] tex0s = new long[n];
        for (int i = 0; i < n; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - n + i) % K24_ARM_RING_CAP;
            ordinals[i] = k24ArmOrdinals[s];
            main[i] = k24ArmMain[s];
            held[i] = k24ArmHeld[s];
            topology[i] = k24ArmTopology[s];
            counts[i] = k24ArmCounts[s];
            indexed[i] = k24ArmIndexed[s];
            depthTest[i] = k24ArmDepthTest[s];
            blend[i] = k24ArmBlend[s];
            masks[i] = k24ArmMasks[s];
            targets[i] = k24ArmTargets[s];
            progs[i] = k25ArmProg[s];
            tex0s[i] = k25ArmTex0[s];
            if (k25ArmNdcKnown[s]) {
                ndcs[i] = new float[] {k25ArmNdc[s * 4], k25ArmNdc[s * 4 + 1],
                        k25ArmNdc[s * 4 + 2], k25ArmNdc[s * 4 + 3]};
            }
            if (k25ArmVcolKnown[s]) {
                vcols[i] = new float[] {k25ArmVcol[s * 4], k25ArmVcol[s * 4 + 1],
                        k25ArmVcol[s * 4 + 2], k25ArmVcol[s * 4 + 3]};
            }
        }
        return k25ArmsText(ordinals, main, held, topology, counts, indexed, depthTest,
                blend, masks, targets, progs, ndcs, vcols, tex0s, n, floor, now);
    }

    // --- #1494 K26 instruments (facet-1494k27-1219, PREREG-K26 in
    // night-queue/facet-1494k26-1219/PREREG-K26.md): K25 separated the two
    // post-content main quads by program (prog=9 vs prog=11) but neither the
    // guest call site nor the sampled texture's content at sink-accept time
    // was recorded, and no existing census shares a join key with the arm
    // ring. K26 adds, at the same sink seat and probe-enabled only:
    // (1) k26ArmStacks - the guest caller stack (top 6 frames above the
    // sink) for draws whose resolved tex0 image is the presented borrow
    // image or whose program differs from the previous sink draw,
    // rate-limited to the first 4 occurrences per (prog, stack) pair per
    // frame; (2) per-arm tex0Black - the black-texel count of the draw's
    // tex0 image at sink-accept time. A synchronous host readback cannot
    // execute at this seat (the frame's command buffer is still open and
    // the image may be attached to the in-progress pass; the K19 seat
    // documents the same constraint), so an image that is not
    // host-readable here records tex0Black=NA plus its reason class
    // (layout / ownership / none) - NA is a measured outcome, per PREREG.
    // Recording only; both fields are absent when the probe is disabled.
    private static final String[] k26ArmTex0Black = new String[K24_ARM_RING_CAP];
    private static final int K26_STACK_CAP = 64;
    private static final int K26_STACK_RATE_LIMIT = 4;
    private static final long[] k26StackOrdinals = new long[K26_STACK_CAP];
    private static final long[] k26StackProgs = new long[K26_STACK_CAP];
    private static final int[] k26StackHashes = new int[K26_STACK_CAP];
    private static final String[] k26StackTops = new String[K26_STACK_CAP];
    private static int k26StackSize;
    private static int k26StackHead;
    private static long k26PrevProg;
    private static boolean k26PrevProgKnown;
    private static long k26RateFrame = Long.MIN_VALUE;
    private static final java.util.HashMap<String, Integer> k26StackRate =
            new java.util.HashMap<>();

    /** Pure: the stable hash of one captured stack's joined frame text. */
    static int k26StackHash(String joinedFrames) {
        return joinedFrames.hashCode();
    }

    /** Pure: whether the (prog, stack) pair may still record in this frame (first 4). */
    static boolean k26RateAllows(int alreadyRecordedThisFrame) {
        return alreadyRecordedThisFrame < K26_STACK_RATE_LIMIT;
    }

    /** Pure: one K26 stack entry's text form. */
    static String k26StackEntryText(long ordinal, long prog, int stackHash, String stackTop) {
        return ordinal + ":" + prog + ":" + Integer.toHexString(stackHash) + ":" + stackTop;
    }

    /** Pure: the K26 stack entries whose ordinals fall in (floor, now], oldest first, or NONE. */
    static String k26StacksText(long[] ordinals, long[] progs, int[] hashes, String[] tops,
            int n, long floor, long now) {
        if (floor < 0L) return "NONE";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (ordinals[i] <= floor || ordinals[i] > now) continue;
            if (out.length() > 0) out.append(',');
            out.append(k26StackEntryText(ordinals[i], progs[i], hashes[i], tops[i]));
        }
        return out.length() == 0 ? "NONE" : out.toString();
    }

    /** Pure: the per-arm tex0Black entries whose ordinals fall in (floor, now], or NONE. */
    static String k26Tex0BlackText(long[] ordinals, String[] values, int n, long floor, long now) {
        if (floor < 0L) return "NONE";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (ordinals[i] <= floor || ordinals[i] > now || values[i] == null) continue;
            if (out.length() > 0) out.append(',');
            out.append(ordinals[i]).append(":tex0Black=").append(values[i]);
        }
        return out.length() == 0 ? "NONE" : out.toString();
    }

    /**
     * K26 gate, asked by the sink before it pays a stack capture: the draw's
     * tex0 is the presented borrow image, or its program differs from the
     * previous sink draw's. Pure read; {@link #noteK26Arm} owns the state.
     */
    public static synchronized boolean k26ShouldCaptureStack(long prog, long tex0) {
        if (!enabled()) return false;
        if (tex0 != 0L && tex0 == currentBorrowImage) return true;
        return k26PrevProgKnown && prog != k26PrevProg;
    }

    /** K26 seat: one sink draw's tex0Black value and, when captured, its guest stack. */
    public static synchronized void noteK26Arm(long prog, String tex0Black,
            String[] stackFrames, long frameId) {
        if (!enabled()) return;
        applyK26Arm(BackendCallCounters.lane3Draws() + 1L, prog, tex0Black, stackFrames, frameId);
    }

    /** Package-private so the contract test can drive K26 without the probe enable gate. */
    static synchronized void applyK26Arm(long ordinal, long prog, String tex0Black,
            String[] stackFrames, long frameId) {
        k26PrevProg = prog;
        k26PrevProgKnown = true;
        for (int i = 0; i < k24ArmSize; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - 1 - i) % K24_ARM_RING_CAP;
            if (k24ArmOrdinals[s] == ordinal) { k26ArmTex0Black[s] = tex0Black; break; }
        }
        if (stackFrames == null || stackFrames.length == 0) return;
        String joined = String.join(";", stackFrames);
        int hash = k26StackHash(joined);
        if (frameId != k26RateFrame) {
            k26StackRate.clear();
            k26RateFrame = frameId;
        }
        String key = prog + ":" + hash;
        int seen = k26StackRate.getOrDefault(key, 0);
        if (!k26RateAllows(seen)) return;
        k26StackRate.put(key, seen + 1);
        int slot = k26StackHead;
        k26StackHead = (k26StackHead + 1) % K26_STACK_CAP;
        if (k26StackSize < K26_STACK_CAP) k26StackSize++;
        k26StackOrdinals[slot] = ordinal;
        k26StackProgs[slot] = prog;
        k26StackHashes[slot] = hash;
        k26StackTops[slot] = stackFrames[0];
    }

    /** The live stack ring's text form over the ordinal span (floor, now]. */
    static synchronized String k26StacksRingText(long floor, long now) {
        int n = k26StackSize;
        long[] ordinals = new long[n];
        long[] progs = new long[n];
        int[] hashes = new int[n];
        String[] tops = new String[n];
        for (int i = 0; i < n; i++) {
            int s = (k26StackHead + K26_STACK_CAP - n + i) % K26_STACK_CAP;
            ordinals[i] = k26StackOrdinals[s];
            progs[i] = k26StackProgs[s];
            hashes[i] = k26StackHashes[s];
            tops[i] = k26StackTops[s];
        }
        return k26StacksText(ordinals, progs, hashes, tops, n, floor, now);
    }

    /** The live arm ring's per-arm tex0Black text form over the ordinal span (floor, now]. */
    static synchronized String k26Tex0BlackRingText(long floor, long now) {
        int n = k24ArmSize;
        long[] ordinals = new long[n];
        String[] values = new String[n];
        for (int i = 0; i < n; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - n + i) % K24_ARM_RING_CAP;
            ordinals[i] = k24ArmOrdinals[s];
            values[i] = k26ArmTex0Black[s];
        }
        return k26Tex0BlackText(ordinals, values, n, floor, now);
    }

    // --- #1494 K27 instruments (facet-1494k29-1219, PREREG-K27 in
    // night-queue/facet-1494k29-1219/PREREG-K27.md): K26-B showed prog=9
    // and prog=11 are one guest feature submitted through two programs
    // from the same guest call site (DirectGlDrawAssembler#submit), and
    // at the sink seat the arms' tex0 content was NA:layout - not
    // host-readable there. At the call-site seat the guest texture's
    // content IS host-readable: the capture store retains the guest's
    // texture uploads as host RGBA8. So the assembler, probe-enabled
    // only and gated on a program/guest-texture change, samples the
    // sampler-0 guest texture's level-0 upload and stashes the result;
    // submit -> submitDraw is one synchronous call, so the sink seat
    // consumes the stash and joins it to the arm entry by ordinal,
    // beside the K26 fields. Recording only; both fields are absent
    // when the probe is disabled.
    private static final String[] k27ArmTex0Upload = new String[K24_ARM_RING_CAP];
    private static final String[] k27ArmTex0Guest = new String[K24_ARM_RING_CAP];
    private static String k27PendingUpload;
    private static String k27PendingGuest;

    /** Pure: the black-texel count of one RGBA8 host upload, centre-strided to at most 4096 texels. */
    public static String k27UploadValue(java.nio.ByteBuffer rgba, int width, int height) {
        if (rgba == null || width <= 0 || height <= 0) return "NA:no-upload";
        long texels = (long) width * (long) height;
        long capacityTexels = rgba.remaining() / 4L;
        if (capacityTexels < texels) texels = capacityTexels;
        if (texels <= 0L) return "NA:no-upload";
        long stride = Math.max(1L, texels / 4096L);
        int base = rgba.position();
        long black = 0L;
        long sampled = 0L;
        for (long t = 0L; t < texels; t += stride) {
            int i = base + (int) (t * 4L);
            if (rgba.get(i) == 0 && rgba.get(i + 1) == 0 && rgba.get(i + 2) == 0) black++;
            sampled++;
        }
        return black + "/" + sampled;
    }

    /** Pure: the audit-safe guest field text (guest name + mirror source, separators folded). */
    public static String k27GuestText(int guestName, String mirrorSource) {
        String source = mirrorSource == null ? "no-entry" : mirrorSource;
        return guestName + ":" + source.replace(' ', '_').replace(',', '_');
    }

    /** Pure: one K27 field's ring text over the ordinal span (floor, now], or NONE. */
    static String k27FieldText(long[] ordinals, String[] values, String label, int n,
            long floor, long now) {
        if (floor < 0L) return "NONE";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < n; i++) {
            if (ordinals[i] <= floor || ordinals[i] > now || values[i] == null) continue;
            if (out.length() > 0) out.append(',');
            out.append(ordinals[i]).append(':').append(label).append('=').append(values[i]);
        }
        return out.length() == 0 ? "NONE" : out.toString();
    }

    /** Call-site seat (assembler submit): stash this draw's tex0 capture for the sink seat. */
    public static synchronized void noteK27CallSiteCapture(String upload, String guest) {
        if (!enabled()) return;
        k27PendingUpload = upload;
        k27PendingGuest = guest;
    }

    /** Sink seat: take the pending call-site capture, or null when this draw had none. */
    public static synchronized String[] takeK27CallSiteCapture() {
        String[] capture = k27PendingUpload == null ? null
                : new String[]{k27PendingUpload, k27PendingGuest};
        k27PendingUpload = null;
        k27PendingGuest = null;
        return capture;
    }

    /** K27 seat: join the consumed call-site capture to this sink draw's arm entry. */
    public static synchronized void noteK27Arm(String upload, String guest) {
        if (!enabled()) return;
        applyK27Arm(BackendCallCounters.lane3Draws() + 1L, upload, guest);
    }

    /** Package-private so the contract test can drive K27 without the probe enable gate. */
    static synchronized void applyK27Arm(long ordinal, String upload, String guest) {
        for (int i = 0; i < k24ArmSize; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - 1 - i) % K24_ARM_RING_CAP;
            if (k24ArmOrdinals[s] == ordinal) {
                k27ArmTex0Upload[s] = upload;
                k27ArmTex0Guest[s] = guest;
                return;
            }
        }
    }

    /** The live arm ring's per-arm K27 tex0Upload text form over the ordinal span (floor, now]. */
    static synchronized String k27Tex0UploadRingText(long floor, long now) {
        int n = k24ArmSize;
        long[] ordinals = new long[n];
        String[] values = new String[n];
        for (int i = 0; i < n; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - n + i) % K24_ARM_RING_CAP;
            ordinals[i] = k24ArmOrdinals[s];
            values[i] = k27ArmTex0Upload[s];
        }
        return k27FieldText(ordinals, values, "tex0Upload", n, floor, now);
    }

    /** The live arm ring's per-arm K27 tex0Guest text form over the ordinal span (floor, now]. */
    static synchronized String k27Tex0GuestRingText(long floor, long now) {
        int n = k24ArmSize;
        long[] ordinals = new long[n];
        String[] values = new String[n];
        for (int i = 0; i < n; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - n + i) % K24_ARM_RING_CAP;
            ordinals[i] = k24ArmOrdinals[s];
            values[i] = k27ArmTex0Guest[s];
        }
        return k27FieldText(ordinals, values, "tex0Guest", n, floor, now);
    }

    // --- #1494 K28 instruments (PREREG-K28 in
    // night-queue/facet-1494k28-1219/PREREG-K28.md): K27-A showed the
    // call-site host upload of the published-image guest is full-black.
    // K28 separates the capture-store writer (M1) from the published
    // VkImage's own content (M2). M1 rides the K27 stash: the assembler
    // also reads TextureCaptureStore's per-key writer record for the
    // guest and the sink seat joins it to the arm as k28ArmUploadWriter.
    // M2 records two device readbacks of the published image: (a) at the
    // publish seat, immediately after publishExternalImage succeeds in
    // PresentSwapchain.facet$publishFrameTexture, and (b) at the present
    // seat beside the K19 readbacks (the declared fallback seat for the
    // call-site point: a synchronous readback cannot execute at the sink
    // or call-site seat while the frame's command buffer is open, the
    // same constraint K19b disclosed). Both are black/sampled over the
    // readback's ARGB texels. Recording only; absent stays NA.
    private static final String[] k28ArmUploadWriter = new String[K24_ARM_RING_CAP];
    private static String k28PendingWriter;
    private static String k28M2PublishText = "NA";
    private static String k28M2CallSiteText = "NA";
    private static long k28PublishedImage;
    private static int k28PublishedGuest;
    private static int k28PublishedWidth;
    private static int k28PublishedHeight;
    private static int k28PublishReadbacks;

    /** Pure: the black/sampled form of one ARGB readback (K28 M2). */
    public static String k28ReadbackValue(int[] pixels) {
        if (pixels == null || pixels.length == 0) return "NA:no-readback";
        return k17CountBlackPixels(pixels) + "/" + pixels.length;
    }

    /** Call-site seat (K28): stash the M1 writer record beside the K27 capture. */
    public static synchronized void noteK28CallSiteWriter(String writer) {
        if (!enabled()) return;
        k28PendingWriter = writer;
    }

    /** Sink seat: take the pending M1 writer record, or null when this draw had none. */
    public static synchronized String takeK28CallSiteWriter() {
        String writer = k28PendingWriter;
        k28PendingWriter = null;
        return writer;
    }

    /** K28 seat: join the M1 writer record to this sink draw's arm entry. */
    public static synchronized void noteK28Arm(String writer) {
        if (!enabled()) return;
        applyK28Arm(BackendCallCounters.lane3Draws() + 1L, writer);
    }

    static synchronized void applyK28Arm(long ordinal, String writer) {
        for (int i = 0; i < k24ArmSize; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - 1 - i) % K24_ARM_RING_CAP;
            if (k24ArmOrdinals[s] == ordinal) {
                k28ArmUploadWriter[s] = writer;
                return;
            }
        }
    }

    static synchronized String k28WriterRingText(long floor, long now) {
        int n = k24ArmSize;
        long[] ordinals = new long[n];
        String[] values = new String[n];
        for (int i = 0; i < n; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - n + i) % K24_ARM_RING_CAP;
            ordinals[i] = k24ArmOrdinals[s];
            values[i] = k28ArmUploadWriter[s];
        }
        return k27FieldText(ordinals, values, "writer", n, floor, now);
    }

    /** Publish seat gate (K28 M2a): at most 512 publish readbacks per run. */
    public static synchronized boolean k28ShouldReadbackPublish() {
        return enabled() && k28PublishReadbacks < 512;
    }

    /** Publish seat (K28 M2a): the published image's readback right after publish. */
    public static synchronized void noteK28Publish(int guest, long image, int width, int height,
            int[] pixels) {
        if (!enabled()) return;
        k28PublishReadbacks++;
        k28PublishedGuest = guest;
        k28PublishedImage = image;
        k28PublishedWidth = width;
        k28PublishedHeight = height;
        k28M2PublishText = guest + ":" + k28ReadbackValue(pixels);
    }

    /** The last published image identity for the K28 M2b present-seat readback, or null. */
    public static synchronized long[] k28PublishedImageForReadback() {
        if (!enabled() || k28PublishedImage == 0L) return null;
        return new long[]{k28PublishedGuest, k28PublishedImage, k28PublishedWidth, k28PublishedHeight};
    }

    /** Present seat (K28 M2b): the published image's readback after the arms consumed it. */
    public static synchronized void noteK28CallSiteReadback(int guest, int[] pixels) {
        if (!enabled()) return;
        k28M2CallSiteText = guest + ":" + k28ReadbackValue(pixels);
    }

    // --- #1494 K29 instrument (PREREG-K29 in
    // night-queue/facet-1494k29leg-1219/PREREG-K29.md): K28-B showed the
    // published image is already full-black at publish. K29 moves the
    // readback seat to the publish door's entry in
    // PresentSwapchain.facet$publishFrameTexture: after the sink pass has
    // completed for the frame and before publishExternalImage runs (and
    // before the same-image early return, which the K28 M2a seat could
    // not observe). The image argument at that door is the frame colour
    // image / chain pair colour image itself, so this readback is the
    // post-sink, pre-publish content of that image. Recording only;
    // absent stays NA.
    private static String k29PrePublishText = "NA";
    private static int k29PrePublishReadbacks;

    /** Pure: one K29 pre-publish entry's text form. */
    static String k29EntryText(int guest, long image, int[] pixels) {
        return guest + ":0x" + Long.toHexString(image) + ":" + k28ReadbackValue(pixels);
    }

    /** Pre-publish seat gate (K29): at most 512 pre-publish readbacks per run. */
    public static synchronized boolean k29ShouldReadbackPrePublish() {
        return enabled() && k29PrePublishReadbacks < 512;
    }

    /** Pre-publish seat (K29): the colour image's readback before publish. */
    public static synchronized void noteK29PrePublish(int guest, long image, int[] pixels) {
        if (!enabled()) return;
        k29PrePublishReadbacks++;
        k29PrePublishText = k29EntryText(guest, image, pixels);
    }

    // --- #1494 K30 instruments (PREREG-K30 in
    // night-queue/facet-1494k30-1219/PREREG-K30.md, issue #1494 comment
    // 7864414535): K29-B showed the frame colour image is already
    // full-black at the publish door (M1) while the sink fragment output
    // is non-black, so the blackening sits in store / copy / clear /
    // layout transition between them. K30 bisects that window at two
    // new readback seats on the same frame colour image, in the K29
    // form (synchronous device readback, recording only, capped):
    // P1 (k30Store) at the real endRendering of the pass holding the
    // sink joined batch - the Lane2 winPassEnd close, or, when
    // MAIN_PASS_COALESCE defers that close, the
    // FrameCoordinator.closeMainCoalescedPassIfOpen seat; the first
    // such close after the K21a joined identity is noted is the seat,
    // and the capture is taken once per audit interval. P2
    // (k30PostFrame) at the FrameCoordinator submit seat, after every
    // window/pass of the same frame has been recorded and before the
    // frame's submission. The frame colour image has no guest texture
    // name at these seats, so the guest field is 0. Resolve is absent
    // by code inspection (single-sample frame image, no resolve
    // attachment), so no seat observes it. The capture flags reset
    // with the K21 interval in snapshotK21AuditText.
    private static String k30StoreText = "NA";
    private static String k30PostFrameText = "NA";
    private static boolean k30StoreCaptured;
    private static boolean k30PostFrameCaptured;
    private static int k30Readbacks;

    /** Pure: whether one readback value is full-black. */
    static boolean k30FullBlack(int black, int total) {
        return total > 0 && black == total;
    }

    /**
     * Pure: the PREREG-K30 verdict band. Each seat is known or unknown
     * and, when known, full-black or not; the band names the first
     * interval in which black appears, or K30-D when a seat is missing
     * or no seat is black (which contradicts the K29 result).
     */
    static String k30Band(boolean p1Known, boolean p1FullBlack,
            boolean p2Known, boolean p2FullBlack,
            boolean m1Known, boolean m1FullBlack) {
        if (!p1Known || !p2Known || !m1Known) return "K30-D";
        if (p1FullBlack) return "K30-A";
        if (p2FullBlack) return "K30-B";
        if (m1FullBlack) return "K30-C";
        return "K30-D";
    }

    /** P1 seat gate (K30): once per audit interval, after the joined batch is noted. */
    public static synchronized boolean k30ShouldReadbackStore() {
        return enabled() && !k30StoreCaptured && k21JoinedIndexCount >= 0L && k30Readbacks < 512;
    }

    /** P1 seat (K30): the colour image's readback right after the sink pass's real close. */
    public static synchronized void noteK30Store(int guest, long image, int[] pixels) {
        if (!enabled()) return;
        k30Readbacks++;
        k30StoreCaptured = true;
        k30StoreText = k29EntryText(guest, image, pixels);
    }

    /** P2 seat gate (K30): once per audit interval, after the joined batch is noted. */
    public static synchronized boolean k30ShouldReadbackPostFrame() {
        return enabled() && !k30PostFrameCaptured && k21JoinedIndexCount >= 0L && k30Readbacks < 512;
    }

    /** P2 seat (K30): the colour image's readback after the frame's recording, before submit. */
    public static synchronized void noteK30PostFrame(int guest, long image, int[] pixels) {
        if (!enabled()) return;
        k30Readbacks++;
        k30PostFrameCaptured = true;
        k30PostFrameText = k29EntryText(guest, image, pixels);
    }

    // --- #1494 K31 instruments (PREREG-K31 in issue #1494 comment
    // 7868589663): K30-C placed the blackening in the B4 interval
    // (P2 submit seat -> publish door), and the static bisection of
    // that interval named one primary candidate: the
    // clear-without-blit branch of
    // GllessFrameTarget.materializeBorrowedColorToOwned, taken when the
    // borrowed image's resolved layout is UNDEFINED. K31 witnesses
    // that branch and the copy it performs, in the K29/K30 form
    // (recording only, synchronous device readback, once per audit
    // interval, capped):
    // M31-A (k31Branch) at materializeBorrowedColorToOwned entry: the
    // borrowed image's recording layout, the tracked colour layout,
    // the owned layout, both handles, and the branch taken. No
    // readback.
    // M31-B (k31Borrowed / k31Owned) immediately after a successful
    // materialize at its call seats: the borrowed image read back
    // under its tracked layout and the owned image under its true
    // resting layout (facet$ownedColorImageLayout), so the copy's
    // input and output are witnessed in the same frame.
    // M31-C (k31Publish) at the publish door beside the K29 seat: the
    // frame image read back under its true per-image resting layout
    // instead of the declared published layout the K29 seat uses
    // (after materialization the owned image rests in
    // SHADER_READ_ONLY_OPTIMAL, not COLOR_ATTACHMENT_OPTIMAL, so the
    // K29 barrier oldLayout disagrees with the image there).
    // The capture flags reset with the K21 interval in
    // snapshotK21AuditText.
    private static String k31BranchText = "NA";
    private static String k31BorrowedText = "NA";
    private static String k31OwnedText = "NA";
    private static String k31PublishText = "NA";
    private static boolean k31BranchCaptured;
    private static boolean k31PairCaptured;
    private static boolean k31PublishCaptured;
    private static boolean k31BranchUndefinedClear;
    private static int k31Readbacks;

    /** Pure: names the materialize branch M31-A records. */
    static String k31BranchName(boolean undefinedClear) {
        return undefinedClear ? "UNDEFINED_CLEAR" : "BLIT";
    }

    /** Pure: one M31-A branch record's text form. */
    static String k31BranchText(int recordedBorrowed, int trackedColor, int ownedLayout,
            long borrowedImage, long ownedImage, boolean undefinedClear) {
        return "rec=" + layoutName(recordedBorrowed)
                + " tracked=" + layoutName(trackedColor)
                + " owned=" + layoutName(ownedLayout)
                + " borrowed=0x" + Long.toHexString(borrowedImage)
                + " ownedImg=0x" + Long.toHexString(ownedImage)
                + " branch=" + k31BranchName(undefinedClear);
    }

    /**
     * Pure: the PREREG-K31 verdict band. K31-A when M31-A took the
     * UNDEFINED-clear branch; K31-B when the branch blits, the borrowed
     * input is non-black and the owned output is full-black; K31-C when
     * both M31-B images are non-black and the corrected publish-door
     * readback is full-black; K31-D when any seat is missing or no seat
     * is black (an instrument fault against the K30 result).
     */
    static String k31Band(boolean branchKnown, boolean undefinedClear,
            boolean borrowedKnown, boolean borrowedFullBlack,
            boolean ownedKnown, boolean ownedFullBlack,
            boolean publishKnown, boolean publishFullBlack) {
        if (!branchKnown || !borrowedKnown || !ownedKnown || !publishKnown) return "K31-D";
        if (undefinedClear) return "K31-A";
        if (!borrowedFullBlack && ownedFullBlack) return "K31-B";
        if (!ownedFullBlack && publishFullBlack) return "K31-C";
        return "K31-D";
    }

    /** M31-A seat gate: once per audit interval, after the joined batch is noted. */
    public static synchronized boolean k31ShouldRecordBranch() {
        return enabled() && !k31BranchCaptured && k21JoinedIndexCount >= 0L;
    }

    /** M31-A seat: the materialize entry branch record. */
    public static synchronized void noteK31Branch(int recordedBorrowed, int trackedColor,
            int ownedLayout, long borrowedImage, long ownedImage, boolean undefinedClear) {
        if (!enabled()) return;
        k31BranchCaptured = true;
        k31BranchUndefinedClear = undefinedClear;
        k31BranchText = k31BranchText(recordedBorrowed, trackedColor, ownedLayout,
                borrowedImage, ownedImage, undefinedClear);
    }

    /** M31-B seat gate: once per audit interval, after the joined batch is noted. */
    public static synchronized boolean k31ShouldReadbackPair() {
        return enabled() && !k31PairCaptured && k21JoinedIndexCount >= 0L && k31Readbacks < 512;
    }

    /** M31-B seat: the paired borrowed/owned readbacks at materialize exit. */
    public static synchronized void noteK31Pair(long borrowedImage, int[] borrowedPixels,
            long ownedImage, int[] ownedPixels) {
        if (!enabled()) return;
        k31Readbacks += 2;
        k31PairCaptured = true;
        k31BorrowedText = k29EntryText(0, borrowedImage, borrowedPixels);
        k31OwnedText = k29EntryText(0, ownedImage, ownedPixels);
    }

    /** M31-C seat gate: once per audit interval, after the joined batch is noted. */
    public static synchronized boolean k31ShouldReadbackPublishCorrected() {
        return enabled() && !k31PublishCaptured && k21JoinedIndexCount >= 0L && k31Readbacks < 512;
    }

    /** M31-C seat: the publish door's corrected-layout readback. */
    public static synchronized void noteK31Publish(int guest, long image, int[] pixels) {
        if (!enabled()) return;
        k31Readbacks++;
        k31PublishCaptured = true;
        k31PublishText = k29EntryText(guest, image, pixels);
    }

    // --- #1494 K32 instruments (PREREG-K32 in issue #1494 comment
    // 7869542968): K31-D left the K29 seat's full-black third handle
    // (guest 568, a Pair colour image by elimination) unattributed:
    // the K29 seat is last-write-wins and not audit-tied, so its
    // reading may not witness the audit frame's publication at all.
    // K32 censuses EVERY publication in the audit interval instead:
    // M32-A (k32Census) at the publish door, for every door call -
    // guest, handle, view, extent, route class, owner identity/slot,
    // the assumed layout, the image's true resting layout, the
    // same-image early-return flag, and a readback under the true
    // layout; M32-B the same entry form at the two republication
    // seats that bypass the door (prune / sync); M32-C (k32Prov) a
    // handle-keyed provenance registry snapshotted from the target's
    // live pairs when the interval's first census entry lands;
    // M32-D the last writer of each censused pair image, joined at
    // audit time from the K13 ledger, the pair's transparent-black
    // clear record and the K18 touch census; M32-E (k32Join) the
    // K25 arm ring's tex0 handles joined to the census by handle.
    // All seats are recording-only and capture only inside the audit
    // interval (after the K21 joined batch is noted, before the
    // audit snapshot); the census and registry reset with the K21
    // interval in snapshotK21AuditText. The K29 seat stays as-is for
    // continuity but is EXCLUDED from the K32 verdict (PREREG-K32
    // section 2, M32-A).
    static final String K32_FRAME_BORROWED = "FRAME_BORROWED";
    static final String K32_FRAME_OWNED = "FRAME_OWNED";
    static final String K32_CHAIN_PAIR = "CHAIN_PAIR";
    static final String K32_CHAIN_PAIR_SLOT = "CHAIN_PAIR_SLOT";
    static final String K32_DEFAULT_PAIR = "DEFAULT_PAIR";
    static final String K32_REPUBLISH_PRUNE = "REPUBLISH_PRUNE";
    static final String K32_REPUBLISH_SYNC = "REPUBLISH_SYNC";
    static final String K32_UNKNOWN = "UNKNOWN";
    /** M32-D writer kinds for the K32 band. */
    static final int K32_WRITER_NA = 0;
    static final int K32_WRITER_STORE_NONBLACK = 1;
    static final int K32_WRITER_ALREADY_BLACK = 2;
    static final int K32_WRITER_STORE_UNKNOWN = 3;

    private static final int K32_CENSUS_CAP = 64;
    private static final int[] k32Guests = new int[K32_CENSUS_CAP];
    private static final long[] k32Images = new long[K32_CENSUS_CAP];
    private static final long[] k32Views = new long[K32_CENSUS_CAP];
    private static final int[] k32Widths = new int[K32_CENSUS_CAP];
    private static final int[] k32Heights = new int[K32_CENSUS_CAP];
    private static final String[] k32Routes = new String[K32_CENSUS_CAP];
    private static final long[] k32Identities = new long[K32_CENSUS_CAP];
    private static final int[] k32Slots = new int[K32_CENSUS_CAP];
    private static final int[] k32AssumedLayouts = new int[K32_CENSUS_CAP];
    private static final int[] k32TrueLayouts = new int[K32_CENSUS_CAP];
    private static final boolean[] k32EarlyReturns = new boolean[K32_CENSUS_CAP];
    private static final long[] k32Blacks = new long[K32_CENSUS_CAP];
    private static final long[] k32Totals = new long[K32_CENSUS_CAP];
    private static final boolean[] k32ClearedFlags = new boolean[K32_CENSUS_CAP];
    private static int k32CensusCount;
    private static boolean k32CensusOverflow;
    private static int k32Readbacks;
    // #1494 K32 B1: Pair-specific lightweight writer ring ledger. k13Ledger is
    // guarded to borrowedPresentImage only, so Pair images never enter it;
    // non-borrow color-attachment begins in Lane2ImmediateRecorder and
    // VulkanDynamicRendering record into this ring instead, and pass ends close
    // the open entry's draw count so later passes cannot leak draws into it.
    private static final int K32_PAIR_LEDGER_CAP = 64;
    private static final long[] k32PairImages = new long[K32_PAIR_LEDGER_CAP];
    private static final int[] k32PairLoadOps = new int[K32_PAIR_LEDGER_CAP];
    private static final long[] k32PairDrawsStart = new long[K32_PAIR_LEDGER_CAP];
    private static final long[] k32PairDrawsEnd = new long[K32_PAIR_LEDGER_CAP];
    private static int k32PairLedgerHead;
    private static int k32PairLedgerCount;
    // #1494 K32 B2: post-submit re-readback target and text, populated by
    // computeK32Text at logPresent and consumed in the k17 post-submit window
    // (after all frame CBs are submitted, before presentDirect/BLACK_AUDIT).
    private static int k32PostSubmitGuest;
    private static long k32PostSubmitImage;
    private static int k32PostSubmitWidth;
    private static int k32PostSubmitHeight;
    private static int k32PostSubmitLayout;
    private static String auditK32PostSubmitRbText = "NA";
    private static final java.util.HashMap<Long, String> k32ProvByHandle =
            new java.util.HashMap<>();
    private static final java.util.HashMap<Long, String> k32ProvClassByHandle =
            new java.util.HashMap<>();
    private static boolean k32ProvSnapshotDone;
    private static String auditK32Text = "k32Census=none k32Prov=none k32Join=none k32Band=K32-E";

    /** Pure: whether a route class is a Pair provenance class. */
    static boolean k32IsPairClass(String route) {
        return K32_CHAIN_PAIR.equals(route) || K32_CHAIN_PAIR_SLOT.equals(route)
                || K32_DEFAULT_PAIR.equals(route);
    }

    /** Pure: one M32-C provenance registry entry's text form. */
    static String k32ProvText(long handle, String route, long identity, int slot,
            int width, int height, int format, long serial) {
        return "0x" + Long.toHexString(handle) + ":" + route
                + ":id=" + (identity == Long.MIN_VALUE ? "none" : "0x" + Long.toHexString(identity))
                + ":slot=" + slot + ":" + width + "x" + height
                + ":fmt=" + format + ":serial=" + serial;
    }

    /** Pure: one M32-A/B census entry's text form. */
    static String k32EntryText(int guest, long image, long view, int width, int height,
            String route, long identity, int slot, int assumedLayout, int trueLayout,
            boolean earlyReturn, long black, long total, String writer) {
        return guest + ":0x" + Long.toHexString(image) + ":0x" + Long.toHexString(view)
                + ":" + width + "x" + height + ":" + route
                + ":id=" + (identity == Long.MIN_VALUE ? "none" : "0x" + Long.toHexString(identity))
                + ":slot=" + slot
                + ":assumed=" + layoutName(assumedLayout) + ":true=" + layoutName(trueLayout)
                + ":early=" + earlyReturn + ":rb=" + black + "/" + total
                + ":writer=" + writer;
    }

    /**
     * Pure: the M32-D writer form for one pair image. A producing
     * window in the K13 ledger is a STORE of its load op; a pair the
     * ledger never wrote but the target records as cleared
     * transparent-black is CLEAR_ONLY; a pair with neither record was
     * never written since allocation (NONE).
     */
    static String k32WriterText(boolean hasWindow, int loadOp, long draws,
            boolean clearedTransparentBlack, boolean windowKnown) {
        if (!windowKnown) return "NA";
        if (hasWindow) return "STORE:" + loadOpName(loadOp) + ":draws=" + draws;
        return clearedTransparentBlack ? "CLEAR_ONLY" : "NONE";
    }

    /** Pure: the M32-D writer kind the K32 band consumes. */
    static int k32WriterKind(boolean hasWindow, int loadOp, long draws,
            boolean clearedTransparentBlack, boolean windowKnown) {
        if (!windowKnown) return K32_WRITER_NA;
        if (!hasWindow) return K32_WRITER_ALREADY_BLACK;
        if (clearedTransparentBlack || draws <= 0L) return K32_WRITER_ALREADY_BLACK;
        return K32_WRITER_STORE_NONBLACK;
    }

    // #1494 K33 (PREREG-K33): the K32-B verdict left one ordering question
    // open - at the publish door in the audit frame, the censused pair held
    // only its framebuffer clear. Either its producing draw group was still
    // unrecorded at door time, or the game never issued that pass in the
    // pause frame. The door line below is printed at door time, while the
    // K32 census is armed, and carries the pair's own counters plus the
    // immediate-group state for the published identity, which is exactly
    // the evidence that separates the two.
    private static int k33DoorLines;

    /** Pure: one K33 door-ordering line's text form (the K34/K35/K37 fields ride at the tail). */
    static String k33DoorText(int guest, long identity, long frame, int pairCreations, int pairClears,
            int queuedForIdentity, int recordedForIdentity, boolean currentGroupForIdentity,
            long gameClearsQueued, long gameClearsInPass,
            long k34DoorTag, int k34LastWindowSeq, long k34LastWindowTag, long k34LastWindowDraws,
            long k34LastClearTag,
            long k35WinLane2, long k35WinFunnel, long k35SinkBegins, long k35LastSinkTag,
            long k35ChainExec, long k35ChainRefU, long k35ChainRefC, String k35ChainReason,
            long k37ImgLastTag, String k37ImgLastKind,
            long k37IdLastTag, String k37IdLastKind,
            long k37SideDraws, long k37SideLastDrawTag,
            long k37SideDrawsTotal, long k37SideClearsTotal) {
        return "FACET_K33_DOOR guest=" + guest
                + " identity=0x" + Long.toHexString(identity)
                + " frame=" + frame
                + " pairCreations=" + pairCreations
                + " pairClears=" + pairClears
                + " queuedForIdentity=" + queuedForIdentity
                + " recordedForIdentity=" + recordedForIdentity
                + " currentGroupForIdentity=" + currentGroupForIdentity
                + " gameClearsQueued=" + gameClearsQueued
                + " gameClearsInPass=" + gameClearsInPass
                + " k34DoorTag=" + k34DoorTag
                + " k34LastWindowSeq=" + k34LastWindowSeq
                + " k34LastWindowTag=" + k34LastWindowTag
                + " k34LastWindowDraws=" + k34LastWindowDraws
                + " k34LastClearTag=" + k34LastClearTag
                + " k35WinLane2=" + k35WinLane2
                + " k35WinFunnel=" + k35WinFunnel
                + " k35SinkBegins=" + k35SinkBegins
                + " k35LastSinkTag=" + k35LastSinkTag
                + " k35ChainExec=" + k35ChainExec
                + " k35ChainRefU=" + k35ChainRefU
                + " k35ChainRefC=" + k35ChainRefC
                + " k35ChainReason=" + (k35ChainReason == null ? "none" : k35ChainReason)
                + " k37ImgLastTag=" + k37ImgLastTag
                + " k37ImgLastKind=" + (k37ImgLastKind == null ? "none" : k37ImgLastKind)
                + " k37IdLastTag=" + k37IdLastTag
                + " k37IdLastKind=" + (k37IdLastKind == null ? "none" : k37IdLastKind)
                + " k37SideDraws=" + k37SideDraws
                + " k37SideLastDrawTag=" + k37SideLastDrawTag
                + " k37SideDrawsTotal=" + k37SideDrawsTotal
                + " k37SideClearsTotal=" + k37SideClearsTotal;
    }

    /** M33 seat: one publish-door chain-pair observation, printed at door time while the K32 census is armed. */
    public static synchronized void noteK33Door(int guest, long identity, long frame, int pairCreations,
            int pairClears, int queuedForIdentity, int recordedForIdentity, boolean currentGroupForIdentity,
            long gameClearsQueued, long gameClearsInPass, long pairImage) {
        if (!k32ShouldCensus() || k33DoorLines >= 64) return;
        k33DoorLines++;
        long[] k34 = applyK34DoorJoin(pairImage, k32TotalDraws());
        long[] k35 = applyK35DoorJoin(pairImage);
        K37DoorJoin k37 = applyK37DoorJoin(pairImage, identity, k34[0], guest, true);
        System.out.println("[Facet] " + k33DoorText(guest, identity, frame, pairCreations, pairClears,
                queuedForIdentity, recordedForIdentity, currentGroupForIdentity,
                gameClearsQueued, gameClearsInPass,
                k34[0], (int) k34[1], k34[2], k34[3], k34[4],
                k35[0], k35[1], k35[2], k35[3], k35[4], k35[5], k35[6], k35ChainReasonText(),
                k37.imgLastTag, k37.imgLastKind, k37.idLastTag, k37.idLastKind,
                k37.sideDraws, k37.sideLastDrawTag, k37.sideDrawsTotal, k37.sideClearsTotal));
    }

    // #1494 K37 (PREREG-K37): image-keyed + identity-keyed shared sequence
    // ledger across six seats, sharing the K34 monotonic order counter
    // (k34NextTag) during the K32 census interval:
    //   1. VulkanDirectGlSink.beginSideRendering (draw or clear), keyed by
    //      FBO colour VkImage handle (incl. external-texture arm) +
    //      chainPairIdentityForImage (the blind seat K34/K35 missed).
    //   2. Lane 2 window begin for a pair (existing K32/K34 seat).
    //   3. Pair creation / recreation (ensureChainPair* when colorImage
    //      changes), with old and new handles.
    //   4. Every pair clear route (window-begin, deferred, and
    //      facet$gameClear arms), with the route named.
    //   5. Publish doors (existing K33 door line extended with pre-door
    //      last event tag/kind per image and per identity, plus seat-1
    //      side-draw counts).
    //   6. Lane 3 main-target draws sampling a chain-pair image at tex0.
    static final class K37DoorJoin {
        final long imgLastTag;
        final String imgLastKind;
        final long idLastTag;
        final String idLastKind;
        final long sideDraws;
        final long sideLastDrawTag;
        final long sideDrawsTotal;
        final long sideClearsTotal;

        K37DoorJoin(long imgLastTag, String imgLastKind, long idLastTag, String idLastKind,
                long sideDraws, long sideLastDrawTag, long sideDrawsTotal, long sideClearsTotal) {
            this.imgLastTag = imgLastTag;
            this.imgLastKind = imgLastKind;
            this.idLastTag = idLastTag;
            this.idLastKind = idLastKind;
            this.sideDraws = sideDraws;
            this.sideLastDrawTag = sideLastDrawTag;
            this.sideDrawsTotal = sideDrawsTotal;
            this.sideClearsTotal = sideClearsTotal;
        }
    }

    private static final int K37_EVENT_CAP = 256;
    private static final int K37_OTHER_SIDE_CAP = 32;
    private static final java.util.HashMap<Long, Long> k37LastTagByImage = new java.util.HashMap<>();
    private static final java.util.HashMap<Long, String> k37LastKindByImage = new java.util.HashMap<>();
    private static final java.util.HashMap<Long, Long> k37LastTagByIdentity = new java.util.HashMap<>();
    private static final java.util.HashMap<Long, String> k37LastKindByIdentity = new java.util.HashMap<>();
    // Per-image {drawCount, lastDrawTag, clearCount, lastClearTag} from seat 1 (beginSideRendering).
    private static final java.util.HashMap<Long, long[]> k37SideByImage = new java.util.HashMap<>();
    private static long k37SideDrawsTotal;
    private static long k37SideClearsTotal;
    private static long k37PairCreates;
    private static long k37MainSamples;
    private static int k37EventLines;
    private static int k37OtherSideLines;

    static synchronized void resetK37State() {
        k37LastTagByImage.clear();
        k37LastKindByImage.clear();
        k37LastTagByIdentity.clear();
        k37LastKindByIdentity.clear();
        k37SideByImage.clear();
        k37SideDrawsTotal = 0L;
        k37SideClearsTotal = 0L;
        k37PairCreates = 0L;
        k37MainSamples = 0L;
        k37EventLines = 0;
        k37OtherSideLines = 0;
    }

    /** Package-private test helper so contract tests exercise the real K37 state without a device. */
    static synchronized void resetK37ForTest() {
        resetK37State();
    }

    private static String k37HexOrNone(long identity) {
        return identity == Long.MIN_VALUE ? "none" : "0x" + Long.toHexString(identity);
    }

    private static void k37RecordKey(long image, long identity, long tag, String kind) {
        if (image != 0L) {
            k37LastTagByImage.put(image, tag);
            k37LastKindByImage.put(image, kind);
        }
        if (identity != Long.MIN_VALUE) {
            k37LastTagByIdentity.put(identity, tag);
            k37LastKindByIdentity.put(identity, kind);
        }
    }

    /** K37 seat 1: VulkanDirectGlSink.beginSideRendering (draw or clear), census interval only. */
    public static synchronized void noteK37SideBegin(long image, long chainIdentity,
            boolean external, boolean isClear, int extGlTexId) {
        if (!k32ShouldCensus() || image == 0L) return;
        applyK37SideBegin(image, chainIdentity, external, isClear, extGlTexId, true);
    }

    static synchronized long applyK37SideBegin(long image, long chainIdentity,
            boolean external, boolean isClear, int extGlTexId, boolean emitLog) {
        if (image == 0L) return -1L;
        long tag = ++k34NextTag;
        long[] stats = k37SideByImage.get(image);
        if (stats == null) {
            stats = new long[] { 0L, -1L, 0L, -1L };
            k37SideByImage.put(image, stats);
        }
        String kind;
        if (isClear) {
            k37SideClearsTotal++;
            stats[2]++;
            stats[3] = tag;
            kind = "side-clear";
        } else {
            k37SideDrawsTotal++;
            stats[0]++;
            stats[1] = tag;
            kind = "side-draw";
        }
        k37RecordKey(image, chainIdentity, tag, kind);
        if (emitLog) {
            boolean priority = chainIdentity != Long.MIN_VALUE || external;
            if (priority && k37EventLines < K37_EVENT_CAP) {
                k37EventLines++;
                System.out.println("[Facet] FACET_K37_EVENT tag=" + tag
                        + " seat=SIDE_BEGIN kind=" + kind
                        + " image=0x" + Long.toHexString(image)
                        + " chainId=" + k37HexOrNone(chainIdentity)
                        + " external=" + external
                        + " extGlId=" + extGlTexId);
            } else if (!priority && k37OtherSideLines < K37_OTHER_SIDE_CAP) {
                k37OtherSideLines++;
                System.out.println("[Facet] FACET_K37_EVENT tag=" + tag
                        + " seat=SIDE_BEGIN kind=" + kind
                        + " image=0x" + Long.toHexString(image)
                        + " chainId=none external=false extGlId=0");
            }
        }
        return tag;
    }

    /** K37 seat 2: Lane 2 window begin (called from applyK34WindowBegin with the already-assigned K34 tag). */
    static synchronized void applyK37WindowBegin(long image, long chainIdentity, long tag,
            long drawsStart, boolean emitLog) {
        if (image == 0L) return;
        k37RecordKey(image, chainIdentity, tag, "l2-win");
        if (emitLog && k37EventLines < K37_EVENT_CAP) {
            k37EventLines++;
            System.out.println("[Facet] FACET_K37_EVENT tag=" + tag
                    + " seat=L2_WIN image=0x" + Long.toHexString(image)
                    + " chainId=" + k37HexOrNone(chainIdentity)
                    + " drawsStart=" + drawsStart);
        }
    }

    /** K37 seat 3: pair creation / recreation when colorImage changes, census interval only. */
    public static synchronized void noteK37PairCreate(long identity, long oldImage, long newImage, String route) {
        if (!k32ShouldCensus()) return;
        applyK37PairCreate(identity, oldImage, newImage, route, true);
    }

    static synchronized long applyK37PairCreate(long identity, long oldImage, long newImage,
            String route, boolean emitLog) {
        long tag = ++k34NextTag;
        k37PairCreates++;
        String kind = oldImage == 0L ? "pair-create" : "pair-recreate";
        if (oldImage != 0L) {
            k37LastTagByImage.put(oldImage, tag);
            k37LastKindByImage.put(oldImage, kind + "-old");
        }
        k37RecordKey(newImage, identity, tag, kind);
        if (emitLog && k37EventLines < K37_EVENT_CAP) {
            k37EventLines++;
            System.out.println("[Facet] FACET_K37_EVENT tag=" + tag
                    + " seat=PAIR_CREATE route=" + (route == null ? "unknown" : route)
                    + " identity=" + k37HexOrNone(identity)
                    + " oldImage=0x" + Long.toHexString(oldImage)
                    + " newImage=0x" + Long.toHexString(newImage));
        }
        return tag;
    }

    /** K37 seat 4: every pair clear route with route name, census interval only. */
    public static synchronized void noteK37PairClear(long image, long identity, String route) {
        if (!k32ShouldCensus()) return;
        applyK37PairClear(image, identity, route, true);
    }

    static synchronized long applyK37PairClear(long image, long identity, String route, boolean emitLog) {
        long tag = ++k34NextTag;
        String safeRoute = route == null ? "unknown" : route;
        k37RecordKey(image, identity, tag, "clear:" + safeRoute);
        if (emitLog && k37EventLines < K37_EVENT_CAP) {
            k37EventLines++;
            System.out.println("[Facet] FACET_K37_EVENT tag=" + tag
                    + " seat=PAIR_CLEAR route=" + safeRoute
                    + " image=0x" + Long.toHexString(image)
                    + " identity=" + k37HexOrNone(identity));
        }
        return tag;
    }

    /** K37 seat 6: Lane 3 main-target draw whose sampler-0 image is a chain-pair image, census interval only. */
    public static synchronized void noteK37MainSample(long pairImage, long chainIdentity, long programHandle) {
        if (!k32ShouldCensus() || pairImage == 0L) return;
        applyK37MainSample(pairImage, chainIdentity, programHandle, true);
    }

    static synchronized long applyK37MainSample(long pairImage, long chainIdentity,
            long programHandle, boolean emitLog) {
        if (pairImage == 0L) return -1L;
        long tag = ++k34NextTag;
        k37MainSamples++;
        k37RecordKey(pairImage, chainIdentity, tag, "main-sample");
        if (emitLog && k37EventLines < K37_EVENT_CAP) {
            k37EventLines++;
            System.out.println("[Facet] FACET_K37_EVENT tag=" + tag
                    + " seat=MAIN_SAMPLE image=0x" + Long.toHexString(pairImage)
                    + " chainId=" + k37HexOrNone(chainIdentity)
                    + " prog=" + programHandle);
        }
        return tag;
    }

    /**
     * K37 seat 5: publish-door join returning the pre-door last event tag/kind
     * for {@code pairImage} and separately for {@code identity}, plus seat-1
     * side-draw stats, then recording this door under {@code doorTag}.
     */
    static synchronized K37DoorJoin applyK37DoorJoin(long pairImage, long identity,
            long doorTag, int guest, boolean emitLog) {
        Long imgTagObj = pairImage == 0L ? null : k37LastTagByImage.get(pairImage);
        String imgKind = pairImage == 0L ? null : k37LastKindByImage.get(pairImage);
        Long idTagObj = identity == Long.MIN_VALUE ? null : k37LastTagByIdentity.get(identity);
        String idKind = identity == Long.MIN_VALUE ? null : k37LastKindByIdentity.get(identity);
        long[] side = pairImage == 0L ? null : k37SideByImage.get(pairImage);
        K37DoorJoin join = new K37DoorJoin(
                imgTagObj == null ? -1L : imgTagObj.longValue(),
                imgKind,
                idTagObj == null ? -1L : idTagObj.longValue(),
                idKind,
                side == null ? -1L : side[0],
                side == null ? -1L : side[1],
                k37SideDrawsTotal,
                k37SideClearsTotal);
        k37RecordKey(pairImage, identity, doorTag, "door");
        if (emitLog && k37EventLines < K37_EVENT_CAP) {
            k37EventLines++;
            System.out.println("[Facet] FACET_K37_EVENT tag=" + doorTag
                    + " seat=DOOR guest=" + guest
                    + " image=0x" + Long.toHexString(pairImage)
                    + " identity=" + k37HexOrNone(identity));
        }
        return join;
    }

    // #1494 K35 (PREREG-K35): K34-C left two things unseparated. (a) The
    // K34 window ledger is fed by two seats - the Lane 2 recorder's own
    // non-borrow pass begin and the dynamic-rendering funnel's pair begin -
    // and no door line said whether either seat fired at all in the
    // interval, so a blind seat and a truly absent producing window read
    // the same. K35 counts window begins per seat (k35WinLane2 /
    // k35WinFunnel) and tags the sink's own FBO begin at the recorder seat
    // (k35SinkBegins / k35LastSinkTag, on the shared K34 order counter):
    // a sink begin for the pair image with no ledger window is the blind-
    // seat reading (K35-A); sink begins for other images with none for
    // the pair are the positive control that the seat itself works.
    // (b) The chain firing trigger: every VanillaPost chain outcome in
    // the interval is counted by kind (k35ChainExec / k35ChainRefU /
    // k35ChainRefC) with the newest refusal reason (k35ChainReason), so a
    // door line states whether the executor ran at all around the audit
    // frame and, when it refused, at which gate. Bands: chain executed
    // with sink begins for the pair but no window = K35-A; chain executed,
    // no sink begin for the pair = K35-B (the pair is not the chain's
    // target on this frame); chain never executed / refused with a named
    // gate = K35-C (the firing trigger seat is that gate); a recorded
    // producing window for the pair = K35-D (K34-C overturned).
    public static final int K35_SEAT_LANE2 = 1;
    public static final int K35_SEAT_FUNNEL = 2;
    private static long k35WinLane2;
    private static long k35WinFunnel;
    private static final java.util.HashMap<Long, long[]> k35SinkByImage =
            new java.util.HashMap<>();
    private static long k35ChainExec;
    private static long k35ChainRefU;
    private static long k35ChainRefC;
    private static String k35ChainReason;

    static synchronized void resetK35State() {
        k35WinLane2 = 0L;
        k35WinFunnel = 0L;
        k35SinkByImage.clear();
        k35ChainExec = 0L;
        k35ChainRefU = 0L;
        k35ChainRefC = 0L;
        k35ChainReason = null;
    }

    /** Package-private test helper so contract tests exercise the real K35 state without a device. */
    static synchronized void resetK35ForTest() {
        resetK35State();
    }

    /** K35 seat: one pair-ledger window begin, counted by the seat that fed it. */
    static synchronized void applyK35WindowSeat(int seat) {
        if (seat == K35_SEAT_LANE2) k35WinLane2++;
        else if (seat == K35_SEAT_FUNNEL) k35WinFunnel++;
    }

    /** K35 sink seat as the recorder's pass begin calls it: census interval only. */
    public static synchronized void noteK35SinkBegin(long image) {
        if (!k32ShouldCensus() || image == 0L) return;
        applyK35SinkBegin(image);
    }

    /** K35 seat: one sink FBO begin against an image, tagged on the shared K34 counter. */
    static synchronized void applyK35SinkBegin(long image) {
        if (image == 0L) return;
        long[] entry = k35SinkByImage.get(image);
        if (entry == null) {
            entry = new long[] { 0L, -1L };
            k35SinkByImage.put(image, entry);
        }
        entry[0]++;
        entry[1] = ++k34NextTag;
    }

    /** K35 chain seat: one VanillaPost chain outcome, counted by kind. */
    public static synchronized void noteK35ChainOutcome(int kind, String reason) {
        if (!k32ShouldCensus()) return;
        applyK35ChainOutcome(kind, reason);
    }

    /** K35 chain outcome kinds: 0 executed, 1 refused-unsupported, 2 refused-creation. */
    static synchronized void applyK35ChainOutcome(int kind, String reason) {
        if (kind == 0) k35ChainExec++;
        else if (kind == 1) k35ChainRefU++;
        else if (kind == 2) k35ChainRefC++;
        if (kind != 0) k35ChainReason = reason == null ? "unknown" : reason;
    }

    static synchronized String k35ChainReasonText() {
        return k35ChainReason;
    }

    /**
     * K35 door join for one pair image, as {winLane2, winFunnel,
     * sinkBegins, lastSinkTag, chainExec, chainRefU, chainRefC}.
     * Sink fields are -1 when the sink never began a pass on the image
     * in this interval.
     */
    static synchronized long[] applyK35DoorJoin(long image) {
        long[] sink = k35SinkByImage.get(image);
        return new long[] { k35WinLane2, k35WinFunnel,
                sink == null ? -1L : sink[0], sink == null ? -1L : sink[1],
                k35ChainExec, k35ChainRefU, k35ChainRefC };
    }

    // #1494 K34 (PREREG-K34): the K33-C observation stood - at both publish
    // doors of the audit frame the censused pair held only its clear - but
    // the K33 door's group counters watch the Lane 2 immediate-group queue,
    // which this pair's producer never enters: the chain is Category B
    // (non-vanilla-program), so its GL is Lane 3's ordinary work and the
    // producing draw reaches the pair through a Lane 3 pass window, not a
    // Lane 2 group. What remains open is the recording order inside the
    // Lane 3 replay among three events for the pair: the pair's own clear,
    // the window that stores into the pair image, and the publish door.
    // While the census is armed, each of the three takes the next value of
    // one shared order counter (k34NextTag), so a door line states the
    // relative order directly: k34DoorTag is this publication's own tag,
    // k34LastWindow* the newest window recorded against the pair image at
    // door time, and k34LastClearTag the tag of the clear the K33
    // pairClears count last counted. A producing window whose tag exceeds
    // a door's tag was recorded after that publish (band K34-A); one
    // already present with draws at door time was recorded before it
    // (K34-B's premise); no producing window on any door line of the frame
    // is K34-C. The window ledger is fed by the same pair-pass begin seat
    // as the K32 pair ledger (both dynamic-rendering funnels, Lane 3's
    // sink included) and closes in lockstep with it.
    private static final int K34_LEDGER_CAP = 64;
    private static final long[] k34Images = new long[K34_LEDGER_CAP];
    private static final int[] k34Seqs = new int[K34_LEDGER_CAP];
    private static final long[] k34Tags = new long[K34_LEDGER_CAP];
    private static final long[] k34DrawsStart = new long[K34_LEDGER_CAP];
    private static final long[] k34DrawsEnd = new long[K34_LEDGER_CAP];
    private static int k34LedgerHead;
    private static int k34LedgerCount;
    private static int k34NextWindowSeq;
    private static long k34NextTag;
    private static final java.util.HashMap<Long, Long> k34LastClearTagByImage =
            new java.util.HashMap<>();

    /** Pure: one K34 window's draw count, closed or still open at {@code now}. */
    static long k34WindowDraws(long drawsStart, long drawsEnd, long now) {
        long end = drawsEnd >= 0L ? drawsEnd : now;
        return Math.max(0L, end - drawsStart);
    }

    /** K34 seat: one window recorded against a pair image, tagged in recording order. */
    static synchronized void applyK34WindowBegin(long image, long drawsStart) {
        if (image == 0L) return;
        int slot = k34LedgerHead;
        k34Images[slot] = image;
        k34Seqs[slot] = k34NextWindowSeq++;
        k34Tags[slot] = ++k34NextTag;
        k34DrawsStart[slot] = drawsStart;
        k34DrawsEnd[slot] = -1L;
        k34LedgerHead = (slot + 1) % K34_LEDGER_CAP;
        if (k34LedgerCount < K34_LEDGER_CAP) {
            k34LedgerCount++;
        }
        applyK37WindowBegin(image, FrameCoordinator.facet$chainPairIdentityForImage(image),
                k34Tags[slot], drawsStart, k32ShouldCensus());
    }

    /** K34 seat: closes the still-open ledger windows, in lockstep with the K32 pair ledger. */
    static synchronized void applyK34CloseWindows(long drawsEnd) {
        for (int n = 0; n < k34LedgerCount; n++) {
            int slot = (k34LedgerHead - 1 - n + K34_LEDGER_CAP) % K34_LEDGER_CAP;
            if (k34DrawsEnd[slot] >= 0L) break;
            k34DrawsEnd[slot] = drawsEnd;
        }
    }

    /** K34 seat: one clear recorded against a pair image, tagged in recording order. */
    static synchronized void applyK34PairClear(long image) {
        if (image == 0L) return;
        k34LastClearTagByImage.put(image, ++k34NextTag);
    }

    /** K34 clear seat as the pair's own clear sites call it: audit interval only. */
    public static synchronized void noteK34PairClear(long image) {
        if (!k32ShouldCensus() || image == 0L) return;
        applyK34PairClear(image);
    }

    /**
     * K34 door join: this publication's own order tag, plus the pair
     * image's newest window (seq / tag / draws) and newest clear tag at
     * door time, as {doorTag, lastWindowSeq, lastWindowTag, lastWindowDraws,
     * lastClearTag}. Seq, tags and draws are -1 when no window was recorded
     * against the image in this interval; the clear tag is -1 likewise.
     */
    static synchronized long[] applyK34DoorJoin(long image, long now) {
        long doorTag = ++k34NextTag;
        int lastSeq = -1;
        long lastTag = -1L;
        long lastDraws = -1L;
        for (int n = 0; n < k34LedgerCount; n++) {
            int slot = (k34LedgerHead - 1 - n + K34_LEDGER_CAP) % K34_LEDGER_CAP;
            if (k34Images[slot] != image) continue;
            lastSeq = k34Seqs[slot];
            lastTag = k34Tags[slot];
            lastDraws = k34WindowDraws(k34DrawsStart[slot], k34DrawsEnd[slot], now);
            break;
        }
        Long clearTag = k34LastClearTagByImage.get(image);
        return new long[] { doorTag, lastSeq, lastTag, lastDraws,
                clearTag == null ? -1L : clearTag.longValue() };
    }

    /** Package-private test helper so contract tests exercise the real K34 state without a device. */
    static synchronized void resetK34ForTest() {
        k34LedgerHead = 0;
        k34LedgerCount = 0;
        k34NextWindowSeq = 0;
        k34NextTag = 0L;
        k34LastClearTagByImage.clear();
    }

    /**
     * Pure: the PREREG-K32 verdict band, applied mechanically.
     * K32-A when the 568-class entry is a Pair publication, full-black
     * at the door, whose producing window stored non-black content;
     * K32-B when that pair's content was already full-black at its
     * producing window and the door confirms full-black; K32-C when no
     * 568-class entry exists at the door or the republication seats yet
     * a K29-form slot or an M32-E arm still names a full-black third
     * handle; K32-D when the 568-class entry is a frame image published
     * under an alias name; K32-E when any required seat is missing
     * (instrument fault).
     */
    static String k32Band(boolean censusEmpty, boolean has568, boolean provKnown,
            String provClass, boolean doorFullBlack, int writerKind, boolean thirdNamed) {
        if (censusEmpty) return "K32-E";
        if (!has568) return thirdNamed ? "K32-C" : "K32-E";
        if (!provKnown || writerKind == K32_WRITER_NA) return "K32-E";
        if (K32_FRAME_OWNED.equals(provClass) || K32_FRAME_BORROWED.equals(provClass)) {
            return "K32-D";
        }
        if (!k32IsPairClass(provClass)) return "K32-E";
        if (writerKind == K32_WRITER_STORE_NONBLACK) {
            return doorFullBlack ? "K32-A" : "K32-E";
        }
        if (writerKind == K32_WRITER_ALREADY_BLACK) {
            return doorFullBlack ? "K32-B" : "K32-E";
        }
        return "K32-E";
    }

    /** Pure: the 568-class predicate - a censused handle equal to neither frame handle. */
    static boolean k32IsThirdHandle(long image, long borrowed, long owned) {
        return image != 0L && image != borrowed && image != owned;
    }

    /** M32 seat gate: the audit interval is open (joined batch noted, snapshot not yet taken). */
    public static synchronized boolean k32ShouldCensus() {
        return enabled() && k21JoinedIndexCount >= 0L && k32Readbacks < 512;
    }

    /** Whether the interval's M32-C snapshot still has to be taken by the caller. */
    public static synchronized boolean k32ProvSnapshotPending() {
        return enabled() && k21JoinedIndexCount >= 0L && !k32ProvSnapshotDone;
    }

    /** M32-C seat: one provenance registry entry (snapshot or census-time). */
    public static synchronized void noteK32Provenance(long handle, String route, long identity,
            int slot, int width, int height, int format, long serial) {
        if (!enabled() || handle == 0L) return;
        k32ProvByHandle.put(handle, k32ProvText(handle, route, identity, slot,
                width, height, format, serial));
        k32ProvClassByHandle.put(handle, route);
    }

    /** M32-C seat: marks the interval's live-pair snapshot complete. */
    public static synchronized void noteK32ProvSnapshotDone() {
        k32ProvSnapshotDone = true;
    }

    /** M32-A/B seat: one census entry with its true-layout readback. */
    public static synchronized void noteK32Census(int guest, long image, long view,
            int width, int height, String route, long identity, int slot,
            int assumedLayout, int trueLayout, boolean earlyReturn, int[] pixels,
            boolean clearedTransparentBlack) {
        if (!enabled()) return;
        k32Readbacks++;
        int idx;
        if (k32CensusCount < K32_CENSUS_CAP) {
            idx = k32CensusCount++;
        } else {
            idx = K32_CENSUS_CAP - 1;
            k32CensusOverflow = true;
        }
        k32Guests[idx] = guest;
        k32Images[idx] = image;
        k32Views[idx] = view;
        k32Widths[idx] = width;
        k32Heights[idx] = height;
        k32Routes[idx] = route;
        k32Identities[idx] = identity;
        k32Slots[idx] = slot;
        k32AssumedLayouts[idx] = assumedLayout;
        k32TrueLayouts[idx] = trueLayout;
        k32EarlyReturns[idx] = earlyReturn;
        k32Blacks[idx] = pixels == null || pixels.length == 0 ? -1L : k17CountBlackPixels(pixels);
        k32Totals[idx] = pixels == null ? 0L : pixels.length;
        k32ClearedFlags[idx] = clearedTransparentBlack;
        if (!k32ProvByHandle.containsKey(image)) {
            noteK32Provenance(image, route, identity, slot, width, height, -1, -1L);
        }
    }

    /** Combined draw counter (Lane 1/2/pack + Lane 3) for the K32 Pair writer ledger. */
    public static long k32TotalDraws() {
        return DrawCounters.recordedDraws() + BackendCallCounters.lane3Draws();
    }

    /** #1494 K32 B1: records a non-borrow Pair color-attachment pass begin into the Pair ledger. */
    public static synchronized void noteK32PairPassBegin(long image, int loadOp, long drawsStart) {
        noteK32PairPassBegin(image, loadOp, drawsStart, 0);
    }

    /** #1494 K35: the same begin, naming the seat that fed it (K35_SEAT_*). */
    public static synchronized void noteK32PairPassBegin(long image, int loadOp, long drawsStart, int k35Seat) {
        if (!enabled() || image == 0L) return;
        applyK32PairPassBegin(image, loadOp, drawsStart);
        if (k32ShouldCensus()) applyK35WindowSeat(k35Seat);
    }

    static synchronized void applyK32PairPassBegin(long image, int loadOp, long drawsStart) {
        if (image == 0L) return;
        int slot = k32PairLedgerHead;
        k32PairImages[slot] = image;
        k32PairLoadOps[slot] = loadOp;
        k32PairDrawsStart[slot] = drawsStart;
        k32PairDrawsEnd[slot] = -1L;
        k32PairLedgerHead = (slot + 1) % K32_PAIR_LEDGER_CAP;
        if (k32PairLedgerCount < K32_PAIR_LEDGER_CAP) {
            k32PairLedgerCount++;
        }
        // #1494 K34: the same window, order-tagged, while the census is armed.
        if (k32ShouldCensus()) {
            applyK34WindowBegin(image, drawsStart);
        }
    }

    static synchronized void closeOpenK32PairPass(long drawsEnd) {
        for (int n = 0; n < k32PairLedgerCount; n++) {
            int slot = (k32PairLedgerHead - 1 - n + K32_PAIR_LEDGER_CAP) % K32_PAIR_LEDGER_CAP;
            if (k32PairDrawsEnd[slot] >= 0L) break;
            k32PairDrawsEnd[slot] = drawsEnd;
        }
        // #1494 K34: the tagged ledger closes in lockstep with the pair ledger.
        applyK34CloseWindows(drawsEnd);
    }

    /** #1494 K32 B2: returns {guest, image, width, height, trueLayout} for post-submit readback, or null. */
    public static synchronized long[] k32PostSubmitTargetForReadback() {
        if (!enabled() || k32PostSubmitImage == 0L) return null;
        return consumeK32PostSubmitTarget();
    }

    static synchronized long[] consumeK32PostSubmitTarget() {
        if (k32PostSubmitImage == 0L) return null;
        long[] target = new long[] {
                k32PostSubmitGuest, k32PostSubmitImage,
                k32PostSubmitWidth, k32PostSubmitHeight, k32PostSubmitLayout
        };
        k32PostSubmitImage = 0L;
        return target;
    }

    /** Pure: text form of the B2 post-submit readback of the K32 target handle. */
    static String k32PostSubmitRbText(int guest, long image, int[] pixels) {
        return k29EntryText(guest, image, pixels);
    }

    /** #1494 K32 B2: records the post-submit readback at the k17 safe point. */
    public static synchronized void noteK32PostSubmitReadback(int guest, long image, int[] pixels) {
        if (!enabled() || image == 0L) return;
        applyK32PostSubmitReadback(guest, image, pixels);
    }

    static synchronized void applyK32PostSubmitReadback(int guest, long image, int[] pixels) {
        if (image == 0L) return;
        auditK32PostSubmitRbText = k32PostSubmitRbText(guest, image, pixels);
    }

    /** #1494 K32 B3: whether census entry {@code idx} is a Pair (consulting provenance for republish routes). */
    private static boolean k32IsPairEntry(int idx) {
        String provClass = k32ProvClassByHandle.get(k32Images[idx]);
        return k32IsPairClass(provClass != null ? provClass : k32Routes[idx]);
    }

    /** The M32-D writer text for census entry {@code idx}, joined from the K32 Pair ledger. */
    static synchronized String k32WriterFor(int idx) {
        if (!k32IsPairEntry(idx)) return "NA";
        long image = k32Images[idx];
        long now = k32TotalDraws();
        for (int n = 0; n < k32PairLedgerCount; n++) {
            int slot = (k32PairLedgerHead - 1 - n + K32_PAIR_LEDGER_CAP) % K32_PAIR_LEDGER_CAP;
            if (k32PairImages[slot] != image) continue;
            long end = k32PairDrawsEnd[slot] >= 0L ? k32PairDrawsEnd[slot] : now;
            long draws = Math.max(0L, end - k32PairDrawsStart[slot]);
            return k32WriterText(true, k32PairLoadOps[slot], draws, k32ClearedFlags[idx], true);
        }
        return k32WriterText(false, LOADOP_LOAD, 0L, k32ClearedFlags[idx], true);
    }

    static synchronized int k32WriterKindFor(int idx) {
        if (!k32IsPairEntry(idx)) return K32_WRITER_NA;
        long image = k32Images[idx];
        long now = k32TotalDraws();
        for (int n = 0; n < k32PairLedgerCount; n++) {
            int slot = (k32PairLedgerHead - 1 - n + K32_PAIR_LEDGER_CAP) % K32_PAIR_LEDGER_CAP;
            if (k32PairImages[slot] != image) continue;
            long end = k32PairDrawsEnd[slot] >= 0L ? k32PairDrawsEnd[slot] : now;
            long draws = Math.max(0L, end - k32PairDrawsStart[slot]);
            return k32WriterKind(true, k32PairLoadOps[slot], draws, k32ClearedFlags[idx], true);
        }
        return k32WriterKind(false, LOADOP_LOAD, 0L, k32ClearedFlags[idx], true);
    }

    /** Package-private test helpers so contract tests exercise the real K32 state without a device. */
    static synchronized void resetK32ForTest() {
        k32CensusCount = 0;
        k32CensusOverflow = false;
        k32PairLedgerHead = 0;
        k32PairLedgerCount = 0;
        k32ProvByHandle.clear();
        k32ProvClassByHandle.clear();
        k32ProvSnapshotDone = false;
        k32PostSubmitGuest = 0;
        k32PostSubmitImage = 0L;
        k32PostSubmitWidth = 0;
        k32PostSubmitHeight = 0;
        k32PostSubmitLayout = 0;
        auditK32PostSubmitRbText = "NA";
        auditK32Text = "k32Census=none k32Prov=none k32Join=none k32Band=K32-E";
    }

    static synchronized void applyK32ProvForTest(long handle, String route, long identity,
            int slot, int width, int height, int format, long serial) {
        k32ProvByHandle.put(handle, k32ProvText(handle, route, identity, slot,
                width, height, format, serial));
        k32ProvClassByHandle.put(handle, route);
    }

    static synchronized void applyK32CensusForTest(int guest, long image, long view,
            int width, int height, String route, long identity, int slot,
            int assumedLayout, int trueLayout, boolean earlyReturn, int[] pixels,
            boolean clearedTransparentBlack) {
        int idx = k32CensusCount < K32_CENSUS_CAP ? k32CensusCount++ : K32_CENSUS_CAP - 1;
        k32Guests[idx] = guest;
        k32Images[idx] = image;
        k32Views[idx] = view;
        k32Widths[idx] = width;
        k32Heights[idx] = height;
        k32Routes[idx] = route;
        k32Identities[idx] = identity;
        k32Slots[idx] = slot;
        k32AssumedLayouts[idx] = assumedLayout;
        k32TrueLayouts[idx] = trueLayout;
        k32EarlyReturns[idx] = earlyReturn;
        k32Blacks[idx] = pixels == null || pixels.length == 0 ? -1L : k17CountBlackPixels(pixels);
        k32Totals[idx] = pixels == null ? 0L : pixels.length;
        k32ClearedFlags[idx] = clearedTransparentBlack;
        if (!k32ProvByHandle.containsKey(image)) {
            applyK32ProvForTest(image, route, identity, slot, width, height, -1, -1L);
        }
    }

    static synchronized String computeK32TextForTest(long floor, long now) {
        return computeK32Text(floor, now);
    }

    /** Pure: the M32-E join text - arm tex0 handles matched against census handles. */
    static String k32JoinText(long[] censusImages, int[] censusGuests,
            long[] armTex0s, int armCount) {
        StringBuilder out = new StringBuilder();
        for (int a = 0; a < armCount; a++) {
            if (armTex0s[a] == 0L) continue;
            int match = -1;
            for (int c = 0; c < censusImages.length; c++) {
                if (censusImages[c] == armTex0s[a]) { match = c; break; }
            }
            if (out.length() > 0) out.append(',');
            out.append("0x").append(Long.toHexString(armTex0s[a])).append(':')
                    .append(match >= 0 ? "guest=" + censusGuests[match] : "no-census");
        }
        return out.length() == 0 ? "none" : out.toString();
    }

    private static String computeK32Text(long floor, long now) {
        auditK32PostSubmitRbText = "NA";
        k32PostSubmitImage = 0L;
        if (k32CensusCount <= 0) {
            auditK32Text = "k32Census=none k32Prov=" + k32ProvTextAll()
                    + " k32Join=none k32Band=K32-E";
            return auditK32Text;
        }
        // The audit frame's borrowed / owned handles, from the M31 seats
        // when they fired and from the live borrow record otherwise.
        long borrowed = currentBorrowImage;
        long owned = 0L;
        // The owned handle rides in the M31-B seat text ("0:0x<handle>:...").
        if (k31OwnedText != null && k31OwnedText.startsWith("0:0x")) {
            int end = k31OwnedText.indexOf(':', 2);
            if (end > 4) {
                try {
                    owned = Long.parseLong(k31OwnedText.substring(4, end), 16);
                } catch (NumberFormatException ignored) {
                    owned = 0L;
                }
            }
        }
        StringBuilder census = new StringBuilder();
        for (int i = 0; i < k32CensusCount; i++) {
            if (i > 0) census.append(',');
            census.append(k32EntryText(k32Guests[i], k32Images[i], k32Views[i],
                    k32Widths[i], k32Heights[i], k32Routes[i], k32Identities[i], k32Slots[i],
                    k32AssumedLayouts[i], k32TrueLayouts[i], k32EarlyReturns[i],
                    k32Blacks[i], k32Totals[i], k32WriterFor(i)));
        }
        if (k32CensusOverflow) census.append(",+overflow");
        // M32-E: the K25 arm ring's tex0 handles over the post-content span.
        int n = k24ArmSize;
        long[] armTex0s = new long[n];
        for (int i = 0; i < n; i++) {
            int s = (k24ArmHead + K24_ARM_RING_CAP - n + i) % K24_ARM_RING_CAP;
            armTex0s[i] = k24ArmOrdinals[s] > floor && k24ArmOrdinals[s] <= now
                    ? k25ArmTex0[s] : 0L;
        }
        long[] censusImages = new long[k32CensusCount];
        int[] censusGuests = new int[k32CensusCount];
        System.arraycopy(k32Images, 0, censusImages, 0, k32CensusCount);
        System.arraycopy(k32Guests, 0, censusGuests, 0, k32CensusCount);
        String join = k32JoinText(censusImages, censusGuests, armTex0s, n);
        // The 568-class entry: an arm-sampled third handle (M32-E) that the
        // census also witnessed, per PREREG-K32 section 3.
        int s568 = -1;
        for (int a = 0; a < n; a++) {
            if (armTex0s[a] == 0L || !k32IsThirdHandle(armTex0s[a], borrowed, owned)) continue;
            for (int c = 0; c < k32CensusCount; c++) {
                if (k32Images[c] == armTex0s[a]) { s568 = c; break; }
            }
            if (s568 >= 0) break;
        }
        boolean thirdNamed = !"NA".equals(k29PrePublishText) || s568 >= 0;
        String band;
        if (s568 < 0) {
            band = k32Band(false, false, false, K32_UNKNOWN, false, K32_WRITER_NA, thirdNamed);
        } else {
            String provClass = k32ProvClassByHandle.get(k32Images[s568]);
            boolean fullBlack = k32Totals[s568] > 0L && k32Blacks[s568] == k32Totals[s568];
            band = k32Band(false, true, provClass != null,
                    provClass == null ? k32Routes[s568] : provClass,
                    fullBlack, k32WriterKindFor(s568), thirdNamed);
        }
        // #1494 K32 B2: latch the target handle for post-submit re-readback in
        // the k17 window (prefer the 568-class entry; otherwise the latest
        // censused third handle).
        int postTarget = s568;
        if (postTarget < 0) {
            for (int c = k32CensusCount - 1; c >= 0; c--) {
                if (k32IsThirdHandle(k32Images[c], borrowed, owned)) {
                    postTarget = c;
                    break;
                }
            }
        }
        if (postTarget >= 0) {
            k32PostSubmitGuest = k32Guests[postTarget];
            k32PostSubmitImage = k32Images[postTarget];
            k32PostSubmitWidth = k32Widths[postTarget];
            k32PostSubmitHeight = k32Heights[postTarget];
            k32PostSubmitLayout = k32TrueLayouts[postTarget];
        }
        auditK32Text = "k32Census=" + census + " k32Prov=" + k32ProvTextAll()
                + " k32Join=" + join + " k32Band=" + band;
        return auditK32Text;
    }

    private static String k32ProvTextAll() {
        if (k32ProvByHandle.isEmpty()) return "none";
        StringBuilder out = new StringBuilder();
        for (java.util.Map.Entry<Long, String> e : k32ProvByHandle.entrySet()) {
            if (out.length() > 0) out.append(',');
            out.append(e.getValue());
        }
        return out.toString();
    }


    /** Pure: names a VkAttachmentLoadOp value. */
    static String loadOpName(int vkLoadOp) {
        switch (vkLoadOp) {
            case LOADOP_CLEAR: return "CLEAR";
            case LOADOP_LOAD: return "LOAD";
            case LOADOP_DONT_CARE: return "DONT_CARE";
            default: return "UNKNOWN(" + vkLoadOp + ")";
        }
    }

    /** Pure: the PREREG K13 verdict band for the interval's last borrow window. */
    static String k13Band(boolean anyWindow, int lastLoadOp, long lastDraws) {
        if (!anyWindow) return "NO_WINDOWS";
        if (lastLoadOp == LOADOP_CLEAR && lastDraws <= 1L) return "LAST_CLEAR_EMPTY";
        if (lastLoadOp == LOADOP_LOAD && lastDraws > 1L) return "LAST_LOAD_CONTENT";
        return "INDETERMINATE";
    }

    /** Pure: names a VkImageLayout value (K14 initialLayout field). */
    static String layoutName(int vkLayout) {
        switch (vkLayout) {
            case -1: return "NOT_RECORDED";
            case 0: return "UNDEFINED";
            case 1: return "GENERAL";
            case 2: return "COLOR_ATTACHMENT_OPTIMAL";
            case 3: return "DEPTH_STENCIL_ATTACHMENT_OPTIMAL";
            case 4: return "DEPTH_STENCIL_READ_ONLY_OPTIMAL";
            case 5: return "SHADER_READ_ONLY_OPTIMAL";
            case 6: return "TRANSFER_SRC_OPTIMAL";
            case 7: return "TRANSFER_DST_OPTIMAL";
            case 8: return "PREINITIALIZED";
            case 1000001002: return "PRESENT_SRC_KHR";
            default: return "UNKNOWN(" + vkLayout + ")";
        }
    }

    /** Pure: names a VkAttachmentStoreOp value (K14 storeOp field). */
    static String storeOpName(int vkStoreOp) {
        switch (vkStoreOp) {
            case -1: return "NOT_RECORDED";
            case 0: return "STORE";
            case 1: return "DONT_CARE";
            case 1000161000: return "NONE";
            default: return "UNKNOWN(" + vkStoreOp + ")";
        }
    }

    /**
     * Pure: one ledger entry's text form (sequence, seat, loadOp, draws, then
     * the K14 fields initialLayout and storeOp appended after the K13 prefix).
     */
    static String k13EntryText(int seq, int seat, int loadOp, long draws,
            int initialLayout, int storeOp) {
        return seq + ":" + seatName(seat) + ":" + loadOpName(loadOp) + ":" + draws
                + ":" + layoutName(initialLayout) + ":" + storeOpName(storeOp);
    }

    /** Pure: a K16 window image handle's text form (0 = not recorded). */
    static String k16ImageText(long image) {
        return "0x" + Long.toHexString(image);
    }

    /**
     * Pure: the K16 entry form — the K14 entry text with the window's target
     * image handle appended after the K14 fields.
     */
    static String k13EntryText(int seq, int seat, int loadOp, long draws,
            int initialLayout, int storeOp, long image) {
        return k13EntryText(seq, seat, loadOp, draws, initialLayout, storeOp)
                + ":" + k16ImageText(image);
    }

    /** Pure: whether a recorded window image is the presented image (K16). */
    static boolean k16WindowOnPresented(long image, long presented) {
        return image != 0L && presented != 0L && image == presented;
    }

    /** Pure: whether a recorded window image is a different image than the presented one (K16). */
    static boolean k16WindowOffPresented(long image, long presented) {
        return image != 0L && image != presented;
    }

    /**
     * K13a: a borrow pass begin with the rendering info's real colour loadOp.
     * Delegates to the boolean form (CLEAR == clearTarget) and appends the
     * window to the interval ledger.
     */
    public static synchronized void noteBorrowPassBeginLoadOp(int vkLoadOp, int seat, long cbHandle) {
        noteBorrowPassBeginLoadOp(vkLoadOp, seat, cbHandle, -1, -1);
    }

    /**
     * K14: as {@link #noteBorrowPassBeginLoadOp(int, int, long)}, with the
     * attachment's initialLayout (the rendering info's imageLayout) and
     * storeOp recorded alongside the loadOp in the same ledger window.
     */
    public static synchronized void noteBorrowPassBeginLoadOp(int vkLoadOp, int seat, long cbHandle,
            int initialLayout, int storeOp) {
        noteBorrowPassBeginLoadOp(vkLoadOp, seat, cbHandle, initialLayout, storeOp, 0L);
    }

    /**
     * K16: as {@link #noteBorrowPassBeginLoadOp(int, int, long, int, int)},
     * with the window's target image handle (the colour attachment's image at
     * window begin) recorded alongside in the same ledger window.
     */
    public static synchronized void noteBorrowPassBeginLoadOp(int vkLoadOp, int seat, long cbHandle,
            int initialLayout, int storeOp, long image) {
        noteBorrowPassBeginLoadOp(vkLoadOp, seat, cbHandle, initialLayout, storeOp, image, -1, -1.0f);
    }

    /**
     * K23: as {@link #noteBorrowPassBeginLoadOp(int, int, long, int, int, long)},
     * with the window's depth attachment declaration (its VkAttachmentLoadOp
     * and the clear depth the begin would use, -1 / -1.0 when the window has
     * no depth attachment) recorded in the same ledger window, and the Lane 3
     * (DirectGL) draw total sampled at the begin, so the audit can attribute
     * the writers the recorded-draw census cannot see (Lane 3 is not in
     * {@code DrawCounters.recordedDraws}) to individual windows.
     */
    public static synchronized void noteBorrowPassBeginLoadOp(int vkLoadOp, int seat, long cbHandle,
            int initialLayout, int storeOp, long image, int depthLoadOp, float clearDepth) {
        noteBorrowPassBegin(vkLoadOp == LOADOP_CLEAR, seat, cbHandle);
        if (enabled()) noteK20BracketBegin(cbHandle);
        if (!enabled()) return;
        // K17b: a LOAD_OP_CLEAR window opening on the presented image after
        // content was recorded on it in this interval discards that content.
        if (vkLoadOp == LOADOP_CLEAR && image != 0L && image == currentBorrowImage
                && k17AnyContentOnPresented(k17LedgerDraws(), k16Images, k13LedgerCount,
                        currentBorrowImage)) {
            k17PostContentClears++;
        }
        int idx;
        if (k13LedgerCount < K13_LEDGER_CAP) {
            idx = k13LedgerCount++;
        } else {
            // Ring: shift out the oldest entry; only the last 8 are kept.
            System.arraycopy(k13Seqs, 1, k13Seqs, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k13Seats, 1, k13Seats, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k13LoadOps, 1, k13LoadOps, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k14InitialLayouts, 1, k14InitialLayouts, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k14StoreOps, 1, k14StoreOps, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k16Images, 1, k16Images, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k17CbHandles, 1, k17CbHandles, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k18ViewportAreas, 1, k18ViewportAreas, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k18ScissorAreas, 1, k18ScissorAreas, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k13Snapshots, 1, k13Snapshots, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k23DepthLoadOps, 1, k23DepthLoadOps, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k23DepthClearMillis, 1, k23DepthClearMillis, 0, K13_LEDGER_CAP - 1);
            System.arraycopy(k23Lane3Snapshots, 1, k23Lane3Snapshots, 0, K13_LEDGER_CAP - 1);
            idx = K13_LEDGER_CAP - 1;
            k13LedgerOverflow = true;
        }
        k13Seqs[idx] = k13NextSeq++;
        k13Seats[idx] = seat >= 0 && seat < SEAT_COUNT ? seat : SEAT_OTHER;
        k13LoadOps[idx] = vkLoadOp;
        k14InitialLayouts[idx] = initialLayout;
        k14StoreOps[idx] = storeOp;
        k16Images[idx] = image;
        k17CbHandles[idx] = cbHandle;
        k18ViewportAreas[idx] = 0L;
        k18ScissorAreas[idx] = 0L;
        k13Snapshots[idx] = DrawCounters.recordedDraws();
        k23DepthLoadOps[idx] = depthLoadOp;
        k23DepthClearMillis[idx] = clearDepth < 0.0f ? -1 : Math.round(clearDepth * 1000.0f);
        k23Lane3Snapshots[idx] = BackendCallCounters.lane3Draws();
        closeOpenK32PairPass(k32TotalDraws());
    }

    private static String computeK13Text() {
        if (k13LedgerCount <= 0) {
            return "k13Windows=none k13LastLoadOp=NONE k13LastDraws=0"
                    + " k13Band=" + k13Band(false, LOADOP_LOAD, 0L)
                    + " k13LedgerOverflow=" + k13LedgerOverflow
                    + " k14BorrowPassClearOnly=" + borrowPassClearOnly
                    + " k16WindowsOnPresented=0 k16WindowsOffPresented=0"
                    + " k16ContentWindowsOffPresented=0";
        }
        StringBuilder windows = new StringBuilder();
        long now = DrawCounters.recordedDraws();
        long lastDraws = 0L;
        // K16: split the interval's windows by target image identity against
        // the image this present presents (the live borrow at present time).
        // A content window is one with at least one recorded draw behind it.
        long presented = currentBorrowImage;
        int k16On = 0;
        int k16Off = 0;
        int k16ContentOff = 0;
        for (int i = 0; i < k13LedgerCount; i++) {
            long end = i + 1 < k13LedgerCount ? k13Snapshots[i + 1] : now;
            long draws = Math.max(0L, end - k13Snapshots[i]);
            if (i == k13LedgerCount - 1) lastDraws = draws;
            if (k16WindowOnPresented(k16Images[i], presented)) k16On++;
            if (k16WindowOffPresented(k16Images[i], presented)) {
                k16Off++;
                if (draws >= 1L) k16ContentOff++;
            }
            if (i > 0) windows.append(',');
            windows.append(k13EntryText(k13Seqs[i], k13Seats[i], k13LoadOps[i], draws,
                    k14InitialLayouts[i], k14StoreOps[i], k16Images[i]));
        }
        int lastLoadOp = k13LoadOps[k13LedgerCount - 1];
        return "k13Windows=" + windows
                + " k13LastLoadOp=" + loadOpName(lastLoadOp)
                + " k13LastDraws=" + lastDraws
                + " k13Band=" + k13Band(true, lastLoadOp, lastDraws)
                + " k13LedgerOverflow=" + k13LedgerOverflow
                // K14: the interval-total CLEAR-begin count rides on the same
                // text the BLACK_AUDIT line appends (via the audit snapshot),
                // so the revised LAST_LOAD_EMPTY band can be read off the
                // BLACK_AUDIT line itself, not only the INSTR line.
                + " k14BorrowPassClearOnly=" + borrowPassClearOnly
                // K16: the on/off-presented split rides on the same text, so
                // the PREREG K16 bands A/B read off the BLACK_AUDIT line.
                + " k16WindowsOnPresented=" + k16On
                + " k16WindowsOffPresented=" + k16Off
                + " k16ContentWindowsOffPresented=" + k16ContentOff;
    }

    /** K7-K9: the audit snapshot a BLACK_AUDIT line appends (via foldSummary). */
    public static synchronized String k789Summary() {
        return auditK7Text + " " + auditK8Text + " " + auditK9Text + " " + auditK10Text
                + " " + auditK11Text + " " + auditK12Text + " " + auditK13Text
                + " " + auditK17Text + " " + auditK18Text + " " + auditK19Text
                + " " + auditK20Text + " " + auditK21Text + " " + auditK23Text
                + " " + auditK24Text + " k32PostSubmitRb=" + auditK32PostSubmitRbText;
    }

    /** Pure: whether a folded entry's recording generation is the presented frame's (K4 verdict). */
    static boolean generationMatch(long entryRecordingFrameId, long presentRecordingFrameId) {
        return entryRecordingFrameId >= 0L && presentRecordingFrameId >= 0L
                && entryRecordingFrameId == presentRecordingFrameId;
    }

    /**
     * Pure: whether every distinct begin generation in the interval is the presented
     * borrow's generation (K5 verdict). An empty or overflowed set cannot acquit.
     */
    static boolean beginsAllInGeneration(long[] distinctSerials, int distinctCount,
            boolean overflow, long presentSerial) {
        if (overflow || distinctCount <= 0 || presentSerial <= 0L) return false;
        for (int i = 0; i < distinctCount; i++) {
            if (distinctSerials[i] != presentSerial) return false;
        }
        return true;
    }

    private static String beginGenerationsText() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < beginAcquireSerialCount; i++) {
            if (i > 0) out.append(',');
            out.append(beginAcquireSerials[i]);
        }
        if (beginAcquireSerialOverflow) out.append(",+");
        return out.toString();
    }

    /**
     * K5: records that a new present borrow became live, minting its acquire serial.
     * Called only at the seats where {@code GllessFrameTarget} installs the borrow
     * (a speculative pre-acquire is not a borrow until it is installed).
     */
    public static synchronized void noteBorrowAcquired(long image) {
        noteBorrowAcquired(image, 0L);
    }

    /** K11: as {@link #noteBorrowAcquired(long)}, also naming the borrowed image's view. */
    public static synchronized void noteBorrowAcquired(long image, long view) {
        if (!enabled()) return;
        currentBorrowAcquireSerial = ++borrowAcquireSequence;
        currentBorrowImage = image;
        currentBorrowView = view;
    }

    /** K4/K6: the audit context a BLACK_AUDIT line appends, sampled at audit time. */
    public static synchronized void noteAuditContext(int pendingCount, long lastSubmittedBatchSerial) {
        if (!enabled()) return;
        auditPendingCount = pendingCount;
        auditLastSubmittedBatchSerial = lastSubmittedBatchSerial;
    }

    /** Sets the seat hint for the acquire/begin recorded immediately after; returns the previous hint. */
    public static synchronized int pushDeclareSeatHint(int seat) {
        int previous = declareSeatHint;
        declareSeatHint = seat >= 0 && seat < SEAT_COUNT ? seat : SEAT_OTHER;
        return previous;
    }

    /** Restores a hint saved by {@link #pushDeclareSeatHint(int)}. */
    public static synchronized void popDeclareSeatHint(int previous) {
        declareSeatHint = previous;
    }

    /** The current declare/begin seat hint (read by the shared begin funnel). */
    public static synchronized int declareSeatHint() {
        return declareSeatHint;
    }

    /**
     * K3: records how the present's folded-signal attempt ended, for the BLACK_AUDIT line.
     * When folded, the fold slot was already recorded by {@link #logFoldedSignal} for this
     * present; this call only joins it with the presented frame's slot.
     */
    public static synchronized void noteFoldOutcome(boolean folded, int presentSlot) {
        noteFoldOutcome(folded, presentSlot, -1L);
    }

    /** K4: as {@link #noteFoldOutcome(boolean, int)}, with the presented frame's recording generation. */
    public static synchronized void noteFoldOutcome(boolean folded, int presentSlot,
            long presentRecordingFrameId) {
        if (!enabled()) return;
        lastFolded = folded;
        if (!folded) {
            lastFoldSlot = -1;
            lastFoldBatchSerial = 0L;
            lastFoldEntryRecordingFrameId = -1L;
            lastFoldHasDeferredBatch = false;
        }
        lastFoldPresentSlot = presentSlot;
        lastFoldPresentRecordingFrameId = presentRecordingFrameId;
    }

    /** K3+K4+K6: the fold summary a BLACK_AUDIT line appends (pure text form of the last outcome). */
    public static synchronized String foldSummary() {
        return "folded=" + lastFolded + " foldSlot=" + lastFoldSlot
                + " presentSlot=" + lastFoldPresentSlot
                + " slotsMatch=" + slotsMatch(lastFoldSlot, lastFoldPresentSlot)
                + " foldBatchSerial=" + lastFoldBatchSerial
                + " foldEntryFrame=" + lastFoldEntryRecordingFrameId
                + " presentFrame=" + lastFoldPresentRecordingFrameId
                + " generationsMatch=" + generationMatch(
                        lastFoldEntryRecordingFrameId, lastFoldPresentRecordingFrameId)
                + " foldHasDeferredBatch=" + lastFoldHasDeferredBatch
                + " auditPending=" + auditPendingCount
                + " lastSubmittedBatchSerial=" + auditLastSubmittedBatchSerial
                + " " + k789Summary();
    }

    private static String seatCounts(int[] counts) {
        StringBuilder out = new StringBuilder();
        for (int seat = 0; seat < SEAT_COUNT; seat++) {
            if (seat > 0) out.append(',');
            out.append(seatName(seat)).append('=').append(counts[seat]);
        }
        return out.toString();
    }

    /** Pure: names the pending-batch entry a folded present signal was attached to. */
    static String entryKind(boolean frameSlot, boolean externalBuffer, boolean deferredBatch) {
        if (frameSlot) return "FRAME_SLOT";
        if (externalBuffer) return "EXTERNAL";
        if (deferredBatch) return "DEFERRED_BATCH";
        return "PLAIN";
    }

    /** Pure: the colour a window pass writes when it clears (fixed by the begin-info seat). */
    static String clearColorText(boolean clearTarget) {
        return clearTarget ? "(0,0,0,0)" : "none(load)";
    }

    /** Records an attach declaration on a live borrow: the gate's borrowedWritten fact. */
    public static synchronized void noteAttachDeclare(boolean clearPending) {
        noteAttachDeclare(clearPending, declareSeatHint);
    }

    /** K2: as {@link #noteAttachDeclare(boolean)}, naming the seat that declared. */
    public static synchronized void noteAttachDeclare(boolean clearPending, int seat) {
        if (!enabled()) return;
        int seatCode = seat >= 0 && seat < SEAT_COUNT ? seat : SEAT_OTHER;
        attachDeclares++;
        attachDeclaresBySeat[seatCode]++;
        lastDeclareSeat = seatCode;
        lastAttachClearPending = clearPending;
    }

    /** Records a real window pass begin whose colour attachment is the borrowed image. */
    public static synchronized void noteBorrowPassBegin(boolean clearTarget) {
        noteBorrowPassBegin(clearTarget, SEAT_LANE2);
    }

    /** K2: as {@link #noteBorrowPassBegin(boolean)}, naming the seat that began (Lane 1 / pack funnel). */
    public static synchronized void noteBorrowPassBegin(boolean clearTarget, int seat) {
        noteBorrowPassBegin(clearTarget, seat, 0L);
    }

    /** K7/K9: as {@link #noteBorrowPassBegin(boolean, int)}, with the CB the begin was recorded into. */
    public static synchronized void noteBorrowPassBegin(boolean clearTarget, int seat, long cbHandle) {
        if (!enabled()) return;
        // K7: remember this begin's CB (distinct handles only, bounded).
        if (cbHandle != 0L) {
            boolean seen = false;
            for (int i = 0; i < beginCbCount; i++) if (beginCbHandles[i] == cbHandle) seen = true;
            if (!seen) {
                if (beginCbCount < BEGIN_CB_CAP) beginCbHandles[beginCbCount++] = cbHandle;
                else beginCbOverflow = true;
            }
            // K9: open the draw window for this pass (a nested/coalesced begin on
            // the same CB keeps the first snapshot).
            if (openBorrowPassCb == 0L) {
                openBorrowPassCb = cbHandle;
                openBorrowPassDrawSnapshot = DrawCounters.totalDraws();
            }
            // K9b: per-CB window over the recorded-draw census (a begin on an
            // already-open CB keeps its first snapshot).
            if (windowIndexOf(windowCbs, windowCount, cbHandle) < 0) {
                if (windowCount < WINDOW_CB_CAP) {
                    windowCbs[windowCount] = cbHandle;
                    windowSnapshots[windowCount] = DrawCounters.recordedDraws();
                    windowCount++;
                } else {
                    windowOverflow = true;
                }
            }
        }
        int seatCode = seat >= 0 && seat < SEAT_COUNT ? seat : SEAT_OTHER;
        borrowPassBegins++;
        borrowPassBeginsBySeat[seatCode]++;
        if (clearTarget) borrowPassClearOnly++;
        lastBorrowPassClearTarget = clearTarget;
        // K5: join this begin to the generation of the borrow live right now.
        long serial = currentBorrowAcquireSerial;
        for (int i = 0; i < beginAcquireSerialCount; i++) {
            if (beginAcquireSerials[i] == serial) return;
        }
        if (beginAcquireSerialCount < BEGIN_GENERATION_CAP) {
            beginAcquireSerials[beginAcquireSerialCount++] = serial;
        } else {
            beginAcquireSerialOverflow = true;
        }
    }

    /** Logs which pending entry received the folded present signal. */
    public static synchronized void logFoldedSignal(String kind, int index, int pendingCount) {
        logFoldedSignal(kind, index, pendingCount, -1, -1);
    }

    /** K1: as {@link #logFoldedSignal(String, int, int)}, with the fold target's frame slot and the presented frame's slot. */
    public static synchronized void logFoldedSignal(String kind, int index, int pendingCount,
            int foldSlot, int presentSlot) {
        logFoldedSignal(kind, index, pendingCount, foldSlot, presentSlot, 0L, -1L, false, -1L);
    }

    /**
     * K4/K6: as {@link #logFoldedSignal(String, int, int, int, int)}, with the folded
     * entry's batch serial, the recording generation the entry was recorded for,
     * whether it carries a deferred command batch, and the presented frame's
     * recording generation.
     */
    public static synchronized void logFoldedSignal(String kind, int index, int pendingCount,
            int foldSlot, int presentSlot, long batchSerial, long entryRecordingFrameId,
            boolean hasDeferredBatch, long presentRecordingFrameId) {
        if (!enabled()) return;
        lastFolded = true;
        lastFoldSlot = foldSlot;
        lastFoldPresentSlot = presentSlot;
        lastFoldBatchSerial = batchSerial;
        lastFoldEntryRecordingFrameId = entryRecordingFrameId;
        lastFoldHasDeferredBatch = hasDeferredBatch;
        lastFoldPresentRecordingFrameId = presentRecordingFrameId;
        if (instrLines >= INSTR_LIMIT) return;
        instrLines++;
        System.out.println("[Facet] FACET_1494_FOLDED_SIGNAL entryKind=" + kind
                + " entryIndex=" + index + " pendingCount=" + pendingCount
                + " foldSlot=" + foldSlot + " presentSlot=" + presentSlot
                + " slotsMatch=" + slotsMatch(foldSlot, presentSlot)
                + " batchSerial=" + batchSerial
                + " entryFrame=" + entryRecordingFrameId
                + " presentFrame=" + presentRecordingFrameId
                + " generationsMatch=" + generationMatch(entryRecordingFrameId, presentRecordingFrameId)
                + " hasDeferredBatch=" + hasDeferredBatch);
    }

    /**
     * One line at the direct-present seat joining the three discrimination facts with
     * the gate's own borrowedWritten reading, then resets the per-present counters.
     */
    public static synchronized void logPresentInstr(int imageIndex, boolean borrowedWritten,
            int restingLayout) {
        if (!enabled()) return;
        if (instrLines < INSTR_LIMIT) {
            instrLines++;
            System.out.println("[Facet] FACET_1494_INSTR imageIndex=" + imageIndex
                    + " borrowedWritten=" + borrowedWritten
                    + " attachDeclares=" + attachDeclares
                    + " attachClearPending=" + lastAttachClearPending
                    + " borrowPassBegins=" + borrowPassBegins
                    + " attachDeclaresBySeat=" + seatCounts(attachDeclaresBySeat)
                    + " borrowPassBeginsBySeat=" + seatCounts(borrowPassBeginsBySeat)
                    + " lastDeclareSeat=" + seatName(lastDeclareSeat)
                    + " borrowPassClearOnly=" + borrowPassClearOnly
                    + " lastBorrowPassClearTarget=" + lastBorrowPassClearTarget
                    + " lastBorrowPassClearColor=" + clearColorText(lastBorrowPassClearTarget)
                    + " beginAcquireSerials=" + beginGenerationsText()
                    + " presentAcquireSerial=" + currentBorrowAcquireSerial
                    + " presentBorrowImage=0x" + Long.toHexString(currentBorrowImage)
                    + " beginsMatchPresentGeneration=" + beginsAllInGeneration(
                            beginAcquireSerials, beginAcquireSerialCount,
                            beginAcquireSerialOverflow, currentBorrowAcquireSerial)
                    + " " + computeK7Text() + " " + computeK8Text() + " " + computeK9Text()
                    + " " + computeK9bText() + " " + computeK10Text()
                    + " " + computeK11Text() + " " + computeK12Text()
                    + " " + computeK13Text()
                    + " " + computeK17Text()
                    + " " + computeK18Text()
                    + " restingLayout=" + restingLayout);
        }
        auditK7Text = computeK7Text();
        auditK8Text = computeK8Text();
        auditK9Text = computeK9Text() + " " + computeK9bText();
        auditK10Text = computeK10Text();
        auditK11Text = computeK11Text();
        auditK12Text = computeK12Text();
        auditK13Text = computeK13Text();
        auditK17Text = computeK17Text();
        auditK18Text = computeK18Text();
        auditK19Text = computeK19Text();
        auditK20Text = computeK20Text();
        auditK23Text = computeK23Text();
        auditK24Text = computeK24Text();
        snapshotK21AuditText();
        k20DescUploaded.clear();
        k20DescExpected.clear();
        k20DescGens.clear();
        k20BeginCount = 0;
        k20EndCount = 0;
        k20BracketOverflow = false;
        k20Fragments = -1L;
        k19DrawCount = 0;
        k19DrawOverflow = false;
        k19PostContentBlack = -1L;
        k19PostContentTotal = 0L;
        k19SourceBlack = -1L;
        k19SourceTotal = 0L;
        k18TouchCount = 0;
        k18TouchOverflow = false;
        k18CensusCount = 0;
        java.util.Arrays.fill(k18ViewportAreas, 0L);
        java.util.Arrays.fill(k18ScissorAreas, 0L);
        k17PostContentClears = 0;
        k17PostContentUndefined = 0;
        k13LedgerCount = 0;
        k13NextSeq = 0;
        k13LedgerOverflow = false;
        k12EventCount = 0;
        k12Overflow = false;
        k11BeginCount = 0;
        k11BeginOverflow = false;
        k11PrevRecordedDraws = DrawCounters.recordedDraws();
        k11PrevLane3Draws = BackendCallCounters.lane3Draws();
        k11PrevHudComposites = org.soutalab.facet.vulkan.hud.HudCacheRuntime.compositesRecorded();
        k11PrevVanillaPostPasses = VanillaPostExecutor.totalPassesExecuted();
        beginCbCount = 0;
        beginCbOverflow = false;
        java.util.Arrays.fill(postBeginClears, 0);
        lastPostBeginClearSeat = "none";
        borrowPassDraws = 0L;
        borrowPassesClosed = 0;
        openBorrowPassCb = 0L;
        borrowPassDrawsK9b = 0L;
        borrowPassesClosedK9b = 0;
        windowCount = 0;
        windowOverflow = false;
        attachDeclares = 0;
        java.util.Arrays.fill(attachDeclaresBySeat, 0);
        java.util.Arrays.fill(borrowPassBeginsBySeat, 0);
        lastDeclareSeat = SEAT_OTHER;
        borrowPassBegins = 0;
        borrowPassClearOnly = 0;
        lastAttachClearPending = false;
        lastBorrowPassClearTarget = false;
        beginAcquireSerialCount = 0;
        beginAcquireSerialOverflow = false;
    }
}
