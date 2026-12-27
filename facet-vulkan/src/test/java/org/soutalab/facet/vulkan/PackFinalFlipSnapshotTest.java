package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.vulkan.pack.PackFrameEnvironment;
import org.soutalab.facet.vulkan.pack.PackFrameEnvironmentSnapshot;
import org.soutalab.facet.vulkan.pack.PackWeatherFeed;

import java.lang.reflect.Field;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The direction of a shader pack's final pass, read from the pack worker's thread.
 *
 * <p>With the async presenter the main thread does not wait for the pack worker: it closes the frame's
 * recording, hands the borrowed present image back and moves on while the worker still records the final
 * pass. Asking the coordinator at that point answers for the wrong frame, and the pass was drawn upside
 * down into the present image - and saved that way for later frames. The snapshot the worker records from
 * has to carry the direction of its own frame.
 */
class PackFinalFlipSnapshotTest {

    private Object previousAuthority;

    private static Field field(String name) throws Exception {
        Field field = FrameCoordinator.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @BeforeEach
    void keepAuthority() throws Exception {
        this.previousAuthority = field("packWindowAuthority").get(null);
    }

    @AfterEach
    void restoreAuthority() throws Exception {
        field("packWindowAuthority").set(null, this.previousAuthority);
    }

    /** A coordinator with an open recording that draws in the given direction. */
    private static FrameCoordinator recording(long frameId, boolean flipped) throws Exception {
        FrameCoordinator frame = TestInstances.allocate(FrameCoordinator.class);
        field("mainTargetFlipLatch").set(frame, new FrameCoordinator.FlipLatch());
        frame.frameId = frameId;
        frame.mainTargetFlipLatch.latch(frameId, flipped);
        frame.frameBufferOpen = true;
        field("packWindowAuthority").set(null, frame);
        return frame;
    }

    @Test
    void theWorkerKeepsTheDirectionOfTheFrameItRecords() throws Exception {
        FrameCoordinator frame = recording(41L, true);
        PackFrameEnvironment live = new LiveEnvironment();
        assertTrue(live.swapchainTargetsFlipped(), "the open recording draws into the present image");
        PackFrameEnvironmentSnapshot packet = PackFrameEnvironmentSnapshot.copyOf(live);

        // The main thread moves on: recording closed, image handed back, next frame number.
        frame.frameBufferOpen = false;
        frame.frameId = 42L;

        AtomicReference<Boolean> onWorker = new AtomicReference<>();
        Thread worker = new Thread(() -> onWorker.set(packet.swapchainTargetsFlipped()));
        worker.start();
        worker.join();
        assertFalse(live.swapchainTargetsFlipped(), "a live read now answers for another frame");
        assertEquals(Boolean.TRUE, onWorker.get(), "the packet must keep its own frame's direction");
    }

    @Test
    void aFrameOnItsOwnImageStaysUprightWhenTheNextOneBorrows() throws Exception {
        FrameCoordinator frame = recording(7L, false);
        PackFrameEnvironmentSnapshot packet = PackFrameEnvironmentSnapshot.copyOf(new LiveEnvironment());

        frame.frameId = 8L;
        frame.mainTargetFlipLatch.latch(8L, true);

        assertTrue(new LiveEnvironment().swapchainTargetsFlipped());
        assertFalse(packet.swapchainTargetsFlipped());
    }

    /** The game's environment, reduced to what this test needs: it answers from the live frame. */
    private static final class LiveEnvironment implements PackFrameEnvironment {
        @Override public CameraPose mainCamera() { return null; }
        @Override public FrustumPlanes mainFrustum() { return null; }
        @Override public CameraPose shadowCamera() { return null; }
        @Override public FrustumPlanes shadowFrustum() { return null; }
        @Override public float shadowDistance() { return 0.0f; }
        @Override public ActiveRenderTargets swapchainTargets() { return null; }
        @Override public PackWeatherFeed.WeatherState weather() { return null; }
        @Override public Lane2Windows lane2() { return Lane2Windows.NONE; }
        @Override public Optional<ResolvedTexture> texture(String name) { return Optional.empty(); }
    }
}
