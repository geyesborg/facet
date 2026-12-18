package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next72 contract for {@code VulkanDirectGlSink.clipBlitRegion}'s axis
 * seat. The method runs on every framebuffer blit and it allocated a fresh
 * {@code BlitAxis} record for the X axis and another for the Y axis on every
 * call, only for {@code clipBlitRegion} itself to read the eight edges
 * synchronously while assembling the clipped region and discard both. The seat
 * now refills the sink's two axis scratches through
 * {@code facet$clipAxisInto}: the two scratches are allocated once for the
 * sink's life, and every later blit reuses them in place.
 * <p>
 * Two slots are part of the contract, not an accident: both axes are live at
 * once while the clipped region is assembled, so a single shared scratch would
 * have its X edges overwritten by the Y fill before they are read. The reuse
 * is equivalence-only: the sole production consumer stores nothing and reads
 * nothing after the producing call returns, so a refilled scratch is never
 * observed by a live reader, and the values it carries are exactly the values
 * a fresh record would have carried. A rejected axis leaves its scratch
 * untouched, matching the allocating form's null, and callers must not read a
 * scratch whose fill returned false. The execution tests drive the production
 * helper directly. One assertion set is a source pin, and says so per
 * AGENTS.md: that the clip itself routes through the two scratch
 * fields is a wiring shape no device-free execution can observe (the entry
 * point needs a live device), so the shape itself is the contract there.
 */
class BlitAxisScratchContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    private static void assertAxis(VulkanDirectGlSink.BlitAxis axis,
                                   int src0, int src1, int dst0, int dst1) {
        assertEquals(src0, axis.src0());
        assertEquals(src1, axis.src1());
        assertEquals(dst0, axis.dst0());
        assertEquals(dst1, axis.dst1());
    }

    @Test
    void anUnclippedAxisFillsAllFourEdges() {
        var axis = new VulkanDirectGlSink.BlitAxis();
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(axis, 0, 100, 100, 0, 100, 100));
        assertAxis(axis, 0, 100, 0, 100);
    }

    @Test
    void aSourceOverflowClipsBothSidesProportionally() {
        var axis = new VulkanDirectGlSink.BlitAxis();
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(axis, 0, 200, 100, 0, 200, 200));
        assertAxis(axis, 0, 100, 0, 100);
    }

    @Test
    void aNegativeSourceStartClipsToTheSourceEdge() {
        var axis = new VulkanDirectGlSink.BlitAxis();
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(axis, -50, 50, 100, 0, 100, 100));
        assertAxis(axis, 0, 50, 50, 100);
    }

    @Test
    void aFlippedAxisKeepsItsDirection() {
        var axis = new VulkanDirectGlSink.BlitAxis();
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(axis, 100, 0, 100, 0, 100, 100));
        assertAxis(axis, 100, 0, 0, 100);
    }

    @Test
    void rejectedAxesLeaveTheScratchUntouched() {
        var axis = new VulkanDirectGlSink.BlitAxis();
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(axis, 0, 100, 100, 0, 100, 100));
        // Zero extent on either side.
        assertFalse(VulkanDirectGlSink.facet$clipAxisInto(axis, 40, 40, 100, 0, 100, 100));
        assertFalse(VulkanDirectGlSink.facet$clipAxisInto(axis, 0, 100, 100, 60, 60, 100));
        // The source range lies entirely past its limit: empty intersection.
        assertFalse(VulkanDirectGlSink.facet$clipAxisInto(axis, 200, 300, 100, 0, 100, 100));
        // The clip point lands on a fractional destination texel edge.
        assertFalse(VulkanDirectGlSink.facet$clipAxisInto(axis, 0, 10, 5, 0, 7, 7));
        assertAxis(axis, 0, 100, 0, 100);
    }

    @Test
    void theTwoSlotsStayIndependentAndARefillOverwritesEveryEdge() {
        var x = new VulkanDirectGlSink.BlitAxis();
        var y = new VulkanDirectGlSink.BlitAxis();
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(x, 0, 100, 100, 0, 100, 100));
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(y, -50, 50, 100, 0, 100, 100));
        // Filling the Y slot must not disturb the X slot: the X edges are still
        // live when the Y fill happens, exactly as in clipBlitRegion.
        assertAxis(x, 0, 100, 0, 100);
        assertAxis(y, 0, 50, 50, 100);
        // A refill overwrites all four edges, leaving no stale component behind.
        assertTrue(VulkanDirectGlSink.facet$clipAxisInto(x, 100, 0, 100, 0, 100, 100));
        assertAxis(x, 100, 0, 0, 100);
        assertAxis(y, 0, 50, 50, 100);
    }

    @Test
    void theBlitRecordingFillsItsTwoScratchFieldsThroughTheIntoForm() throws IOException {
        // #1822 next74 reshaped the clip itself into facet$clipBlitRegionInto,
        // which takes the two axis scratches as parameters; the wiring pin now
        // sits on the recording entry point that passes the sink's fields in.
        String sink = source("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int blitAt = sink.indexOf("private void recordFramebufferBlit(");
        int blitEnd = sink.indexOf("private static FboRec mainFramebuffer(", blitAt);
        assertTrue(blitAt >= 0 && blitEnd > blitAt, "the blit recording method must be found");
        String blit = sink.substring(blitAt, blitEnd);
        assertTrue(blit.contains("facet$clipBlitRegionInto(region, this.blitAxisXScratch, this.blitAxisYScratch"),
                "the X axis must fill the sink's X scratch");
        assertTrue(blit.contains("this.blitAxisYScratch"),
                "the Y axis must fill the sink's Y scratch");
        assertFalse(blit.contains("new BlitAxis"),
                "the clip must not allocate a fresh axis per blit");
    }
}
