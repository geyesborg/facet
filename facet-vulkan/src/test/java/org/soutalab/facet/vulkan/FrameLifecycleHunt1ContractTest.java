package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VkCommandBuffer;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * bug-hunt-1's three frame-lifecycle pins (BH1-1/2/3), in this codebase's idiom for device-bound
 * shapes: the properties pinned are exactly the ones whose violation reintroduces the defects -
 * a settle callback taking the entries behind it down, a borrow acquire semaphore orphaned by a
 * pre-submit failure, and a slot wait's unexpected-result exit skipping the D7 seat close. The
 * live proofs (a fault-injection leg for BH1-2, a stall leg for BH1-3) belong to the leg side;
 * these tests keep the shapes those proofs stand on from drifting.
 */
class FrameLifecycleHunt1ContractTest {

    private static final String COORDINATOR_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java";
    private static final String TARGET_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java";
    private static final String TARGET_INTERFACE_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameImageTarget.java";
    private static final String DIAGNOSTICS_SOURCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java";

    /** BH1-1: each held entry's settle callback is isolated, and a throw is counted, not silent. */
    @Test
    void settleCaptureIsolatesEachHeldEntryCallback() throws IOException {
        String source = Files.readString(findRepoFile(COORDINATOR_SOURCE));
        String body = slice(source, "public void settleCapture(", "long lane2CapturesOpened()");
        assertEquals(2, countOccurrences(body, "catch (Throwable failure)"),
                "both settle loops (success and failure) isolate each entry's callback");
        assertEquals(2, countOccurrences(body, "this.heldEntrySettleFailures++"),
                "a throwing entry is counted on both settle paths, never silently dropped");
        assertEquals(2, countOccurrences(body, "this.reports.record(\"settleCapture(frame \""),
                "a throwing entry is also recorded by name on both settle paths");
        assertTrue(body.indexOf("entry.onPackSuccess()") < body.indexOf("facet$dropCapturedMainGroups()"),
                "the captured groups' drop still runs after the success loop, so an isolated entry "
                        + "failure cannot skip it into a double draw");
        assertTrue(source.contains("private long heldEntrySettleFailures;"),
                "the settle failure counter exists beside the other settle census fields");
        String diagnostics = Files.readString(findRepoFile(DIAGNOSTICS_SOURCE));
        assertTrue(diagnostics.contains("frame.heldEntrySettleFailures()"),
                "the verification summary surfaces the settle failure counter");
    }

    // ---- Execution tests ---------------------------------------------------------

    // BH1-1's settle loop is pure CPU logic - it iterates plain callbacks, counts, and records -
    // so the isolation the contract exists for is executed here on the harness coordinator:
    // entries are fakes of the coordinator's own HeldEntry interface, and the settle runs its
    // real loop over them.

    /** BH1-1, executed: a throwing entry is counted and the entries behind it still run. */
    @Test
    void aThrowingSuccessCallbackIsCountedAndTheRestStillRun() throws ReflectiveOperationException {
        FrameCoordinator frame = harness(11L);
        AtomicInteger callbacks = new AtomicInteger();
        List<FrameCoordinator.HeldEntry> entries = new ArrayList<>();
        entries.add(held(FrameCoordinator.HeldKind.CLEAR, () -> {
            throw new IllegalStateException("the entry's own failure");
        }, callbacks));
        entries.add(held(FrameCoordinator.HeldKind.LANE2, null, callbacks));
        entries.add(held(FrameCoordinator.HeldKind.LANE1, null, callbacks));
        frame.holdEntry(entries.get(0));
        frame.holdEntry(entries.get(1));
        frame.holdEntry(entries.get(2));

        frame.settleCapture(11L, true);

        assertEquals(1L, frame.heldEntrySettleFailures(),
                "the throwing entry is counted, not silent");
        assertEquals(2, callbacks.get(),
                "the entries behind the throw still ran - the isolation the loop exists for");
        assertEquals(0L, longField(frame, "heldClearsDropped"),
                "the throwing entry's own drop never ran - the continue skips it");
        assertEquals(1L, longField(frame, "heldLane2Dropped"),
                "the surviving lane-2 entry is dropped by kind");
        assertEquals(1L, longField(frame, "heldLane1Dropped"),
                "the surviving lane-1 entry is dropped by kind");
    }

    /** BH1-1, executed: the failure settle replays each entry once, isolating throws the same way. */
    @Test
    void aThrowingFailureCallbackIsCountedAndTheRestReplay() throws ReflectiveOperationException {
        FrameCoordinator frame = harness(13L);
        AtomicInteger callbacks = new AtomicInteger();
        frame.holdEntry(held(FrameCoordinator.HeldKind.LANE2, null, callbacks));
        frame.holdEntry(held(FrameCoordinator.HeldKind.LANE2, () -> {
            throw new IllegalStateException("the entry's own failure");
        }, callbacks));
        frame.holdEntry(held(FrameCoordinator.HeldKind.LANE2, null, callbacks));

        frame.settleCapture(13L, false);

        assertEquals(1L, frame.heldEntrySettleFailures(),
                "the throwing entry is counted on the failure path too");
        assertEquals(2, callbacks.get(),
                "the entries behind the throw still replayed");
        assertEquals(2L, longField(frame, "heldEntriesReplayed"),
                "only the entries whose callback survived count as replayed");
    }

    /** A settle for a frame with no matching session is a counted mismatch, not a crash. */
    @Test
    void aSettleWithoutTheSessionIsACountedMismatch() throws ReflectiveOperationException {
        FrameCoordinator frame = harness(17L);

        frame.settleCapture(99L, true);

        assertEquals(1L, longField(frame, "lane2CaptureSettleMismatch"),
                "the mismatch is counted");
        assertEquals(0L, frame.heldEntrySettleFailures(), "nothing else moved");
    }

    /** An entry added from inside a settle callback lands in the next queue, not the drained one. */
    @Test
    void anEntryAddedMidSettleSurvivesIntoTheLiveQueue() throws ReflectiveOperationException {
        FrameCoordinator frame = harness(19L);
        AtomicInteger late = new AtomicInteger();
        FrameCoordinator.HeldEntry[] self = new FrameCoordinator.HeldEntry[1];
        self[0] = new FrameCoordinator.HeldEntry() {
            @Override
            public FrameCoordinator.HeldKind kind() {
                return FrameCoordinator.HeldKind.LANE2;
            }

            @Override
            public void onPackSuccess() {
                // The re-entrant hold: it must not be drained by this same settle.
                frame.holdEntry(held(FrameCoordinator.HeldKind.CLEAR, null, late));
            }

            @Override
            public void onPackFailure() {
            }
        };
        frame.holdEntry(self[0]);

        frame.settleCapture(19L, true);

        assertEquals(0, late.get(),
                "the re-entrant entry was not drained by the settle that queued it");
        assertEquals(0L, longField(frame, "heldClearsDropped"),
                "and its drop counter never moved");
    }

    private static FrameCoordinator.HeldEntry held(FrameCoordinator.HeldKind kind, Runnable failure,
            AtomicInteger callbacks) {
        return new FrameCoordinator.HeldEntry() {
            @Override
            public FrameCoordinator.HeldKind kind() {
                return kind;
            }

            @Override
            public void onPackSuccess() {
                if (failure != null) {
                    failure.run();
                }
                callbacks.incrementAndGet();
            }

            @Override
            public void onPackFailure() {
                if (failure != null) {
                    failure.run();
                }
                callbacks.incrementAndGet();
            }
        };
    }

    private static FrameCoordinator.HeldEntry held(FrameCoordinator.HeldKind kind,
            AtomicInteger callbacks) {
        return held(kind, null, callbacks);
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static long longField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(target);
    }

    private static FrameCoordinator harness(long captureFrameId) throws ReflectiveOperationException {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        setField(context, "submitReasons", new java.util.LinkedHashMap<String, Integer>());
        setField(context, "retiredSlabBuffers", new java.util.ArrayList<>());
        setField(context, "deviceLocalSlabsByType", new java.util.HashMap<>());
        setField(context, "hostVisibleSlabsByType", new java.util.HashMap<>());
        setField(context, "deviceLocalImageSlabsByType", new java.util.HashMap<>());
        setField(context, "frameTargetImageSlabsByType", new java.util.HashMap<>());
        setField(context, "flushBatchedSubmitCallers", new long[VulkanContext.FlushSubmitCaller.values().length]);
        setField(context, "uploadBytesByKind", new long[2]);
        setField(context, "uploadCopiesByKind", new long[2]);
        setField(context, "pendingUploads", new java.util.ArrayList<>());
        setField(context, "pendingBatchedSubmits", new java.util.ArrayList<>());

        BackendDiagnostics reports = new BackendDiagnostics();
        FrameCoordinator frame = new FrameCoordinator(context, reports);
        Lane2ImmediateRecorder funnel = new Lane2ImmediateRecorder(context, frame, reports);
        frame.funnel = funnel;
        setField(frame, "captureSession", new org.soutalab.facet.vulkan.pack.Lane2CaptureSession(captureFrameId));
        return frame;
    }

    /** BH1-2: a pre-submit failure hands the consumed borrow acquire wait back, on all three submit paths. */
    @Test
    void aPreSubmitFailureHandsTheBorrowAcquireWaitBack() throws IOException {
        String iface = Files.readString(findRepoFile(TARGET_INTERFACE_SOURCE));
        assertTrue(iface.contains("default void facet$restorePresentAcquireWait()"),
                "the frame target interface carries the hand-back as a default (no wait owed, no-op)");

        String target = Files.readString(findRepoFile(TARGET_SOURCE));
        String restore = slice(target, "public void facet$restorePresentAcquireWait()",
                "Sizes the acquire semaphore pool");
        assertTrue(restore.contains("this.presentBorrow != null")
                        && restore.contains("this.presentAcquireSemaphoreUsed != VK_NULL_HANDLE")
                        && restore.contains("this.presentAcquireWaitPending = true;"),
                "the hand-back restores the pending flag for a live borrow with a handed-out semaphore");
        assertTrue(target.contains("drainUnconsumedAcquire(this.presentAcquireSemaphoreUsed)"),
                "the borrow release still drains under the pending flag - the drain the hand-back "
                        + "reactivates when no later submission or present consumes the wait");

        String coordinator = Files.readString(findRepoFile(COORDINATOR_SOURCE));
        assertEquals(5, countOccurrences(coordinator,
                        "this.funnel.frameTarget.facet$restorePresentAcquireWait();"),
                "all five submit paths (direct, frame-boundary, splice, external batch and deferred pack batch) hand the wait back on failure");
        assertEquals(5, countOccurrences(coordinator, "catch (RuntimeException | Error failure)"),
                "all five hand-backs sit in the catch around the pre-submit failure seats");
    }

    /** BH1-3: every waitForSlot failure exit closes the pack seat and unbinds the Lane 3 publication. */
    @Test
    void waitForSlotClosesTheSeatOnEveryFailureExit() throws IOException {
        String source = Files.readString(findRepoFile(COORDINATOR_SOURCE));
        String body = slice(source, "boolean waitForSlot(int slot)", "void facet$drainBindlessReleases()");
        assertEquals(4, countOccurrences(body, "endNativeFrame("),
                "timeline/fence x timeout/unexpected-result: all four failure exits close the seat");
        assertEquals(4, countOccurrences(body, "DirectGlFrameBridge.unbindFrame()"),
                "all four failure exits also unbind the Lane 3 frame publication");
        for (String abandon : new String[] {
                "abandonFrame(\"frame slot timeline wait failed: \" + result);",
                "abandonFrame(\"frame slot fence failed: \" + result);"}) {
            int at = body.indexOf(abandon);
            assertTrue(at >= 0, "the unexpected-result branch exists: " + abandon);
            String tail = body.substring(at, Math.min(body.length(), at + 900));
            assertTrue(tail.contains("endNativeFrame(") && tail.contains("DirectGlFrameBridge.unbindFrame()"),
                    "the unexpected-result branch closes the seat like the timeout branch: " + abandon);
        }
    }

    private static String slice(String source, String startMarker, String endMarker) {
        int start = source.indexOf(startMarker);
        assertTrue(start >= 0, "start marker present: " + startMarker);
        int end = source.indexOf(endMarker, start);
        assertTrue(end > start, "end marker present after start: " + endMarker);
        return source.substring(start, end);
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
