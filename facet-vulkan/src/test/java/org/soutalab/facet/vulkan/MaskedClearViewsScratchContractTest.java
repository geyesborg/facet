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
 * The #1822 next60 scratch contract for the masked pair clear's view array
 * ({@code GllessFrameTarget.Pair.recordMaskedClearWith}): the views are the
 * pair's reused {@code maskedClearViewsScratch}, refilled in place through
 * {@code GllessFrameTarget.fillMaskedClearViews}, not a fresh
 * {@code long[1 + extraColorCount]} on every masked clear.
 * <p>
 * The execution tests drive the production fill against plain arrays and
 * judge by the returned state: the same array instance comes back, slot 0
 * carries the pair's colour view and the following slots the extras in
 * order, a refill overwrites every slot the new count names, and the
 * zero-extras arm writes slot 0 alone. The scratch is sized exactly
 * {@code 1 + extraColorCount} because {@code MaskedClearDraw.recordDynamic}
 * reads the array's length as the attachment count, so an over-long
 * grow-only array would record attachments the clear never named; the
 * pair reallocates only when the count changes. That is sound because
 * {@code recordDynamic} reads the views synchronously into stack
 * {@code VkRenderingAttachmentInfo} structs and retains neither the array
 * nor its values, and nothing reachable from it re-enters a masked clear
 * on the same pair, so no call between the fill and its last read can
 * refill the scratch mid-read.
 * <p>
 * One assertion is a source pin, and says so per AGENTS.md: which scratch
 * the masked clear passes is a wiring shape no device-free execution can
 * observe (the clear itself is device-bound), so the shape itself is the
 * contract there. The pin is scoped to the {@code recordMaskedClearWith}
 * body; the allocating single-view flavour beside it
 * ({@code maskedClearViewScratch}, #1822 next51) is untouched.
 */
class MaskedClearViewsScratchContractTest {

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
    void theFillReturnsTheScratchCarryingColourThenExtrasInOrder() {
        long[] scratch = new long[3];
        Arrays.fill(scratch, -1L);
        long[] filled = GllessFrameTarget.fillMaskedClearViews(
                scratch, 0xC010L, new long[] {0xE001L, 0xE002L, 0xE003L}, 2);
        assertSame(scratch, filled);
        assertArrayEquals(new long[] {0xC010L, 0xE001L, 0xE002L}, filled);
    }

    @Test
    void aRefillOverwritesEveryNamedSlotAndTheZeroExtrasArmWritesSlotZeroAlone() {
        long[] scratch = new long[3];
        GllessFrameTarget.fillMaskedClearViews(
                scratch, 0xAAAA_0001L, new long[] {0xBBBB_0001L, 0xBBBB_0002L}, 2);
        long[] refilled = GllessFrameTarget.fillMaskedClearViews(
                scratch, 0xAAAA_0002L, new long[] {0xBBBB_0003L, 0xBBBB_0004L}, 2);
        assertSame(scratch, refilled);
        assertArrayEquals(new long[] {0xAAAA_0002L, 0xBBBB_0003L, 0xBBBB_0004L}, refilled);

        long[] single = new long[1];
        Arrays.fill(single, -1L);
        long[] filledSingle = GllessFrameTarget.fillMaskedClearViews(
                single, 0xC020L, null, 0);
        assertSame(single, filledSingle);
        assertArrayEquals(new long[] {0xC020L}, filledSingle);
    }

    @Test
    void theMaskedPairClearFillsItsOwnScratch() throws IOException {
        String target = read(FRAME_TARGET);
        int at = target.indexOf("private void recordMaskedClearWith(");
        int end = target.indexOf("private void recordMaskedClearToAttachment(", at);
        assertTrue(at >= 0 && end > at, "the masked pair clear must be found");
        String body = target.substring(at, end);
        assertTrue(body.contains("this.maskedClearViewsScratch"),
                "the masked pair clear must reuse the pair's view scratch");
        assertTrue(body.contains("fillMaskedClearViews(views, this.colorView, this.extraColorViews,"),
                "the masked pair clear must fill the scratch through the production fill");
        assertFalse(body.contains("views[0] = this.colorView"),
                "the masked pair clear must not hand-fill a fresh view array");
    }
}
