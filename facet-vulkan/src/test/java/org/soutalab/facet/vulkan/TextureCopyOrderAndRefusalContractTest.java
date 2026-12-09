package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The texture copy service's refusal form and copy order (rewrite-regression audit
 * pre-0.2 items X7 and Z1e).
 *
 * <p>X7: the raw write path used to throw on every write to a renderer-owned image
 * (rc.3 made it a predicate, rc.6 a freed-wrapper problem, rc.10 an ordering one).
 * The descendant, {@link TextureCopyService}, answers every request with a value -
 * {@code "served"} or a self-naming reason, counted - and the class's only throw is
 * its construction guard. Z1e: a served copy must observe the frame's own draws, so
 * everything already recorded is flushed <em>before</em> the copy is recorded,
 * unconditionally (gating that flush on pending work is what let the title panorama
 * capture the previous frame's GUI text), and the deferred blit is submitted
 * immediately after recording, before the {@code "served"} answer, so same-frame
 * readers of the mirror never see the stale image.
 *
 * <p>The service needs a live Vulkan host, so neither half can be driven without a
 * device; both are pinned in the source shape this codebase uses for host-bound
 * seats (the S1 validation-fallback pin of audit bundle 2 is the same form).
 *
 * <p>Bundle 4 adds the Z2/Z8 half (pre-0.2 audit): the title panorama's copies.
 * Z8 (0.0.3) keyed copy reuse on {@code frameId}, but a screen does not advance
 * {@code frameId}, so the panorama never moved; Z2 (0.0.16) grabbed a copy whose
 * frame's draws had not landed, amplifying the previous frame's GUI text. The
 * descendant rules are: the served-copy set belongs to the <em>present</em>
 * (cleared when the present serial changes, never keyed on the frame id), and a
 * cached copy is reused only while its content marker - drawn epoch, drawn
 * frame and the immediate-window count - still matches, so a copy is re-served
 * after the content moves.
 */
class TextureCopyOrderAndRefusalContractTest {

    @Test
    void aRefusedCopyIsAReasonValueNeverAnException() throws IOException {
        String source = source();
        assertTrue(source.contains("public String serveTextureCopy("),
                "the copy entry answers with a String: \"served\" or the refusal's reason");
        assertTrue(source.contains("private String refuseTextureCopy(String reason)"),
                "refusals funnel through the counting reason-returning exit");
        assertEquals(1, countOccurrences(source, "throw new"),
                "the class throws exactly once - a per-write throw is the X7 regression");
        assertTrue(source.contains("throw new IllegalArgumentException(\"host must be set\")"),
                "the one throw is the construction guard, not a write path");
    }

    @Test
    void theFlushPrecedesTheCopyAndTheSubmitFollowsIt() throws IOException {
        String method = serveTextureCopyBody(source());
        int flushAt = method.indexOf("this.host.flushPendingBeforeGlDraw();");
        int blitAt = method.indexOf("blitInto(");
        int submitAt = method.indexOf("facet$flushBatchedSubmits(VulkanContext.FlushSubmitCaller.TEXTURE_STANDALONE);");
        int servedAt = method.indexOf("return \"served\";", Math.max(submitAt, 0));
        assertTrue(flushAt >= 0, "recorded work is flushed before the copy is recorded");
        assertTrue(blitAt > flushAt, "the copy is recorded after that flush");
        assertTrue(submitAt > blitAt,
                "the recorded blit is submitted immediately, not left to the frame boundary");
        assertTrue(servedAt > submitAt, "\"served\" is answered only after the submit");
        assertFalse(method.contains("if (this.host.hasPendingImmediateWork())"),
                "the pre-copy flush is unconditional: gating it on pending work is the"
                        + " measured panorama regression (the queue can read empty while the"
                        + " frame sits recorded-but-unsubmitted)");
    }

    @Test
    void theServedCopySetBelongsToThePresentNotTheFrame() throws IOException {
        String method = serveTextureCopyBody(source());
        assertTrue(method.contains("if (this.textureCopyPresent != this.host.presentSerial()) {"),
                "the served-copy set is re-keyed when the present changes");
        assertTrue(method.contains("this.textureCopyPresent = this.host.presentSerial();"),
                "the set's owner is the present serial");
        assertTrue(method.contains("this.copyCacheSize = 0;"),
                "a new present starts from an empty served-copy set");
        assertFalse(method.contains("textureCopyPresent = this.host.frameId()"),
                "Z8's regression form: the set keyed on the frame id, which a screen"
                        + " does not advance, so the menu panorama was served from the"
                        + " first frame's content forever");
        assertFalse(method.contains("textureCopyPresent != this.host.frameId()"),
                "the set's change test never compares against the frame id either");
        assertFalse(method.contains("textureCopyPresent == this.host.frameId()"),
                "no frame-id comparison keys the served-copy set");
    }

    @Test
    void aCachedCopyIsReusedOnlyWhileItsContentMarkerStands() throws IOException {
        String method = serveTextureCopyBody(source());
        int markerAt = method.indexOf("long copyMarker = (this.host.lastDrawnEpoch()");
        int lookupAt = method.indexOf("findCopyCacheIndex(");
        assertTrue(markerAt >= 0, "the content marker is computed for every copy request");
        assertTrue(method.contains("+ this.host.immediateWindowsThisFrame();"),
                "the marker counts the frame's immediate windows, so a copy taken after"
                        + " new draws cannot be answered by the pre-draw cache entry (Z2)");
        assertTrue(lookupAt > markerAt, "the cache is consulted only after the marker exists");
        assertTrue(method.contains("this.copyCacheMarker[copyCacheIndex] == copyMarker"),
                "reuse is gated on the marker still matching");
        assertTrue(method.contains("this.textureCopiesReServedAfterContentChange++"),
                "a re-serve after the content moved is counted, not silent");
    }

    /** The native-copy method's own text: from its signature to the host-route section. */
    private static String serveTextureCopyBody(String source) {
        int start = source.indexOf("public String serveTextureCopy(");
        assertTrue(start >= 0, "serveTextureCopy exists");
        int end = source.indexOf("// ---- the host route", start);
        assertTrue(end > start, "the host-route section still follows the native path");
        return source.substring(start, end);
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    private static String source() throws IOException {
        return Files.readString(sourcePath(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java"));
    }

    private static Path sourcePath(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException(
                "cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
