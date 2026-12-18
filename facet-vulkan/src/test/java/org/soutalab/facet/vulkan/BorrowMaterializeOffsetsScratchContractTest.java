package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next61 scratch contract for the borrow-to-owned materialization blit's
 * offsets ({@code GllessFrameTarget.materializeBorrowedColorToOwned}): the source and
 * destination offsets are the target's reused
 * {@code borrowMaterializeSrcOffsetsScratch} / {@code borrowMaterializeDstOffsetsScratch},
 * refilled in place through {@code facet$borrowMaterializeSourceOffsetsInto} /
 * {@code facet$borrowMaterializeDestOffsetsInto}, not two fresh {@code int[4]} arrays on
 * every materialization.
 * <p>
 * The execution tests drive the production fills against plain arrays and judge by the
 * returned state: the same array instance comes back, the source fill carries the
 * Y-flipped {@code {0, height, width, 0}} and the destination fill
 * {@code {0, 0, width, height}}, and a refill with a new extent overwrites every
 * component, so no previous materialization's extent survives. That is sound because
 * {@code materializeBorrowedColorToOwned} reads all four components of each scratch
 * synchronously into the stack {@code VkImageBlit} offsets before
 * {@code vkCmdBlitImage}, retains neither array, and does not re-enter itself; the two
 * scratches are separate because both stay live until the blit region is fully written.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which scratches the
 * materialization passes is a wiring shape no device-free execution can observe (the
 * materialization itself is device-bound), so the shape itself is the contract there.
 * The pin is scoped to the {@code materializeBorrowedColorToOwned} body; the allocating
 * wrappers {@code facet$borrowMaterializeSourceOffsets} /
 * {@code facet$borrowMaterializeDestOffsets} stay for their existing callers and tests.
 */
class BorrowMaterializeOffsetsScratchContractTest {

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

    @Test
    void theFillsReturnTheScratchCarryingTheFlippedSourceAndPlainDestination() {
        int[] src = new int[4];
        Arrays.fill(src, -1);
        int[] filledSrc = GllessFrameTarget.facet$borrowMaterializeSourceOffsetsInto(1920, 1080, src);
        assertSame(src, filledSrc);
        assertArrayEquals(new int[] {0, 1080, 1920, 0}, filledSrc);

        int[] dst = new int[4];
        Arrays.fill(dst, -1);
        int[] filledDst = GllessFrameTarget.facet$borrowMaterializeDestOffsetsInto(1920, 1080, dst);
        assertSame(dst, filledDst);
        assertArrayEquals(new int[] {0, 0, 1920, 1080}, filledDst);
    }

    @Test
    void aRefillWithANewExtentOverwritesEveryComponent() {
        int[] src = new int[4];
        GllessFrameTarget.facet$borrowMaterializeSourceOffsetsInto(1920, 1080, src);
        int[] refilledSrc = GllessFrameTarget.facet$borrowMaterializeSourceOffsetsInto(640, 480, src);
        assertSame(src, refilledSrc);
        assertArrayEquals(new int[] {0, 480, 640, 0}, refilledSrc);

        int[] dst = new int[4];
        GllessFrameTarget.facet$borrowMaterializeDestOffsetsInto(1920, 1080, dst);
        int[] refilledDst = GllessFrameTarget.facet$borrowMaterializeDestOffsetsInto(640, 480, dst);
        assertSame(dst, refilledDst);
        assertArrayEquals(new int[] {0, 0, 640, 480}, refilledDst);
    }

    @Test
    void theMaterializationFillsItsOwnScratches() throws IOException {
        String target = read(FRAME_TARGET);
        int at = target.indexOf("public boolean materializeBorrowedColorToOwned(");
        int end = target.indexOf("public void clearChainPair(", at);
        assertTrue(at >= 0 && end > at, "the materialization must be found");
        String body = target.substring(at, end);
        assertTrue(body.contains("this.borrowMaterializeSrcOffsetsScratch"),
                "the materialization must reuse the source offsets scratch");
        assertTrue(body.contains("this.borrowMaterializeDstOffsetsScratch"),
                "the materialization must reuse the destination offsets scratch");
        assertFalse(body.contains("facet$borrowMaterializeSourceOffsets(this.width"),
                "the materialization must not allocate a fresh source offsets array");
        assertFalse(body.contains("facet$borrowMaterializeDestOffsets(this.width"),
                "the materialization must not allocate a fresh destination offsets array");
    }
}
