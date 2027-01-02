package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

/** Structural wiring contract for device-bound publication seats. */
class PairPublicationExtentContractTest {
    @Test
    void publicationUsesOwnerExtentRatherThanWindowExtent() throws Exception {
        Path path = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java");
        if (!Files.exists(path)) path = Path.of("..").resolve(path);
        String source = Files.readString(path);
        String initial = body(source, "void facet$publishFrameTexture(");
        assertTrue(initial.contains("width = publicationTarget.chainPairWidth(identity)"));
        assertTrue(initial.contains("height = publicationTarget.chainPairHeight(identity)"));
        assertTrue(initial.contains("current.standsFor(image, view, width, height)"));
        String prune = body(source, "void facet$pruneStalePublishedNames(");
        assertTrue(prune.contains("offTarget.chainPairWidth(owner), offTarget.chainPairHeight(owner)"));
        String sync = body(source, "void facet$syncPublishedChainOutput(");
        assertTrue(sync.contains("liveTarget.chainPairWidth(identity), liveTarget.chainPairHeight(identity)"));
        String census = body(source, "private void k32CensusRepublish(");
        assertFalse(census.contains("funnel.targetWidth"));
        assertFalse(census.contains("funnel.targetHeight"));
    }

    private static String body(String source, String marker) {
        int start = source.indexOf(marker);
        assertTrue(start >= 0, marker);
        int end = source.indexOf("\n    }", start);
        assertTrue(end > start, marker);
        return source.substring(start, end);
    }
}
