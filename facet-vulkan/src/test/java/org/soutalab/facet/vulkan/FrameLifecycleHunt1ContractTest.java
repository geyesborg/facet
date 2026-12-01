package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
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

    /** BH1-2: a pre-submit failure hands the consumed borrow acquire wait back, on both submit paths. */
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
        assertEquals(2, countOccurrences(coordinator,
                        "this.funnel.frameTarget.facet$restorePresentAcquireWait();"),
                "both submit paths (direct and frame-boundary) hand the wait back on failure");
        assertEquals(2, countOccurrences(coordinator, "catch (RuntimeException | Error failure)"),
                "both hand-backs sit in the catch around the pre-submit failure seats");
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
