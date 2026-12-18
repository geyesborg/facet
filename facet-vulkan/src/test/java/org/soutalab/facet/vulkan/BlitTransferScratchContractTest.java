package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next73 contract for {@code VulkanDirectGlSink}'s framebuffer-blit
 * transfer seat. {@code recordFramebufferBlit} built a fresh {@code
 * BlitTransfer} record for the colour transfer and another for the
 * depth/stencil transfer on every blit, only for {@code recordBlitTransfer}
 * to read both synchronously while recording and discard them. The seat now
 * refills the sink's two transfer scratches through {@code
 * facet$blitTransferInto}: the two scratches are allocated once for the
 * sink's life, and every later blit reuses them in place.
 * <p>
 * Two slots are part of the contract, not an accident: both transfers are
 * built before either is recorded, so both are live at once and a single
 * shared scratch would have its colour values overwritten by the
 * depth/stencil fill before they are read. The reuse is equivalence-only:
 * the sole production consumer stores nothing and reads nothing after the
 * recording call returns, so a refilled scratch is never observed by a live
 * reader, and the values it carries are exactly the values a fresh record
 * would have carried. A rejected transfer leaves its scratch untouched,
 * matching the allocating form's null, and callers must not read a scratch
 * whose fill returned false: the into form runs every rejection check before
 * its single write, which goes through {@code facet$refillBlitTransfer} and
 * overwrites all seven values at once.
 * <p>
 * The execution tests drive the production refill helper directly (the
 * image references are opaque to it and are passed as null; the into form
 * itself needs a live device for its format-property queries). The
 * remaining assertions are source pins, and say so per AGENTS.md: that the
 * into form writes only through the refill helper, after its checks, and
 * that {@code recordFramebufferBlit} routes through the two scratch fields
 * are wiring shapes no device-free execution can observe, so the shape
 * itself is the contract there.
 */
class BlitTransferScratchContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    private static void assertTransfer(VulkanDirectGlSink.BlitTransfer transfer,
                                       int aspects, int sourceLayout, int destinationLayout,
                                       boolean copy, int filter) {
        assertNull(transfer.source());
        assertNull(transfer.destination());
        assertEquals(aspects, transfer.aspects());
        assertEquals(sourceLayout, transfer.sourceLayout());
        assertEquals(destinationLayout, transfer.destinationLayout());
        assertEquals(copy, transfer.copy());
        assertEquals(filter, transfer.filter());
    }

    @Test
    void aRefillWritesAllSevenValues() {
        var transfer = new VulkanDirectGlSink.BlitTransfer();
        VulkanDirectGlSink.facet$refillBlitTransfer(transfer, null, null, 1, 2, 3, true, 4);
        assertTransfer(transfer, 1, 2, 3, true, 4);
    }

    @Test
    void aRefillOverwritesEveryValueLeavingNoStaleComponent() {
        var transfer = new VulkanDirectGlSink.BlitTransfer();
        VulkanDirectGlSink.facet$refillBlitTransfer(transfer, null, null, 1, 2, 3, true, 4);
        VulkanDirectGlSink.facet$refillBlitTransfer(transfer, null, null, 5, 6, 7, false, 8);
        assertTransfer(transfer, 5, 6, 7, false, 8);
    }

    @Test
    void theTwoSlotsStayIndependent() {
        var color = new VulkanDirectGlSink.BlitTransfer();
        var depthStencil = new VulkanDirectGlSink.BlitTransfer();
        VulkanDirectGlSink.facet$refillBlitTransfer(color, null, null, 1, 2, 3, true, 4);
        VulkanDirectGlSink.facet$refillBlitTransfer(depthStencil, null, null, 5, 6, 7, false, 8);
        // Filling the depth/stencil slot must not disturb the colour slot: the
        // colour values are still live when the depth/stencil fill happens,
        // exactly as in recordFramebufferBlit.
        assertTransfer(color, 1, 2, 3, true, 4);
        assertTransfer(depthStencil, 5, 6, 7, false, 8);
    }

    @Test
    void theIntoFormWritesOnlyThroughTheRefillHelperAfterItsChecks() throws IOException {
        String sink = source("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int intoAt = sink.indexOf("private boolean facet$blitTransferInto(");
        int intoEnd = sink.indexOf("private int formatFeatures(", intoAt);
        assertTrue(intoAt >= 0 && intoEnd > intoAt, "the into form must be found");
        String into = sink.substring(intoAt, intoEnd);
        assertEquals(1, into.split("facet\\$refillBlitTransfer\\(target", -1).length - 1,
                "the into form must write through the refill helper exactly once");
        assertFalse(into.contains("target.source =") || into.contains("target.aspects =")
                        || into.contains("target.copy =") || into.contains("target.filter ="),
                "the into form must not write scratch fields directly");
        assertTrue(into.indexOf("return false") >= 0
                        && into.indexOf("return false") < into.indexOf("facet$refillBlitTransfer(target"),
                "every rejection must return before the single write");
        assertFalse(into.contains("new BlitTransfer"),
                "the into form must not allocate a fresh transfer per blit");
    }

    @Test
    void recordFramebufferBlitFillsItsTwoScratchFieldsThroughTheIntoForm() throws IOException {
        String sink = source("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int blitAt = sink.indexOf("facet$blitTransferInto(this.blitColorScratch");
        int depthAt = sink.indexOf("facet$blitTransferInto(this.blitDepthStencilScratch");
        assertTrue(blitAt >= 0, "the colour transfer must fill the sink's colour scratch");
        assertTrue(depthAt > blitAt, "the depth/stencil transfer must fill the sink's second scratch");
        assertTrue(sink.contains("recordBlitTransfer(cmd, stack, hasColor ? this.blitColorScratch : null, region)"),
                "a rejected colour fill must record as the allocating form's null did");
        assertTrue(sink.contains(
                        "recordBlitTransfer(cmd, stack, hasDepthStencil ? this.blitDepthStencilScratch : null, region)"),
                "a rejected depth/stencil fill must record as the allocating form's null did");
    }
}
