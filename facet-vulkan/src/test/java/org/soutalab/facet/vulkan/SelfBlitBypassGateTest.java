package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

    // ---- Documented structural exceptions -------------------
    // The mixin seats below bind at runtime inside a running game, so no CPU instance can drive
    // them; they remain source pins. The downstream guarantee they rely on is executed above.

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
        // 3000 since q-facet-v040-1774: the redirect's head now also opens
        // the glue blit-head bracket (a no-op while the tail instrument is
        // unarmed), which lengthens the head without changing the guarantee
        // pinned here.
        String body = mixin.substring(redirect, redirect + 3000);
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

    // ---- Execution tests: the downstream guarantee itself -------------------------

    /**
     * The compositor's refusal paths are CPU logic in front of any device work - they read the
     * target registry, count, print and return or throw before a single Vulkan call - so the
     * guarantee the mixin bypass relies on is executed here, not just pinned: a main-to-main
     * composite is refused and counted, a degenerate composite is dropped silently, and a
     * native-less source is refused with its print before the throw.
     */
    @Test
    void theCompositorRefusesAMainToMainCompositeItself() throws ReflectiveOperationException {
        NativeFramebufferCompositor compositor = compositor();

        compositor.submit(0L, true, 5, 100, 100, 128, 128, 854, 480, true);

        assertEquals(1L, counter(compositor, "selfCopiesSkipped"),
                "the compositor still refuses a main-to-main composite itself: the mixin bypass only "
                        + "removes the cost of issuing a call whose draw was already refused");
        assertTrue(compositor.describe().contains("nativeSelfCopiesSkipped=1"),
                "the refusal is counted into the verify line: " + compositor.describe());
    }

    @Test
    void aDegenerateCompositeDropsSilently() throws ReflectiveOperationException {
        NativeFramebufferCompositor compositor = compositor();

        compositor.submit(0L, false, 5, 100, 100, 128, 128, 0, 480, true);
        compositor.submit(0L, false, 5, 100, 100, 128, 128, 854, -1, true);

        assertEquals(0L, counter(compositor, "selfCopiesSkipped"));
        assertEquals(0L, counter(compositor, "compositeRefusals"));
    }

    @Test
    void aNativelessSourceIsCountedPrintedAndThrown() throws ReflectiveOperationException {
        NativeFramebufferCompositor compositor = compositor();

        java.io.PrintStream saved = System.out;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(captured));
        IllegalArgumentException thrown = null;
        try {
            compositor.submit(0xA11CE, false, 0, 100, 100, 128, 128, 854, 480, true);
        } catch (IllegalArgumentException e) {
            thrown = e;
        } finally {
            System.setOut(saved);
        }

        assertTrue(thrown != null, "the refusal still propagates as before");
        assertEquals(1L, counter(compositor, "compositeRefusals"),
                "a refusal like the material one, not a silent throw: counted");
        assertTrue(captured.toString().contains("FACET_COMPOSITE_REFUSED texture=0")
                        && captured.toString().contains("sourceIsMain=false"),
                "printed under the same event name before the exception: " + captured);
        assertTrue(compositor.describe().contains("nativeCompositeRefusals=1"),
                "the refusal rides the verify line: " + compositor.describe());
    }

    private static NativeFramebufferCompositor compositor() throws ReflectiveOperationException {
        Lane2ImmediateRecorder backend = TestInstances.allocate(Lane2ImmediateRecorder.class);
        java.lang.reflect.Field registryField = Lane2ImmediateRecorder.class.getDeclaredField("targetRegistry");
        registryField.setAccessible(true);
        registryField.set(backend, new RenderTargetRegistry());
        return new NativeFramebufferCompositor(backend);
    }

    private static long counter(NativeFramebufferCompositor compositor, String name)
            throws ReflectiveOperationException {
        java.lang.reflect.Field field = NativeFramebufferCompositor.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(compositor);
    }
}
