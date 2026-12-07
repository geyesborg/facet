package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The post-chain generation discipline (0.3 harvest S5-T06), pinned as a source contract.
 * <p>
 * The 0.3 form drove a {@code VulkanPostChain} object through build / rebuild / close and asserted
 * on its generation counter. The current tree has no such object: the pack frame's target chain
 * lives in {@link GllessFrameTarget}'s image pairs, and the discipline the 0.3 contract protected
 * survives there in a different shape - the pair generation advances <em>both</em> when a pair is
 * created and when its images are retired, so a handle borrowed from an older pair can never be
 * mistaken for the live one, and a borrow whose lender retired its generation is forgotten before
 * a fresh borrow is taken. The generation counter itself is private state with no device-less
 * seam, so the discipline is pinned where this tree pins such contracts: on the source, in the
 * style of {@code CaptureSpanWiringContractTest}. If the pair lifecycle is restructured, this
 * test fails and the discipline has to be re-established in the new shape, not dropped.
 */
class PostChainGenerationContractTest {

    private static String source() throws IOException {
        Path path = Path.of("src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java");
        if (!Files.exists(path)) {
            path = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java");
        }
        return Files.readString(path);
    }

    @Test
    void creationAndRetirementBothAdvanceThePairGeneration() throws IOException {
        String source = source();
        String advance = "nextChainPairGeneration()";
        int creations = source.split("this\\.creations\\+\\+", -1).length - 1;
        int advances = source.split(java.util.regex.Pattern.quote(advance), -1).length - 1;
        assertTrue(creations >= 1, "the pair still counts its creations");
        assertTrue(advances >= 3,
                "the generation advances at the counter's definition, at pair creation and at image "
                        + "retirement - a generation that only moved on creation would let a retired "
                        + "pair's borrow read as live; found " + advances + " sites");
        assertTrue(source.contains("Retiring the images advances the pair generation"),
                "the retirement advance is the recorded discipline, not an accident");
    }

    @Test
    void aStaleBorrowIsForgottenBeforeAFreshOneIsTaken() throws IOException {
        String source = source();
        int staleCheck = source.indexOf("!this.presentBorrow.isValid()");
        int forget = source.indexOf("releasePresentBorrow()", staleCheck);
        int freshBorrow = source.indexOf("ensurePresentAcquirePool", staleCheck);
        assertTrue(staleCheck >= 0, "a live borrow is validity-checked against its lender's generation");
        assertTrue(forget > staleCheck && freshBorrow > forget,
                "the stale borrow is released before the fresh borrow path runs: borrowing over a "
                        + "retired generation is the stale-frame failure this discipline exists to prevent");
    }
}
