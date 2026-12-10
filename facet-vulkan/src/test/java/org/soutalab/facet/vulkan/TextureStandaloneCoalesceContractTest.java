package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Source contracts for q-facet-v040-1002: the TEXTURE_STANDALONE immediate flush is
 * coalesced. A standalone texture batch used to force a vkQueueSubmit of its own -
 * about one extra submit per frame in vanilla steady state (RESIDUAL-1001 section 2) -
 * only so its completion stamp could be read, because the timeline value is allocated
 * at flush time. The coalesced form instead lets the batch's deferred entry carry the
 * staging slices to the next natural flush point and reports FRAME_RIDING, so the
 * entry's reclaim stamps the slices with the carrying batch's identity - the ledger
 * the H6 frame-riding form already uses, which can only retire a slice late, never
 * early. The wait-driving drain keeps the old form entire: it awaits the stamps it is
 * handed, and a riding batch has no stamp until its reclaim, so a seat that may wait
 * never rides. The mechanism lives inside device-bound methods, so - like
 * {@link TextureUploadWiringContractTest} - these pins are by source shape.
 */
class TextureStandaloneCoalesceContractTest {

    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative));
    }

    private static String methodBody(String text, String anchor, String nextAnchor) {
        int start = text.indexOf(anchor);
        assertTrue(start >= 0, "anchor is present: " + anchor);
        int end = text.indexOf(nextAnchor, start + anchor.length());
        assertTrue(end > start, "the following anchor is present: " + nextAnchor);
        return text.substring(start, end);
    }

    @Test
    void theCoalescedFormRidesTheDeferredEntryAndReportsRiding() throws IOException {
        String submit = methodBody(read(CONTEXT), "private long facet$submitTextureBatch(",
                "private long facet$recordTextureBatchIntoFrame");
        int guard = submit.indexOf("if (!this.textureDrainActive) {");
        int ride = submit.indexOf("facet$submitDeferredTexture(commandBuffer, slices);");
        int report = submit.indexOf("return TextureUploadService.BatchSubmitter.FRAME_RIDING;");
        assertTrue(guard >= 0 && ride > guard && report > ride,
                "outside a drain, the batch's entry carries its slices and the submitter"
                        + " reports the ride, so the service marks the slices unstamped");
        assertTrue(submit.substring(guard, ride).contains("slices[i] = batch.get(i).stagingOffset;"),
                "every resolved upload's staging slice rides the entry");
    }

    @Test
    void theDrainFormKeepsItsFlushAndStampRead() throws IOException {
        String submit = methodBody(read(CONTEXT), "private long facet$submitTextureBatch(",
                "private long facet$recordTextureBatchIntoFrame");
        int coalesced = submit.indexOf("facet$submitDeferredTexture(commandBuffer, slices);");
        int plain = submit.indexOf("facet$submitDeferred(commandBuffer, 0L);");
        int flush = submit.indexOf(
                "facet$flushBatchedSubmits(FlushSubmitCaller.TEXTURE_STANDALONE);");
        int stamp = submit.indexOf("facet$deferredBatchTimelineValue(token)");
        assertTrue(plain > coalesced && flush > plain && stamp > flush,
                "past the coalesced form's return, the drain form still submits, flushes"
                        + " under the TEXTURE_STANDALONE caller tag, and only then reads"
                        + " the batch's timeline value");
    }

    @Test
    void theEntryCarriesTheSlicesAndTheReclaimStampsThem() throws IOException {
        String context = read(CONTEXT);
        String entry = methodBody(context, "private long facet$submitDeferredTexture(",
                "public long facet$submitDeferredFrame");
        assertTrue(entry.contains("entry.textureStagingSlices = textureSlices;"),
                "the deferred entry takes the batch's slices over");
        assertTrue(entry.contains("entry.textureStagingService = textureSlices != null"),
                "and the owning service, cleared again for a plain entry so a pooled"
                        + " entry never carries a previous batch's slices");
        String reclaim = methodBody(context, "private void facet$reclaimDeferred",
                "private DeferredSubmit takeDeferredEntry");
        assertTrue(reclaim.contains("facet$resolveFrameRidingTextureSlices(entry);"),
                "every deferred entry's reclaim resolves carried texture slices, not"
                        + " only a frame entry's");
        assertTrue(reclaim.contains("resolveFrameRiding(textureSlices[i], stamp)"),
                "the resolution stamps each slice with the carrying batch's identity");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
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
