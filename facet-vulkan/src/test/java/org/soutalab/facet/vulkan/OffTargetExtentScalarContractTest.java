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
 * The #1822 next-seat contract for the default pair's extent: the allocating
 * {@code GllessFrameTarget.offTargetExtent} form's only production reader was
 * the default-pair arm of {@code TextureCopyService.ownedImageExtent}, which
 * returned the fresh {@code int[2]} to callers that read both components
 * synchronously into locals and retain nothing. That resolution now runs
 * entirely on scalars: the target exposes {@code offTargetWidth} /
 * {@code offTargetHeight} (0 before the pair exists, exactly what the
 * allocating form's null meant - a live pair's extent is always positive
 * because {@code Pair.ensure} refuses a non-positive size), and the copy
 * service packs the resolved extent into one long with a negative sentinel
 * for "unknown", so no arm of the resolution allocates.
 * <p>
 * The execution tests drive the production pack / decode helpers and judge
 * by their return values. One assertion is a source pin, and says so per
 * AGENTS.md: which form the default-pair arm calls is a wiring shape no
 * device-free execution can observe (the seat is device-bound), so the
 * shape itself is the contract there. The pin is scoped to the seat's own
 * method body.
 */
class OffTargetExtentScalarContractTest {

    private static final String COPY_SERVICE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/TextureCopyService.java";
    private static final String FRAME_TARGET =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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
        return direct;
    }

    private static String body(String source, String startMarker, String endMarker) {
        int startAt = source.indexOf(startMarker);
        int endAt = source.indexOf(endMarker, startAt);
        assertTrue(startAt >= 0 && endAt > startAt,
                "the seat method must be found: " + startMarker);
        return source.substring(startAt, endAt);
    }

    @Test
    void aPackedExtentDecodesToExactlyTheComponentsThatWerePacked() {
        long packed = TextureCopyService.facet$packOwnedExtent(1920, 1080);
        assertEquals(1920, TextureCopyService.facet$ownedExtentWidth(packed));
        assertEquals(1080, TextureCopyService.facet$ownedExtentHeight(packed));
        long unit = TextureCopyService.facet$packOwnedExtent(1, 1);
        assertEquals(1, TextureCopyService.facet$ownedExtentWidth(unit));
        assertEquals(1, TextureCopyService.facet$ownedExtentHeight(unit));
    }

    @Test
    void theTwoComponentsNeverBleedIntoEachOther() {
        // The height occupies the full low half, including its sign bit as a
        // plain int would carry it; the width decode must not see it, and the
        // height decode must come back as the exact int that was packed.
        long packed = TextureCopyService.facet$packOwnedExtent(256, Integer.MAX_VALUE);
        assertEquals(256, TextureCopyService.facet$ownedExtentWidth(packed));
        assertEquals(Integer.MAX_VALUE, TextureCopyService.facet$ownedExtentHeight(packed));
        long swapped = TextureCopyService.facet$packOwnedExtent(Integer.MAX_VALUE, 256);
        assertEquals(Integer.MAX_VALUE, TextureCopyService.facet$ownedExtentWidth(swapped));
        assertEquals(256, TextureCopyService.facet$ownedExtentHeight(swapped));
    }

    @Test
    void everyPackedExtentIsNonNegativeSoTheUnknownSentinelStaysUnambiguous() {
        // Callers test the packed value against the negative sentinel exactly
        // as they tested the allocating form's result against null; a packed
        // positive extent must never alias it.
        assertTrue(TextureCopyService.facet$packOwnedExtent(1, 1) >= 0L);
        assertTrue(TextureCopyService.facet$packOwnedExtent(1920, 1080) >= 0L);
        assertTrue(TextureCopyService.facet$packOwnedExtent(
                Integer.MAX_VALUE, Integer.MAX_VALUE) >= 0L);
    }

    @Test
    void theDefaultPairArmReadsTheScalarGettersNotTheAllocatingForm() throws IOException {
        String extent = body(read(COPY_SERVICE),
                "private long ownedImageExtentPacked(long image)",
                "static long facet$packOwnedExtent(int width, int height)");
        assertTrue(extent.contains("target.offTargetWidth()"),
                "the default-pair arm must read the pair width through the scalar getter");
        assertTrue(extent.contains("target.offTargetHeight()"),
                "the default-pair arm must read the pair height through the scalar getter");
        assertFalse(extent.contains("offTargetExtent()"),
                "the default-pair arm must not take a fresh int[2] per resolution");
        assertFalse(extent.contains("new int[]"),
                "no arm of the resolution may allocate its return value");

        String target = read(FRAME_TARGET);
        assertFalse(target.contains("offTargetExtent()"),
                "the allocating form is removed once its last production reader is converted");
    }
}
