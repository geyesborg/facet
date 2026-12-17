package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The frame's colour clear with Advanced Rocketry's sky. The game clears the main framebuffer, the mod draws its sky
 * through the direct-GL path before any Lane 2 window has recorded that clear, and the depth-only clear after the sky
 * then took the whole pending mask with it: the colour clear was never recorded, and what earlier frames had drawn
 * below the horizon stayed in the picture.
 */
class WaitingMainClearTest {

    @Test
    void borrowedMainNeedsAttachmentLayoutEvenWithoutWaitingClear() {
        assertTrue(FrameCoordinator.needsBorrowAcquire(true, org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED));
        assertTrue(FrameCoordinator.needsBorrowAcquire(true,
                org.lwjgl.vulkan.KHRSwapchain.VK_IMAGE_LAYOUT_PRESENT_SRC_KHR));
        assertFalse(FrameCoordinator.needsBorrowAcquire(true, GllessFrameTarget.COLOR_RENDER_LAYOUT));
        assertFalse(FrameCoordinator.needsBorrowAcquire(false, org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED));
    }

    private static final int COLOUR = 0x4000;
    private static final int DEPTH = 0x0100;
    private static final long MAIN = 7L;

    private final FramebufferClearState clears = FramebufferClearState.current();

    @BeforeEach
    @AfterEach
    void nothingPending() {
        this.clears.consumePending();
    }

    @Test
    void aCarriedDepthClearLeavesTheEarlierColourClearOwed() throws ReflectiveOperationException {
        Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
        GlsmFrameState frameState = new GlsmFrameState();
        Field state = Lane2ImmediateRecorder.class.getDeclaredField("glsmFrameState");
        state.setAccessible(true);
        state.set(recorder, frameState);

        this.clears.issue(COLOUR | DEPTH, 15, true);
        frameState.clearState().reserveCarried(DEPTH, new float[4], 1.0D, 15, MAIN, 0xF);
        this.clears.issue(DEPTH, 15, true);
        assertTrue(recorder.facet$takeCarriedMainClear(DEPTH), "the queue carries the depth clear");
        assertEquals(COLOUR, this.clears.pendingMask(), "and only the depth clear");

        frameState.clearState().reserveCarried(COLOUR | DEPTH, new float[4], 1.0D, 15, MAIN, 0xF);
        this.clears.issue(COLOUR | DEPTH, 15, true);
        assertTrue(recorder.facet$takeCarriedMainClear(COLOUR | DEPTH));
        assertFalse(this.clears.hasPending(), "a carried clear of both buffers leaves nothing to apply twice");
    }

    @Test
    void theFrameImageKnowsWhichClearsAreItsOwn() throws ReflectiveOperationException {
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        GlsmFrameState frameState = new GlsmFrameState();
        target.facet$attachGlsmFrameState(frameState, () -> MAIN);
        assertFalse(target.mainClearWaiting());

        this.clears.issue(COLOUR, 3, false);
        assertFalse(target.mainClearWaiting(), "another framebuffer's clear is not this image's");
        this.clears.consumePending();
        this.clears.issue(COLOUR, 15, true);
        assertTrue(target.mainClearWaiting());
        this.clears.consumePending();

        frameState.clearState().latch(MAIN, COLOUR, 0F, 0F, 0F, 1F, 1.0D, 15, 0xF);
        assertTrue(target.mainClearWaiting(), "a clear latched at a framebuffer change is still waiting");
    }

    /** Structural: the clear records barriers, so it has to come before the sink joins or opens its instance. */
    @Test
    void theSinkAppliesTheWaitingClearBeforeItJoinsOrOpensItsInstance() throws IOException {
        String source = Files.readString(source("VulkanDirectGlSink.java"));
        int start = source.indexOf("private void ensureMainRendering(");
        String body = source.substring(start, source.indexOf("\n    }", start));
        int apply = body.indexOf("FrameCoordinator.applyWaitingMainClearAny(cmd)");
        assertTrue(apply >= 0 && apply < body.indexOf("this.openMainCmd == cmd"), body);
    }

    private static Path source(String name) {
        Path inModule = Paths.get("src/main/java/org/soutalab/facet/vulkan", name);
        return Files.exists(inModule) ? inModule : Paths.get("facet-vulkan").resolve(inModule);
    }
}
