package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The frame begin drops a parked depth-only main clear only when it was parked before the last present (#1542's
 * leftover); a clear parked after it belongs to the frame being opened and is kept.
 * <p>
 * Measured on main 64f6db5e6 (RTX 4080, 854x480, Xaero's World Map open, then back to the main menu): on a screen with
 * no world the game clears depth before anything opens the frame, the native panorama opens it, and the frame begin
 * dropped that clear every frame. The menu's buttons then failed the depth test wherever the World Map had drawn its
 * controls.
 */
class FrameBeginDeferredClearContractTest {

    @Test
    void clearParkedAfterTheLastPresentIsKept() throws ReflectiveOperationException {
        FrameCoordinator coordinator = coordinatorWithParkedClear(7, 7);

        coordinator.pickFrameTemplate(false);

        assertNotNull(coordinator.funnel.deferredMainPreClear,
                "a clear parked after the last present is this frame's and must reach its first draw");
        assertEquals(0L, coordinator.funnel.deferredDepthClearsDroppedAtFrameBegin);
    }

    @Test
    void clearParkedBeforeTheLastPresentIsDropped() throws ReflectiveOperationException {
        FrameCoordinator coordinator = coordinatorWithParkedClear(6, 7);

        coordinator.pickFrameTemplate(false);

        assertNull(coordinator.funnel.deferredMainPreClear,
                "a clear left over from the previous frame must not cross the frame boundary (#1542)");
        assertEquals(1L, coordinator.funnel.deferredDepthClearsDroppedAtFrameBegin);
    }

    private static FrameCoordinator coordinatorWithParkedClear(int parkedAtPresent, int presentNow)
            throws ReflectiveOperationException {
        Lane2ImmediateRecorder funnel = new Lane2ImmediateRecorder(null, null, null);
        funnel.facet$presentCount = presentNow;
        funnel.deferredMainPreClear = new QueuedClear(0x100, new float[4], 1.0D);
        try {
            Field stamp = Lane2ImmediateRecorder.class.getDeclaredField("deferredMainPreClearPresent");
            stamp.setInt(funnel, parkedAtPresent);
        } catch (NoSuchFieldException absent) {
            // The build before the fix has no stamp: the clear is parked without one.
        }
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.funnel = funnel;
        return coordinator;
    }
}
