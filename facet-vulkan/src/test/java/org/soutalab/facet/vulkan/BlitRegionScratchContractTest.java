package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlitRegion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next74 contract for {@code VulkanDirectGlSink.recordFramebufferBlit}'s
 * region seat. The recording clipped the requested region into a fresh {@code
 * BlitRegion} record on every framebuffer blit - and, on the borrowed-side path,
 * flipped that into a second fresh record - only for the transfer conversion and
 * recording to read the ten values synchronously and discard them. The seat now
 * refills the sink's one {@code BlitRegionScratch} through
 * {@code facet$clipBlitRegionInto} (and {@code facet$flipBlitRegionYInto} when the
 * flip applies): the scratch is allocated once for the sink's life, and every
 * later blit reuses it in place.
 * <p>
 * One slot is part of the contract, not an accident: exactly one clipped region
 * is live at a time inside the recording call, unlike the two transfers and the
 * two axes, which are live in pairs. The reuse is equivalence-only: the sole
 * production consumer stores nothing and reads nothing after the recording call
 * returns, so a refilled scratch is never observed by a live reader, and the
 * values it carries are exactly the values a fresh record would have carried. A
 * rejected clip leaves the scratch untouched, matching the allocating form's
 * null, and callers must not read a scratch whose fill returned false: the into
 * form runs both axis clips before its single write, which goes through
 * {@code facet$refillBlitRegion} and overwrites all ten values at once. The
 * requested record at the framebuffer-ops boundary is untouched - it belongs to
 * the caller, not to this seat.
 * <p>
 * The execution tests drive the production helpers directly. The remaining
 * assertions are source pins, and say so per AGENTS.md: that the into form
 * writes only through the refill helper, after its clips, and that {@code
 * recordFramebufferBlit} routes through the sink's scratch field are wiring
 * shapes no device-free execution can observe (the entry point needs a live
 * device), so the shape itself is the contract there.
 */
class BlitRegionScratchContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    private static void assertRegion(VulkanDirectGlSink.BlitRegionScratch region,
                                     int srcX0, int srcY0, int srcX1, int srcY1,
                                     int dstX0, int dstY0, int dstX1, int dstY1,
                                     int aspectMask, boolean linearFilter) {
        assertEquals(srcX0, region.srcX0());
        assertEquals(srcY0, region.srcY0());
        assertEquals(srcX1, region.srcX1());
        assertEquals(srcY1, region.srcY1());
        assertEquals(dstX0, region.dstX0());
        assertEquals(dstY0, region.dstY0());
        assertEquals(dstX1, region.dstX1());
        assertEquals(dstY1, region.dstY1());
        assertEquals(aspectMask, region.aspectMask());
        assertEquals(linearFilter, region.linearFilter());
    }

    private static ActiveRenderTargets targets(int width, int height) {
        return new ActiveRenderTargets(List.of(), null, width, height);
    }

    @Test
    void aRefillWritesAllTenValues() {
        var region = new VulkanDirectGlSink.BlitRegionScratch();
        VulkanDirectGlSink.facet$refillBlitRegion(region, 1, 2, 3, 4, 5, 6, 7, 8, 9, true);
        assertRegion(region, 1, 2, 3, 4, 5, 6, 7, 8, 9, true);
    }

    @Test
    void aRefillOverwritesEveryValueLeavingNoStaleComponent() {
        var region = new VulkanDirectGlSink.BlitRegionScratch();
        VulkanDirectGlSink.facet$refillBlitRegion(region, 1, 2, 3, 4, 5, 6, 7, 8, 9, true);
        VulkanDirectGlSink.facet$refillBlitRegion(region, 10, 20, 30, 40, 50, 60, 70, 80, 90, false);
        assertRegion(region, 10, 20, 30, 40, 50, 60, 70, 80, 90, false);
    }

    @Test
    void anUnclippedRegionClipsIntoTheScratchUnchanged() {
        var region = new VulkanDirectGlSink.BlitRegionScratch();
        var x = new VulkanDirectGlSink.BlitAxis();
        var y = new VulkanDirectGlSink.BlitAxis();
        var requested = new BlitRegion(0, 0, 100, 50, 0, 0, 100, 50, 1, true);
        assertTrue(VulkanDirectGlSink.facet$clipBlitRegionInto(region, x, y, requested,
                targets(100, 50), targets(100, 50)));
        assertRegion(region, 0, 0, 100, 50, 0, 0, 100, 50, 1, true);
    }

    @Test
    void anOverflowingRegionClipsProportionallyIntoTheScratch() {
        var region = new VulkanDirectGlSink.BlitRegionScratch();
        var x = new VulkanDirectGlSink.BlitAxis();
        var y = new VulkanDirectGlSink.BlitAxis();
        var requested = new BlitRegion(0, 0, 200, 50, 0, 0, 200, 50, 1, false);
        assertTrue(VulkanDirectGlSink.facet$clipBlitRegionInto(region, x, y, requested,
                targets(100, 50), targets(200, 50)));
        assertRegion(region, 0, 0, 100, 50, 0, 0, 100, 50, 1, false);
    }

    @Test
    void aRejectedClipLeavesTheScratchUntouched() {
        var region = new VulkanDirectGlSink.BlitRegionScratch();
        var x = new VulkanDirectGlSink.BlitAxis();
        var y = new VulkanDirectGlSink.BlitAxis();
        VulkanDirectGlSink.facet$refillBlitRegion(region, 1, 2, 3, 4, 5, 6, 7, 8, 9, true);
        // Zero extent on the X axis: the allocating form returned null here.
        var zeroExtent = new BlitRegion(40, 0, 40, 50, 0, 0, 100, 50, 1, false);
        assertFalse(VulkanDirectGlSink.facet$clipBlitRegionInto(region, x, y, zeroExtent,
                targets(100, 50), targets(100, 50)));
        assertRegion(region, 1, 2, 3, 4, 5, 6, 7, 8, 9, true);
        // The Y axis survives only past the X clip: a Y rejection must still
        // leave the scratch untouched, because the write happens after both clips.
        var yRejected = new BlitRegion(0, 200, 100, 300, 0, 0, 100, 50, 1, false);
        assertFalse(VulkanDirectGlSink.facet$clipBlitRegionInto(region, x, y, yRejected,
                targets(100, 50), targets(100, 50)));
        assertRegion(region, 1, 2, 3, 4, 5, 6, 7, 8, 9, true);
    }

    @Test
    void theInPlaceFlipMatchesTheAllocatingForm() {
        var requested = new BlitRegion(10, 100, 90, 300, 20, 40, 80, 240, 1, true);
        boolean[][] sides = {{false, false}, {true, false}, {false, true}, {true, true}};
        for (boolean[] side : sides) {
            BlitRegion expected = VulkanDirectGlSink.facet$flipBlitRegionY(requested, side[0], side[1], 1080, 720);
            var region = new VulkanDirectGlSink.BlitRegionScratch();
            VulkanDirectGlSink.facet$refillBlitRegion(region, requested.srcX0(), requested.srcY0(),
                    requested.srcX1(), requested.srcY1(), requested.dstX0(), requested.dstY0(),
                    requested.dstX1(), requested.dstY1(), requested.aspectMask(), requested.linearFilter());
            VulkanDirectGlSink.facet$flipBlitRegionYInto(region, side[0], side[1], 1080, 720);
            assertRegion(region, expected.srcX0(), expected.srcY0(), expected.srcX1(), expected.srcY1(),
                    expected.dstX0(), expected.dstY0(), expected.dstX1(), expected.dstY1(),
                    expected.aspectMask(), expected.linearFilter());
        }
    }

    @Test
    void theClipIntoFormWritesOnlyThroughTheRefillHelperAfterBothClips() throws IOException {
        String sink = source("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int intoAt = sink.indexOf("static boolean facet$clipBlitRegionInto(");
        int intoEnd = sink.indexOf("static final class BlitRegionScratch", intoAt);
        assertTrue(intoAt >= 0 && intoEnd > intoAt, "the clip into form must be found");
        String into = sink.substring(intoAt, intoEnd);
        assertEquals(1, into.split("facet\\$refillBlitRegion\\(target", -1).length - 1,
                "the into form must write through the refill helper exactly once");
        assertFalse(into.contains("target.srcX0 =") || into.contains("target.aspectMask =")
                        || into.contains("target.linearFilter ="),
                "the into form must not write scratch fields directly");
        assertTrue(into.indexOf("return false") >= 0
                        && into.indexOf("return false") < into.indexOf("facet$refillBlitRegion(target"),
                "every rejection must return before the single write");
        assertFalse(into.contains("new BlitRegion"),
                "the into form must not allocate a fresh region per blit");
    }

    @Test
    void recordFramebufferBlitRoutesThroughTheSinkScratch() throws IOException {
        String sink = source("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int blitAt = sink.indexOf("private void recordFramebufferBlit(");
        int blitEnd = sink.indexOf("private static FboRec mainFramebuffer(", blitAt);
        assertTrue(blitAt >= 0 && blitEnd > blitAt, "the blit recording method must be found");
        String blit = sink.substring(blitAt, blitEnd);
        assertTrue(blit.contains("BlitRegionScratch region = this.blitRegionScratch"),
                "the recording must clip into the sink's region scratch");
        assertTrue(blit.contains("facet$flipBlitRegionYInto(region,"),
                "the borrowed-side flip must run in place on the scratch");
        assertFalse(blit.contains("new BlitRegion("),
                "the recording must not allocate a fresh region per blit");
        assertFalse(blit.contains("facet$flipBlitRegionY(region"),
                "the recording must not route through the allocating flip form");
    }
}
