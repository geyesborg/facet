package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * UP-1 (S3 tail hunt, 2026-12-09): the texture staging pool's exhaustion wait -
 * {@code facet$awaitTextureStamp}, driven by the gated flush and the synchronous enqueue drain - was
 * invisible to the instrument the evidence mining read. The validation report's
 * {@code uploadSubmitWait*} windows difference only {@code bootstrapSubmitWaitMillis}, which counts the
 * {@code endCommands} one-copy path's fence waits, and {@code bootstrapQueueWaitMillis} is never
 * incremented anywhere, so its zero proved nothing. The buffer upload ring already had its own counters
 * ({@code uploadRingPressureWaits} and kin, all zero in every G4 run); the texture stamp wait had none:
 * the timeline path's {@code awaitValue} recorded nothing, and the fence path folded into the
 * all-reasons deferred-wait totals.
 * <p>
 * The pins below hold the separation the fix introduces: the stamp wait times itself into its own
 * counters on both completion paths and on every exit, the counters never touch the bootstrap totals,
 * and the run summary surfaces them beside the ring counters they are compared against.
 */
class TextureStampWaitInstrumentContractTest {

    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";

    private static String read(String repoRelative) throws IOException {
        java.nio.file.Path direct = Paths.get(repoRelative);
        java.nio.file.Path path = Files.exists(direct)
                ? direct : Paths.get("..").resolve(repoRelative);
        return Files.readString(path).replace("\r\n", "\n");
    }

    private static String slice(String source, String from, String to) {
        int start = source.indexOf(from);
        assertTrue(start >= 0, "anchor present: " + from);
        int end = source.indexOf(to, start);
        assertTrue(end > start, "end anchor present after start: " + to);
        return source.substring(start, end);
    }

    @Test
    void theStampWaitTimesBothCompletionPathsIntoItsOwnCounters() throws IOException {
        String context = read(CONTEXT);
        String body = slice(context, "private void facet$awaitTextureStamp(long stamp)",
                "private void facet$recordTextureStampWait");
        assertTrue(body.contains("this.frameTimeline.awaitValue(stamp, 5_000_000_000L)"),
                "the timeline completion path stays inside the timed bracket");
        assertTrue(body.contains("facet$awaitDeferredSubmit(stamp, \"texture upload flush\")"),
                "the fence completion path stays inside the timed bracket");
        assertTrue(body.contains("finally") && body.contains("facet$recordTextureStampWait(waitStarted)"),
                "the wait is recorded on every exit, timeouts included, not only on success");
    }

    @Test
    void theRecorderKeepsTheTextureSeatApartFromTheBootstrapTotals() throws IOException {
        String context = read(CONTEXT);
        String recorder = slice(context, "private void facet$recordTextureStampWait(long startedNanos)",
                "public void facet$flushTextureUploads()");
        assertTrue(recorder.contains("this.textureStampWaits++"),
                "the wait count is the texture seat's own");
        assertTrue(recorder.contains("this.textureStampWaitMillis += millis"),
                "the wait total is the texture seat's own");
        assertTrue(recorder.contains("this.textureStampWaitWorstMillis"),
                "the worst single wait is kept, so a tail can be told from a sum");
        assertFalse(recorder.contains("bootstrapSubmitWait"),
                "the bootstrap one-copy totals must not absorb this seat: that conflation is the gap");
        assertFalse(recorder.contains("bootstrapQueueWait"),
                "the queue-wait totals are a different seat again and stay untouched");
    }

    @Test
    void theRunSummarySurfacesTheStampCountersBesideTheRingCounters() throws IOException {
        String context = read(CONTEXT);
        String summary = slice(context, "public String uploadBatchSummary()",
                "private void recordStagingCopy");
        assertTrue(summary.contains("\" uploadRingPressureWaits=\""),
                "the buffer ring's own counters stay in the summary as the comparison point");
        assertTrue(summary.contains("\" textureStampWaits=\" + this.textureStampWaits"),
                "the stamp wait count is reported at run end, where a leg reads it");
        assertTrue(summary.contains("\" textureStampWaitMillis=\" + this.textureStampWaitMillis"),
                "the stamp wait total is reported at run end");
        assertTrue(summary.contains(
                "\" textureStampWaitWorstMillis=\" + this.textureStampWaitWorstMillis"),
                "the stamp wait worst is reported at run end");
    }
}
