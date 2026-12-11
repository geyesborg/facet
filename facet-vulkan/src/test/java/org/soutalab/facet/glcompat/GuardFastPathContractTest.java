package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for the per-GL-call guard fast path (e257, gate conditions
 * 2/3, modpack residual): every uncaptured state setter in a modpack frame
 * passes rejectExitCapture and beforeUncapturedStateChange, so the guards'
 * steady-state cost is multiplied by thousands of calls per frame. Two
 * redundant costs are pinned out: the exit-capture gate's volatile read
 * (the gate only has to answer for the calling thread's own context, whose
 * open is program-order visible to a plain read) and the batch drain's
 * re-checks when no drain is installed (the generation bump attrib-stack
 * restore reads stays unconditional).
 */
class GuardFastPathContractTest {

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule);
        }
        throw new IllegalStateException("cannot locate " + repoRelative);
    }

    private static String methodBody(String text, String anchor, String nextAnchor) {
        int start = text.indexOf(anchor);
        assertTrue(start >= 0, "anchor is present: " + anchor);
        int end = text.indexOf(nextAnchor, start + anchor.length());
        assertTrue(end > start, "the following anchor is present: " + nextAnchor);
        return text.substring(start, end);
    }

    @Test
    void theExitCaptureGateReadsPlainButCountsAtomically() throws IOException {
        String capture = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/ExitStateCapture.java");
        String gate = methodBody(capture, "static boolean anyOpen()", "private static boolean blendWritesReachVanilla()");
        assertTrue(gate.contains("openCaptures.getPlain() != 0"),
                "the hot gate reads the open count plainly");
        assertFalse(gate.contains("openCaptures.get()"),
                "no volatile read returns to the per-call gate");
        assertTrue(capture.contains("openCaptures.incrementAndGet()")
                        && capture.contains("openCaptures.decrementAndGet()"),
                "open/close stay atomic so concurrent contexts lose no increment");
    }

    @Test
    void theUncapturedChangeGuardSkipsTheAbsentDrainButKeepsTheGeneration() throws IOException {
        String manager = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/GLStateManager.java");
        String guard = methodBody(manager, "public static void beforeUncapturedStateChange()",
                "public static void beforeUncapturedCapabilityChange(int cap)");
        assertTrue(guard.contains("if (BatchStateGuard.hasFlush()) BatchStateGuard.beforeChange();"),
                "the drain runs only when one is installed");
        assertTrue(guard.contains("ctx().batchStateGeneration++;"),
                "the generation bump attrib-stack restore reads stays unconditional");
        String batchGuard = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/hooks/BatchStateGuard.java");
        assertTrue(batchGuard.contains("public static boolean hasFlush() { return flush != null; }"),
                "the installed-drain probe is a plain field read");
    }
}
