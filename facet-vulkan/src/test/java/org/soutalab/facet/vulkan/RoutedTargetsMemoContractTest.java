package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.ActiveRenderTargets.RenderTargetView;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next75 contract for {@code VulkanDirectGlSink.effectiveTargets}'
 * routed-targets seat. {@code effectiveTargets} runs on every draw and every
 * clear on a guest framebuffer, and {@code routedTargets} paid a view array,
 * its immutable list wrapper and the {@code ActiveRenderTargets} record on
 * every call, for consumers that read the values synchronously and retain
 * nothing. The seat now resolves through the framebuffer's one-slot {@code
 * RoutedTargetsMemo}: while the points record and the routing array are the
 * very objects the memo was built from, the memoised record is replayed with
 * no allocation at all.
 * <p>
 * The reuse is equivalence-only. A framebuffer's points and routing are only
 * ever replaced wholesale - {@code targets} is assigned a fresh record at
 * creation and at the external-attachment refresh, and {@code drawRouting} is
 * assigned a fresh clone by {@code setDrawBuffers} - and neither is mutated
 * in place, so identical references carry identical values and any change
 * arrives as a new reference that misses the memo and recomputes. The routed
 * record is deeply immutable, the side-framebuffer draw path records at once
 * (a side draw is never held) and the framebuffer clear records inside its
 * own call, so no live reader can observe a later framebuffer state through
 * a replayed record. An unsatisfied routing memoises as null, the refusal
 * the allocating form returned on every call.
 * <p>
 * The execution tests drive the production memo directly. The remaining
 * assertions are source pins, and say so per AGENTS.md: that {@code
 * effectiveTargets} itself routes through the framebuffer's memo is a wiring
 * shape no device-free execution can observe (the entry points need a live
 * device), so the shape itself is the contract there.
 */
class RoutedTargetsMemoContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    private static RenderTargetView view(long handle, int format) {
        return new RenderTargetView(handle, format,
                ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE);
    }

    private static ActiveRenderTargets points() {
        return new ActiveRenderTargets(
                List.of(view(11L, 44), view(22L, 97)), view(33L, 130), 64, 32);
    }

    @Test
    void firstResolveBuildsTheRoutedRecord() {
        var memo = new VulkanDirectGlSink.RoutedTargetsMemo();
        ActiveRenderTargets points = points();
        int[] routing = {1, -1, 0};

        ActiveRenderTargets routed = memo.resolve(points, routing);

        assertEquals(VulkanDirectGlSink.routedTargets(points, routing), routed);
        assertEquals(List.of(view(22L, 97),
                        new RenderTargetView(0L, 0, ActiveRenderTargets.LoadOp.LOAD,
                                ActiveRenderTargets.StoreOp.STORE),
                        view(11L, 44)),
                routed.colorAttachments());
        assertEquals(view(33L, 130), routed.depthAttachment());
    }

    @Test
    void sameReferencesReplayTheMemoisedRecord() {
        var memo = new VulkanDirectGlSink.RoutedTargetsMemo();
        ActiveRenderTargets points = points();
        int[] routing = {0, 1};

        ActiveRenderTargets first = memo.resolve(points, routing);
        ActiveRenderTargets second = memo.resolve(points, routing);

        assertSame(first, second);
    }

    @Test
    void equalValuesUnderNewReferencesRecompute() {
        var memo = new VulkanDirectGlSink.RoutedTargetsMemo();
        ActiveRenderTargets points = points();
        int[] routing = {0, 1};
        ActiveRenderTargets first = memo.resolve(points, routing);

        // setDrawBuffers assigns a fresh clone even for an unchanged routing,
        // and the refresh assigns a fresh points record: both must miss the
        // memo and rebuild an equal record rather than replay a stale one.
        ActiveRenderTargets rerouted = memo.resolve(points, new int[] {0, 1});
        assertNotSame(first, rerouted);
        assertEquals(first, rerouted);

        ActiveRenderTargets repointed = memo.resolve(points(), routing);
        assertNotSame(rerouted, repointed);
        assertEquals(rerouted, repointed);
    }

    @Test
    void changedRoutingRecomputesWithTheNewMapping() {
        var memo = new VulkanDirectGlSink.RoutedTargetsMemo();
        ActiveRenderTargets points = points();
        memo.resolve(points, new int[] {0, 1});

        ActiveRenderTargets swapped = memo.resolve(points, new int[] {1, 0});

        assertEquals(List.of(view(22L, 97), view(11L, 44)), swapped.colorAttachments());
    }

    @Test
    void changedPointsRecomputeWithTheNewViews() {
        var memo = new VulkanDirectGlSink.RoutedTargetsMemo();
        int[] routing = {0};
        memo.resolve(points(), routing);

        ActiveRenderTargets other = new ActiveRenderTargets(
                List.of(view(44L, 44), view(22L, 97)), view(33L, 130), 64, 32);
        ActiveRenderTargets resolved = memo.resolve(other, routing);

        assertEquals(List.of(view(44L, 44)), resolved.colorAttachments());
    }

    @Test
    void unsatisfiedRoutingMemoisesAsNullAndRecovers() {
        var memo = new VulkanDirectGlSink.RoutedTargetsMemo();
        ActiveRenderTargets points = points();
        int[] bad = {5};

        assertNull(memo.resolve(points, bad));
        assertNull(memo.resolve(points, bad));

        int[] goodRouting = {0};
        ActiveRenderTargets good = memo.resolve(points, goodRouting);
        assertEquals(List.of(view(11L, 44)), good.colorAttachments());
        assertSame(good, memo.resolve(points, goodRouting));
    }

    @Test
    void emptyRoutingResolvesToAnEmptyColourList() {
        var memo = new VulkanDirectGlSink.RoutedTargetsMemo();
        ActiveRenderTargets points = points();
        int[] routing = {};

        ActiveRenderTargets routed = memo.resolve(points, routing);

        assertTrue(routed.colorAttachments().isEmpty());
        assertSame(routed, memo.resolve(points, routing));
    }

    @Test
    void effectiveTargetsRoutesThroughTheFramebufferMemo() throws IOException {
        // Source pin (see header): the wiring shape is the contract here.
        String sink = source("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        assertTrue(sink.contains(
                "return fbo.routedTargetsMemo.resolve(fbo.targets, fbo.drawRouting);"));
        assertTrue(sink.contains(
                "final RoutedTargetsMemo routedTargetsMemo = new RoutedTargetsMemo();"));
    }
}
