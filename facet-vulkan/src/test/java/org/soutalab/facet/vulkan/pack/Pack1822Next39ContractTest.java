package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next39 bundle: three per-frame enhanced-for
 * iterators on the pack frame path become indexed loops.
 *
 * <p>Converted (retention premise checked against the originals: every
 * list below is walked synchronously inside its own call and the loop
 * that walks a list never mutates that list):
 * <ul>
 *   <li>{@code PackCustomImages.clearFrameImages}: the selection walk
 *       over the instance's own {@code liveImages} ArrayList and the
 *       clear walk over its own {@code clearingScratch} ArrayList -
 *       called once per frame from {@code PackFrameExecutor.executeFrame}.
 *       The first loop fills the scratch (a different list than the one
 *       walked); the second only records clears.</li>
 *   <li>{@code PackFrameCorrespondence.notePackFrame}: the stage walk
 *       over the caller's stage list - called once per pack frame with
 *       the executor's {@code stagesRanScratch} ArrayList.</li>
 *   <li>{@code PackAttachments.halfResActiveTargets}: the walk over
 *       the caller's half-res scratch list - called per half-res
 *       fullscreen pass with the executor's {@code halfResScratchList}
 *       ArrayList.</li>
 * </ul>
 *
 * <p>{@code notePackFrame} is pure counter bookkeeping and is exercised
 * behaviourally below. The other two methods record Vulkan commands and
 * cannot run device-free; for those seats the pin is structural - the
 * indexed-loop shape itself is the allocation contract, as the
 * repository's AGENTS.md permits when stated so. Behaviour (selection,
 * order, recorded commands) is unchanged code around the loops, covered
 * by the existing pack test suite on CI.
 */
class Pack1822Next39ContractTest {

    private static final String CUSTOM_IMAGES =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackCustomImages.java";
    private static final String ATTACHMENTS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackAttachments.java";
    private static final String CORRESPONDENCE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameCorrespondence.java";

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "signature not found: " + signature);
        int depth = 0;
        int open = source.indexOf('{', start);
        for (int i = open; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return source.substring(open, i + 1);
                }
            }
        }
        throw new AssertionError("unterminated method: " + signature);
    }

    private static long counter(String summary, String key) {
        int at = summary.indexOf(key + "=");
        if (at < 0) {
            throw new AssertionError("counter " + key + " missing from: " + summary);
        }
        int start = at + key.length() + 1;
        int end = start;
        while (end < summary.length() && Character.isDigit(summary.charAt(end))) {
            end++;
        }
        return Long.parseLong(summary.substring(start, end));
    }

    @Test
    void notePackFrameCountsEveryStageInOrderIncludingRepeats() {
        String before = PackFrameCorrespondence.summary();
        PackFrameCorrespondence.notePackFrame(910_001L,
                List.of("begin", "shadow", "gbuffers", "deferred", "composite",
                        "final", "final", "unknown-stage"), true);
        PackFrameCorrespondence.notePackFrame(910_002L, List.of(), false);
        String after = PackFrameCorrespondence.summary();
        assertEquals(2, counter(after, "packFrames") - counter(before, "packFrames"));
        assertEquals(1, counter(after, "begin") - counter(before, "begin"));
        assertEquals(1, counter(after, "shadow") - counter(before, "shadow"));
        assertEquals(1, counter(after, "gbuffers") - counter(before, "gbuffers"));
        assertEquals(1, counter(after, "deferred") - counter(before, "deferred"));
        assertEquals(1, counter(after, "composite") - counter(before, "composite"));
        assertEquals(2, counter(after, "final") - counter(before, "final"));
        assertEquals(1, counter(after, "finalSkipped") - counter(before, "finalSkipped"));
    }

    @Test
    void clearFrameImagesWalksBothListsByIndex() throws IOException {
        String body = methodBody(read(CUSTOM_IMAGES),
                "void clearFrameImages(VkCommandBuffer cmd, java.util.Set<String> skipImageNames)");
        assertFalse(body.contains("for (Owned owned :"), body);
        assertTrue(body.contains("liveImages.get(i)"), body);
        assertTrue(body.contains("clearing.get(i)"), body);
    }

    @Test
    void halfResActiveTargetsWalksScratchesByIndex() throws IOException {
        String body = methodBody(read(ATTACHMENTS),
                "ActiveRenderTargets halfResActiveTargets(List<HalfResScratch> scratches)");
        assertFalse(body.contains("for (HalfResScratch s :"), body);
        assertTrue(body.contains("scratches.get(sIdx)"), body);
    }

    @Test
    void notePackFrameWalksStagesByIndex() throws IOException {
        String body = methodBody(read(CORRESPONDENCE),
                "public static void notePackFrame(long frameId, List<String> stagesRan, boolean finalSkipped)");
        assertFalse(body.contains("for (String stage :"), body);
        assertTrue(body.contains("stagesRan.get(i)"), body);
    }
}
