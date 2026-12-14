package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.batch.BatchPlan;
import org.soutalab.facet.vulkan.batch.DirectStagingRing;
import org.soutalab.facet.vulkan.batch.ImmediateBatcher;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for issue #1723 (title screen GUI elements rendered washed out).
 * <p>
 * Executes the production {@link FramePassTimings}, {@link Lane2ImmediateRecorder#facet$batchOrderFree},
 * and {@link ImmediateBatcher} ordering path to verify that an opaque logo drawn after a translucent
 * gradient stays in submission order when the {@code screen} bracket is open, whereas without the
 * bracket the batcher sorts the opaque logo ahead of the translucent gradient (blending the gradient
 * on top of the logo).
 * <p>
 * The second test checks the {@code ForgeHooksClientMixin} wiring shape: mixin call-site placement
 * cannot be executed headlessly without a patched Forge client, so the wiring check is structural.
 */
class TitleScreenOrderBracketContractTest {

    private static final int GRADIENT_RECORD = 10;
    private static final int LOGO_RECORD = 20;

    @Test
    void screenBracketKeepsOpaqueLogoAfterTranslucentGradientInBatchPlan() {
        // Translucent drawGradientRect: blend=1, depthTest=1, depthWrite=1 -> not order-free.
        ImmediateGroup gradient = new ImmediateGroup(null, null, null, 0, 0, 0L,
                new int[] {1, 0, 0, 1, 1}, 0L);
        // Opaque MINECRAFT / JAVA EDITION logo: blend=0, depthTest=1, depthWrite=1 -> order-free.
        ImmediateGroup logo = new ImmediateGroup(null, null, null, 6, 5, 0L,
                new int[] {0, 0, 0, 1, 1}, 0L);

        assertFalse(Lane2ImmediateRecorder.facet$batchOrderFree(gradient),
                "translucent gradient is never order-free");
        assertTrue(Lane2ImmediateRecorder.facet$batchOrderFree(logo),
                "opaque depth-tested logo is order-free outside a UI bracket");

        // 1. Without the screen bracket (pre-fix GuiMainMenu before super.drawScreen):
        //    the opaque logo is unordered while the translucent gradient is ordered, so
        //    ImmediateBatcher emits the logo FIRST and blends the gradient ON TOP of it.
        assertFalse(FramePassTimings.uiSectionActive());
        BatchPlan unbracketed = compileGradientThenLogo(gradient, logo);
        assertEquals(2, unbracketed.entryCount());
        assertEquals(LOGO_RECORD, unbracketed.firstInstance(0),
                "outside screen bracket, opaque logo sorts ahead of translucent gradient");
        assertEquals(GRADIENT_RECORD, unbracketed.firstInstance(1),
                "outside screen bracket, translucent gradient lands on top of logo");

        // 2. With the outer screen bracket open (ForgeHooksClient.drawScreen HEAD/RETURN),
        //    including nested inner GuiScreen.drawScreen brackets:
        //    both gradient and logo have closedInUiBracket=true -> ordered=true, preserving
        //    submission order (gradient first, logo on top).
        FramePassTimings.begin("screen");
        try {
            assertTrue(FramePassTimings.screenSectionActive());
            assertTrue(FramePassTimings.uiSectionActive());
            BatchPlan bracketed = compileGradientThenLogo(gradient, logo);
            assertEquals(2, bracketed.entryCount());
            assertEquals(GRADIENT_RECORD, bracketed.firstInstance(0),
                    "inside screen bracket, translucent gradient stays first");
            assertEquals(LOGO_RECORD, bracketed.firstInstance(1),
                    "inside screen bracket, opaque logo stays on top of gradient");

            // Inner super.drawScreen bracket must not close the outer bracket early.
            FramePassTimings.begin("screen");
            FramePassTimings.end("screen");
            assertTrue(FramePassTimings.screenSectionActive(),
                    "outer screen bracket stays active after inner super.drawScreen returns");
        } finally {
            FramePassTimings.end("screen");
        }
        assertFalse(FramePassTimings.screenSectionActive());
    }

    private static BatchPlan compileGradientThenLogo(ImmediateGroup gradient, ImmediateGroup logo) {
        gradient.closedInUiBracket = FramePassTimings.uiSectionActive();
        logo.closedInUiBracket = FramePassTimings.uiSectionActive();

        boolean gradientOrdered = (gradient.closedInUiBracket || gradient.fromFontRun)
                || !Lane2ImmediateRecorder.facet$batchOrderFree(gradient);
        boolean logoOrdered = (logo.closedInUiBracket || logo.fromFontRun)
                || !Lane2ImmediateRecorder.facet$batchOrderFree(logo);

        ImmediateBatcher batcher = new ImmediateBatcher();
        DirectStagingRing ring = new DirectStagingRing(1, 4096);
        batcher.beginFrame(ring);
        ByteBuffer quad = ByteBuffer.allocateDirect(4 * 24);
        quad.limit(4 * 24);
        assertTrue(batcher.captureQuads(0, 1, 0, 0, -1, GRADIENT_RECORD, gradientOrdered,
                quad.duplicate(), 1, 24));
        assertTrue(batcher.captureQuads(0, 2, 0, 0, 5, LOGO_RECORD, logoOrdered,
                quad.duplicate(), 1, 24));
        return batcher.endFrame();
    }

    @Test
    void forgeHooksClientMixinBracketsDrawScreen() throws IOException {
        String mixin = readRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/ForgeHooksClientMixin.java");
        assertTrue(mixin.contains("method = \"drawScreen\""),
                "ForgeHooksClientMixin must hook ForgeHooksClient.drawScreen");
        assertTrue(mixin.contains("remap = false"),
                "ForgeHooksClient.drawScreen hook must set remap = false");
        assertTrue(mixin.contains("FrameCoordinator.ensureFrameRecordingAny()"),
                "drawScreen HEAD must ensure frame recording");
        assertTrue(mixin.contains("FramePassTimings.begin(\"screen\")"),
                "drawScreen HEAD must open the screen bracket");
        assertTrue(mixin.contains("FramePassTimings.end(\"screen\")"),
                "drawScreen RETURN must close the screen bracket");
        assertTrue(mixin.contains("RENDER_BRACKET_SCREEN"),
                "drawScreen bracket must also report screen budget timing");
    }

    private static String readRepoFile(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct, StandardCharsets.UTF_8);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule, StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
