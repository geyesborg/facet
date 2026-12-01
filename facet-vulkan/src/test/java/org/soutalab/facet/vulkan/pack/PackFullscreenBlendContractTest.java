package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.AttachmentBlendSpec;
import org.soutalab.facet.core.shader.BlendFactor;
import org.soutalab.facet.core.shader.BlendOp;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The fullscreen blend contract (Complementary audit EXE-03): the prepare,
 * deferred, composite and final passes draw through {@code runFullscreenPass},
 * whose pipeline request hardwired {@code blendSpec = null} - the pipeline
 * factory's opaque default - so a pack's {@code blend.*} directives were never
 * referenced on the fullscreen path and every post draw overwrote opaquely.
 * The passes now carry the blend state composed from their own directives, in
 * draw-buffer order, and the executor widens it to the attached colour count.
 * These pins hold the compiler half of that wiring: a declared blend reaches
 * its pass, a per-buffer override lands on its own buffer's slot, and an
 * undeclared pass carries the opaque default instead of no state at all.
 */
class PackFullscreenBlendContractTest {

    private static final String SIMPLE_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_VSH = """
            #version 120
            attribute vec2 mc_Entity;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                float entityFlag = mc_Entity.x;
                gl_Position = ftransform() + vec4(entityFlag * 0.0, 0.0, 0.0, 0.0);
            }
            """;

    private static final String SINGLE_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    private static final String POST_TWO_FSH = """
            #version 120
            /* DRAWBUFFERS:01 */
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                vec4 c = texture2D(colortex0, texcoord);
                gl_FragData[0] = c;
                gl_FragData[1] = c * 0.5;
            }
            """;

    /** {@code blend.<pass> = SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE}, as a spec. */
    private static final AttachmentBlendSpec SRC_ALPHA_OVER = new AttachmentBlendSpec(
            true, BlendFactor.SRC_ALPHA, BlendFactor.ONE_MINUS_SRC_ALPHA, BlendOp.ADD,
            BlendFactor.ZERO, BlendFactor.ONE, BlendOp.ADD, AttachmentBlendSpec.WRITE_RGBA);

    /** {@code blend.final = ONE ONE ZERO ZERO}, as a spec. */
    private static final AttachmentBlendSpec ADDITIVE = new AttachmentBlendSpec(
            true, BlendFactor.ONE, BlendFactor.ONE, BlendOp.ADD,
            BlendFactor.ZERO, BlendFactor.ZERO, BlendOp.ADD, AttachmentBlendSpec.WRITE_RGBA);

    private static <T extends OrderedPass> T passOf(CompiledShaderPack compiled, Class<T> type,
                                                    String name) {
        return compiled.executionPlan().passes().stream()
                .filter(type::isInstance)
                .map(type::cast)
                .filter(pass -> pass.name().equals(name))
                .findFirst().orElseThrow(() -> new AssertionError(
                        "no " + type.getSimpleName() + " named " + name));
    }

    @Test
    void fullscreenPassesCarryTheirDeclaredBlendState(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), """
                blend.composite = SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE
                blend.composite1 = SRC_ALPHA ONE_MINUS_SRC_ALPHA ZERO ONE
                blend.composite1.colortex1 = off
                blend.final = ONE ONE ZERO ZERO
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), SINGLE_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("prepare.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("prepare.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite1.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite1.fsh"), POST_TWO_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            // The declared program-level blend reaches its composite pass.
            OrderedPass.CompositePass composite =
                    passOf(compiled, OrderedPass.CompositePass.class, "composite");
            assertNotNull(composite.blendSpec(),
                    "a compiled fullscreen pass always carries a blend state");
            assertEquals(1, composite.blendSpec().attachmentCount());
            assertEquals(SRC_ALPHA_OVER, composite.blendSpec().forAttachment(0),
                    "blend.composite's declared factors sit on the pass");

            // The per-buffer override names its buffer by colortex number; in
            // composite1's own list (DRAWBUFFERS:01) colortex1 is slot 1, and
            // the override replaces only that slot's state.
            OrderedPass.CompositePass composite1 =
                    passOf(compiled, OrderedPass.CompositePass.class, "composite1");
            assertNotNull(composite1.blendSpec());
            assertEquals(2, composite1.blendSpec().attachmentCount());
            assertEquals(SRC_ALPHA_OVER, composite1.blendSpec().forAttachment(0),
                    "the program-level blend covers the undeclared buffer");
            assertEquals(AttachmentBlendSpec.opaque(), composite1.blendSpec().forAttachment(1),
                    "blend.composite1.colortex1 = off lands on colortex1's slot");

            // Passes with no blend directives carry the opaque default as a
            // real state - the same values the factory's null default produced,
            // now explicit in the plan instead of implied by an absent spec.
            OrderedPass.PreparePass prepare =
                    passOf(compiled, OrderedPass.PreparePass.class, "prepare");
            assertNotNull(prepare.blendSpec());
            assertEquals(AttachmentBlendSpec.opaque(), prepare.blendSpec().forAttachment(0));
            OrderedPass.DeferredPass deferred =
                    passOf(compiled, OrderedPass.DeferredPass.class, "deferred");
            assertNotNull(deferred.blendSpec());
            assertEquals(AttachmentBlendSpec.opaque(), deferred.blendSpec().forAttachment(0));

            // The final pass is a fullscreen pass too: its declared blend is
            // carried, not dropped on the swapchain leg.
            OrderedPass.FinalPass finalPass =
                    passOf(compiled, OrderedPass.FinalPass.class, "final");
            assertNotNull(finalPass.blendSpec());
            assertEquals(1, finalPass.blendSpec().attachmentCount());
            assertEquals(ADDITIVE, finalPass.blendSpec().forAttachment(0),
                    "blend.final's declared factors sit on the final pass");
        }
    }

    @Test
    void executorCompositionWidensTheSpecToTheAttachedScope() {
        // The executor composes the request as spec.covering(colourCount): a
        // scope attaching more colours than the program declares pads with
        // no-write, and the widened spec passes the factory's generation gate,
        // where the unwidened (program-sized) spec is refused by name.
        var narrow = new org.soutalab.facet.core.shader.BlendStateSpec(
                List.of(SRC_ALPHA_OVER));
        var widened = narrow.covering(3);
        assertEquals(3, widened.attachmentCount());
        assertEquals(SRC_ALPHA_OVER, widened.forAttachment(0));
        assertEquals(AttachmentBlendSpec.noWrite(), widened.forAttachment(1));
        assertEquals(AttachmentBlendSpec.noWrite(), widened.forAttachment(2));

        var refused = new PackPipelineFactory.GraphicsRequest(
                "pin", new int[0], new int[0], null, 0L,
                List.of(44, 44, 44), 0, narrow, false, false, false, 4,
                org.soutalab.facet.core.shader.DepthCompareOp.DEFAULT);
        assertThrows(IllegalArgumentException.class,
                () -> PackPipelineFactory.validateGraphicsRequest(refused),
                "a spec covering fewer attachments than the scope is refused");
        var accepted = new PackPipelineFactory.GraphicsRequest(
                "pin", new int[0], new int[0], null, 0L,
                List.of(44, 44, 44), 0, widened, false, false, false, 4,
                org.soutalab.facet.core.shader.DepthCompareOp.DEFAULT);
        PackPipelineFactory.validateGraphicsRequest(accepted);
    }
}
