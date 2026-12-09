package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for final-form Step 3 (self-composite cancellation): while the main frame target holds a live
 * present borrow, the frame's draws already land in the swapchain image itself, so the game loop's closing
 * {@code Framebuffer.framebufferRender} can only composite the main image onto itself - a draw the
 * compositor already refuses downstream. The {@code facet.vulkan.skipSelfCompositeBlit} probe lets the
 * mixin seat skip issuing the call at all. With the probe off, or without a live borrow, the redirect must
 * stay the plain timing wrapper it was before Step 3, and the compositor's own refusal must stay in place:
 * the bypass is an optimisation of a draw that was already a no-op, never a behaviour change.
 * <p>
 * The mixin lives in :forge122 and binds at runtime, so the gate is pinned by source shape across the
 * three files that form it - the same treatment the other cross-module contracts in this suite use.
 */
class SelfBlitBypassGateTest {

    private static final String MIXIN =
            "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/MinecraftMixin.java";
    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String COMPOSITOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/NativeFramebufferCompositor.java";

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
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    @Test
    void bypassIsProbeGatedAndBorrowGated() throws IOException {
        String mixin = read(MIXIN);
        assertFalse(mixin.contains("probeBool(\"facet.vulkan.skipSelfCompositeBlit\")"),
                "the cancellation is gated by its own probe, default on since final-form Step 1");
        assertTrue(mixin.contains("SKIP_SELF_COMPOSITE_BLIT && facet$mainPresentBorrowLive()"),
                "both the probe and a live borrow are required - either alone keeps the call");
    }

    @Test
    void ungatedPathStillIssuesTheCompositeInsideTheTimingBracket() throws IOException {
        String mixin = read(MIXIN);
        int redirect = mixin.indexOf("private void facet$timedFramebufferRender");
        assertTrue(redirect >= 0, "the runGameLoop framebufferRender redirect must exist");
        String body = mixin.substring(redirect, redirect + 2400);
        assertTrue(body.contains("fb.framebufferRender(width, height);"),
                "the ordinary path still issues the composite");
        assertTrue(body.contains("GameLoopTiming.blitStarted();")
                && body.contains("GameLoopTiming.blitEnded();"),
                "the timing bracket wraps both the issued and the cancelled call");
    }

    @Test
    void borrowReadComesFromTheFrameTarget() throws IOException {
        String adapter = read(ADAPTER);
        int method = adapter.indexOf("public boolean facet$mainTargetPresentBorrowLive()");
        assertTrue(method >= 0, "the adapter must expose the borrow read for the mixin");
        String body = adapter.substring(method, method + 400);
        assertTrue(body.contains("this.funnel.frameTarget instanceof GllessFrameTarget target"),
                "the read goes through the funnel's frame target");
        assertTrue(body.contains("target.hasLivePresentBorrow()"),
                "and asks the target whether its present borrow is live");
    }

    @Test
    void compositorSelfCopyRefusalStaysAsTheDownstreamGuarantee() throws IOException {
        String compositor = read(COMPOSITOR);
        assertTrue(compositor.contains("this.selfCopiesSkipped++;"),
                "the compositor still refuses a main-to-main composite itself: the mixin bypass only "
                        + "removes the cost of issuing a call whose draw was already refused");
    }
}
