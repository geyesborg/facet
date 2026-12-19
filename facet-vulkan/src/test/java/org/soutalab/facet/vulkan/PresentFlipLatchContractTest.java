package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #2087 flip latch (seat analysis facet-2087seat-1219):
 * on the RTX 4080 the scene rendered vertically inverted with the wall culled
 * because the borrowed-present flip pair was read from two live reads at two
 * points of the frame - the adapter's viewport seat read its own funnel's
 * predicate at the pass bracket, the terrain frontend's front-face seat read
 * the authority coordinator's predicate at program bind - and a borrow
 * installed or released between the reads split the pair (negative-height
 * viewport without the inverted winding, so back-face culling ate the wall).
 *
 * <p>The execution half drives {@link FrameCoordinator.FlipLatch} directly:
 * the first resolver of a frame latches the live value, every later resolver
 * of the same frame receives the latched value even after the live predicate
 * flips, and a new frame id re-reads live.
 *
 * <p>The wiring half is a source-shape contract (the code's shape is the
 * contract, per the repository rule): the two seats only exist as wiring
 * inside device-bound recording paths, so no device-free call can execute
 * them; the pin is that both seats consume the one latch and neither seat
 * re-reads the live predicate for the flip.
 */
class PresentFlipLatchContractTest {

    @Test
    void firstResolveLatchesAndSameFrameReadsShareTheValue() {
        FrameCoordinator.FlipLatch latch = new FrameCoordinator.FlipLatch();
        AtomicBoolean live = new AtomicBoolean(true);
        assertTrue(latch.resolve(41L, live::get));
        // The borrow is released mid-frame (the async present worker's seat):
        // the second seat of the same frame must still see the latched value.
        live.set(false);
        assertTrue(latch.resolve(41L, live::get));
        assertEquals(41L, latch.armedFrameId());
    }

    @Test
    void unborrowedFrameStaysUnflippedEvenIfBorrowArrivesMidFrame() {
        FrameCoordinator.FlipLatch latch = new FrameCoordinator.FlipLatch();
        AtomicBoolean live = new AtomicBoolean(false);
        assertFalse(latch.resolve(7L, live::get));
        live.set(true);
        assertFalse(latch.resolve(7L, live::get));
    }

    @Test
    void newFrameReReadsLive() {
        FrameCoordinator.FlipLatch latch = new FrameCoordinator.FlipLatch();
        AtomicBoolean live = new AtomicBoolean(true);
        assertTrue(latch.resolve(1L, live::get));
        live.set(false);
        assertFalse(latch.resolve(2L, live::get));
        assertEquals(2L, latch.armedFrameId());
    }

    @Test
    void liveReadRunsOncePerFrame() {
        FrameCoordinator.FlipLatch latch = new FrameCoordinator.FlipLatch();
        AtomicInteger reads = new AtomicInteger();
        java.util.function.BooleanSupplier counting = () -> {
            reads.incrementAndGet();
            return true;
        };
        latch.resolve(9L, counting);
        latch.resolve(9L, counting);
        latch.resolve(9L, counting);
        assertEquals(1, reads.get());
        latch.resolve(10L, counting);
        assertEquals(2, reads.get());
    }

    @Test
    void latchStartsUnarmed() {
        assertEquals(Long.MIN_VALUE, new FrameCoordinator.FlipLatch().armedFrameId());
    }

    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String LANE1 =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";
    private static final String COORDINATOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java";
    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";
    private static final String LANE2 =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String PACK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java";
    private static final String DYNAMIC_RENDERING =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/hal/VulkanDynamicRendering.java";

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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    @Test
    void coordinatorPublishesTheLatch() throws IOException {
        String coordinator = read(COORDINATOR);
        assertTrue(coordinator.contains("mainTargetFlipLatch.resolve(this.frameId, this::mainTargetBorrowed)"),
                "the latch must resolve against the coordinator's own frame id and live predicate");
        assertTrue(coordinator.contains("public static boolean mainTargetFlipLatchedAny()"),
                "the far seats' latched read must exist");
    }

    @Test
    void viewportSeatsConsumeTheLatch() throws IOException {
        String adapter = read(ADAPTER);
        assertEquals(3, countOccurrences(adapter, "this.frameCoordinator.mainTargetFlipLatched()"),
                "both terrain pass brackets and the Lane 4 pre-pass must consume the latched flip");
        assertFalse(adapter.contains("facet$mainTargetPresentBorrowLive())"),
                "no adapter seat may call the live borrow read after the #2087 fix");
    }

    @Test
    void frontFaceSeatsConsumeTheLatch() throws IOException {
        String lane1 = read(LANE1);
        assertEquals(3, countOccurrences(lane1, "FrameCoordinator.mainTargetFlipLatchedAny()"),
                "both front-face seats (inline bind and worker packet build) and the Hi-Z "
                        + "sourceYFlipped seat must consume the latch");
        assertFalse(lane1.contains("FrameCoordinator.mainTargetBorrowedAny()"),
                "no Lane 1 seat may re-read the live borrow predicate after the #2087 fix");
    }

    @Test
    void hiZSourceFlipConsumesTheLatchNotTheLiveBorrow() throws IOException {
        // #2087 follow-up (facet-2087fix-1219): PR #2093 latched the viewport
        // and front-face seats, but the Hi-Z pyramid's sourceYFlipped kept
        // sampling the live borrow at pyramid-build time. The pyramid reduces
        // the depth the frame rendered under the latched flip, so a borrow
        // transition between the terrain record and the build made the next
        // frame's cull read mirrored depth - the wall-culling half of #2087
        // that survived the latch on the RTX 4080 acceptance leg. The pin is
        // source shape because the seat only exists inside a device-bound
        // recording path, like the seats above.
        String lane1 = read(LANE1);
        assertFalse(lane1.contains("hasLivePresentBorrow()"),
                "no Lane 1 seat may read the live borrow predicate for a flip decision");
        assertTrue(lane1.contains("boolean sourceYFlipped = !packSource\n"
                        + "                && FrameCoordinator.mainTargetFlipLatchedAny();"),
                "the Hi-Z sourceYFlipped seat must consume the frame's latched flip");
    }

    @Test
    void sinkFlipSeatsConsumeTheLatch() throws IOException {
        // #2271 (facet-2271triage-1219): the DirectGL sink kept deciding every
        // main-target flip from the live borrow - the dynamic-state viewport,
        // the clear-rectangle Y conversion, the blit row-order decision and the
        // census front-face reads - so a guest-GL draw (the first-person hand,
        // clouds) could flip against the latched terrain pair mid-frame. The
        // pin is source shape because these seats only exist inside
        // device-bound recording paths, like the seats above.
        String sink = read(SINK);
        assertFalse(sink.contains("FrameCoordinator.mainTargetBorrowedAny()"),
                "no sink seat may re-read the live borrow predicate for a flip decision");
        assertEquals(7, countOccurrences(sink, "FrameCoordinator.mainTargetFlipLatchedAny()"),
                "every sink flip seat (dynamic state, census x3, clear, blit x2) must consume the latch");
    }

    @Test
    void lane2FlipSeatsConsumeTheLatch() throws IOException {
        // #2271: Lane 2's facet$currentTargetFlipped() and the HUD composite
        // display-order seats read the target's live borrow, so an immediate-
        // mode window could take the opposite orientation from the latched
        // pair in the same frame. Image-identity reads (readback, borrow
        // materialisation) are not flip decisions and stay live.
        String lane2 = read(LANE2);
        assertTrue(lane2.contains("return target != null && FrameCoordinator.mainTargetFlipLatchedAny();"),
                "facet$currentTargetFlipped() must consume the frame's latched flip");
        assertEquals(7, countOccurrences(lane2, "FrameCoordinator.mainTargetFlipLatchedAny()"),
                "the current-target predicate and all six HUD composite display-order seats "
                        + "must consume the latch");
    }

    @Test
    void packFlipSeatsConsumeTheLatch() throws IOException {
        // #2271: the pack final-pass present flip read the live borrow, and
        // the two snapshot-less fallbacks (depth seed, fullscreen chain) fell
        // back to a live read when no PackDepthSeedSnapshot was seated.
        String pack = read(PACK);
        assertFalse(pack.contains("mainTargetBorrowedAny()"),
                "no pack seat may re-read the live borrow predicate for a flip decision");
        assertEquals(3, countOccurrences(pack, "mainTargetFlipLatchedAny()"),
                "the final-pass flip and both snapshot fallbacks must consume the latch");
    }

    @Test
    void funnelViewportFollowsTheLatchForBorrowedWindows() throws IOException {
        // #2271: VulkanDynamicRendering.beginRendering reset every funnel
        // window to an unconditional positive-height viewport (the #1494
        // Band B form), so a borrowed-image window that never re-issues its
        // own viewport rendered unflipped against the latched seats, and the
        // positive value persisted into later windows. The funnel must take
        // the latched form for borrowed windows and stay positive for owned
        // ones (the borrowed-view guard).
        String funnel = read(DYNAMIC_RENDERING);
        assertTrue(funnel.contains("FrameCoordinator.mainTargetFlipLatchedAny()"),
                "the funnel viewport must consume the frame's latched flip");
        assertTrue(funnel.contains("FrameCoordinator.facet$isBorrowedColorView("),
                "the funnel flip must be guarded to windows over the borrowed image");
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
