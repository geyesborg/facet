package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.shader.AttachmentBlendSpec;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6766: a fullscreen pass whose fragment module statically omits an
 * active colour output location must never discard that slot's image contents
 * at its attachment transition. The discard proof is per output
 * ({@link PackFrameExecutor#shouldDiscardPreviousAttachment}) and mirrors the
 * null-view/written-mask optimization in
 * {@link PackFrameExecutor#optimizeFullscreenColorTargets}, while LOAD/CLEAR
 * semantics and the fully-written discard optimization stay intact.
 */
class PackFullscreenOutputMaskDiscardContractTest {

    private static final String MINIMAL_VSH = """
            #version 120
            void main() {
                gl_Position = ftransform();
            }
            """;

    private static final String MINIMAL_FSH = """
            #version 120
            void main() {
                /* DRAWBUFFERS:0 */
                gl_FragData[0] = vec4(1.0);
            }
            """;

    private static final String FULLSCREEN_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                gl_Position = ftransform();
                texcoord = gl_MultiTexCoord0.st;
            }
            """;

    private static final String FINAL_READS_BOTH_FSH = """
            #version 120
            uniform sampler2D colortex0;
            uniform sampler2D colortex1;
            varying vec2 texcoord;
            void main() {
                gl_FragColor = texture2D(colortex0, texcoord)
                        + texture2D(colortex1, texcoord);
            }
            """;

    private static final String PARTIAL_MRT_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                /* DRAWBUFFERS:01 */
                gl_FragData[0] = texture2D(colortex0, texcoord) * 0.25;
            }
            """;

    private static ActiveRenderTargets.RenderTargetView view(long handle,
            ActiveRenderTargets.LoadOp loadOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, 37, loadOp, ActiveRenderTargets.StoreOp.STORE);
    }

    @Test
    void compiledPartialMrtPassPreservesItsUnwrittenFlippedOutput(@TempDir Path tempDir)
            throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), MINIMAL_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), MINIMAL_FSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), FULLSCREEN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), FINAL_READS_BOTH_FSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), FULLSCREEN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), PARTIAL_MRT_FSH,
                StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            OrderedPass.CompositePass composite = compiled.executionPlan().passes().stream()
                    .filter(p -> p instanceof OrderedPass.CompositePass
                            && p.name().equals("composite"))
                    .map(OrderedPass.CompositePass.class::cast)
                    .findFirst().orElseThrow();
            assertEquals(List.of("colortex0", "colortex1"), composite.outputTargets());
            assertFalse(composite.deadOutputs().contains("colortex1"),
                    "final samples colortex1, so the unwritten output is live");
            assertTrue(composite.flipTargets().contains("colortex1"),
                    "the fullscreen output is flipped by default");

            var program = composite.program().orElseThrow();
            int outputMask = PackFrameExecutor.fragmentOutputLocationMask(
                    program.fragmentWords());
            assertEquals(1, outputMask,
                    "only location 0 is declared; location 1 is statically unwritten");
            assertFalse(PackFrameExecutor.fragmentHasDiscard(program.fragmentWords()));

            BlendStateSpec blend = composite.blendSpec();
            assertTrue(blend != null, "the fullscreen pass carries its composed blend spec");
            BlendStateSpec covering = blend.covering(2);
            AttachmentBlendSpec state1 = covering.forAttachment(1);
            assertFalse(state1.blendEnabled());
            assertEquals(AttachmentBlendSpec.WRITE_RGBA, state1.colorWriteMask(),
                    "the old opaque-overwrite predicate was true for slot 1");

            // Pre-fix the transition loop discarded slot 1 because the pass was
            // opaque/full-viewport and every declared output was flipped.
            assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(
                            outputMask, 1, true, false),
                    "an unwritten flipped output must preserve its previous layout/data");
            assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(
                            outputMask, 1, false, false),
                    "an unwritten unflipped output must preserve its previous layout/data");
            assertTrue(PackFrameExecutor.shouldDiscardPreviousAttachment(
                            outputMask, 0, true, false),
                    "the genuinely written output keeps the discard optimization");
            assertFalse(PackFrameExecutor.allColorOutputsWritten(outputMask, 2),
                    "partial MRT output must not take the half-res overwrite path");

            ActiveRenderTargets active = new ActiveRenderTargets(
                    List.of(view(101L, ActiveRenderTargets.LoadOp.LOAD),
                            view(102L, ActiveRenderTargets.LoadOp.LOAD)),
                    null, 1920, 1080);
            ActiveRenderTargets optimized = PackFrameExecutor.optimizeFullscreenColorTargets(
                    active, composite.outputTargets(), composite.flipTargets(),
                    composite.blendSpec(), true, false, outputMask, composite.deadOutputs());
            assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                    optimized.colorAttachments().get(0).loadOp(),
                    "the written flipped output keeps the DONT_CARE load optimization");
            assertSame(active.colorAttachments().get(1), optimized.colorAttachments().get(1),
                    "the flipped unwritten output keeps its real view for the preserving transition");
        }
    }

    @Test
    void unwrittenSlotKeepsLoadClearSemanticsAndNullsUnflippedReadyLoad() {
        List<String> outputs = List.of("colortex0", "colortex1");
        ActiveRenderTargets loadTargets = new ActiveRenderTargets(
                List.of(view(101L, ActiveRenderTargets.LoadOp.LOAD),
                        view(102L, ActiveRenderTargets.LoadOp.LOAD)),
                null, 1920, 1080);
        int mask = 1;
        ActiveRenderTargets unflipped = PackFrameExecutor.optimizeFullscreenColorTargets(
                loadTargets, outputs, List.of(), BlendStateSpec.opaque(2),
                true, false, mask);
        assertEquals(101L, unflipped.colorAttachments().get(0).imageViewHandle());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                unflipped.colorAttachments().get(0).loadOp());
        assertSame(PackAttachments.NULL_COLOR_VIEW, unflipped.colorAttachments().get(1),
                "unflipped statically unwritten slot skips its LOAD through the null view");
        assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(mask, 1, false, false),
                "the null-view slot's layout transition must preserve its previous layout");

        ActiveRenderTargets clearTargets = new ActiveRenderTargets(
                List.of(view(101L, ActiveRenderTargets.LoadOp.LOAD),
                        view(102L, ActiveRenderTargets.LoadOp.CLEAR)),
                null, 1920, 1080);
        ActiveRenderTargets cleared = PackFrameExecutor.optimizeFullscreenColorTargets(
                clearTargets, outputs, List.of(), BlendStateSpec.opaque(2),
                true, false, mask);
        assertEquals(102L, cleared.colorAttachments().get(1).imageViewHandle(),
                "an armed frame-head CLEAR still binds the unwritten slot's real view");
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                cleared.colorAttachments().get(1).loadOp(),
                "an armed CLEAR is never dropped for an unwritten slot");
        assertEquals(ActiveRenderTargets.StoreOp.STORE,
                cleared.colorAttachments().get(1).storeOp());
        assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(mask, 1, false, false),
                "a CLEAR travels through a preserving transition, never UNDEFINED");
    }

    @Test
    void maskHelpersAreConservativeAndIndexedPerOutput() {
        assertTrue(PackFrameExecutor.fragmentOutputWritesColorLocation((1 << 0) | (1 << 2), 0));
        assertFalse(PackFrameExecutor.fragmentOutputWritesColorLocation((1 << 0) | (1 << 2), 1));
        assertTrue(PackFrameExecutor.fragmentOutputWritesColorLocation((1 << 0) | (1 << 2), 2));
        assertTrue(PackFrameExecutor.fragmentOutputWritesColorLocation(1 << 30, 30));
        assertFalse(PackFrameExecutor.fragmentOutputWritesColorLocation(1 << 30, 31));
        assertFalse(PackFrameExecutor.fragmentOutputWritesColorLocation(-1, 0));
        assertFalse(PackFrameExecutor.fragmentOutputWritesColorLocation(1, -1));

        int mask = (1 << 0) | (1 << 1);
        assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(-1, 0, true, false),
                "unknown fragment output mask never discards");
        assertTrue(PackFrameExecutor.shouldDiscardPreviousAttachment(mask, 0, false, false));
        assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(mask, 0, false, true),
                "a sampled target keeps its prior contents for the read");
        assertTrue(PackFrameExecutor.shouldDiscardPreviousAttachment(mask, 0, true, true),
                "a flipped output writes the alternate image, so an in-pass read is safe");
        assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(mask, -1, true, false));
        assertTrue(PackFrameExecutor.shouldDiscardPreviousAttachment(mask, 1, false, false));
        assertFalse(PackFrameExecutor.shouldDiscardPreviousAttachment(1, 1, false, false),
                "an unset bit never discards");

        assertTrue(PackFrameExecutor.allColorOutputsWritten(mask, 2));
        assertFalse(PackFrameExecutor.allColorOutputsWritten(1, 2));
        assertFalse(PackFrameExecutor.allColorOutputsWritten(-1, 1));
        assertFalse(PackFrameExecutor.allColorOutputsWritten(mask, 0));
        assertFalse(PackFrameExecutor.allColorOutputsWritten(mask, 3));
    }
}
