package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The composition-order contract of hunt bundle L-F (ledger R-200): the
 * plan-level halves of O-2 (explicit flip directives are absolute) and O-3
 * (the G-buffer stage's two halves declare separate sampled inputs). The
 * executor-level halves - both-side clear arming (O-1) and the translucent
 * feedback snapshot (O-3) - are pinned in
 * {@code PackCompositionOrderWiringContractTest}.
 */
class PackCompositionOrderContractTest {

    private static final String SIMPLE_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static String samplingFsh(String sampler) {
        return """
                #version 120
                uniform sampler2D %s;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(%s, texcoord);
                }
                """.formatted(sampler, sampler);
    }

    private static OrderedPass.GBufferPass gbuffer(List<OrderedPass> passes, boolean translucent) {
        return passes.stream()
                .filter(OrderedPass.GBufferPass.class::isInstance)
                .map(OrderedPass.GBufferPass.class::cast)
                .filter(pass -> pass.translucent() == translucent)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no GBufferPass translucent=" + translucent));
    }

    @Test
    void gbufferInputsAreSplitPerHalf(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        // The opaque terrain program samples colortex0 (feedback into a target
        // it also draws); the water program samples colortex1 only. The pack
        // also declares an explicit translucent block program sampling
        // colortex1: the split classifies catalog programs by their seat (the
        // window that draws them), so a seat left to its fallback - block
        // translucent falling back to the opaque terrain program - would
        // legitimately carry the fallback program's sampled targets into the
        // translucent half, because that program then draws in the
        // translucent window and needs the same feedback isolation.
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), samplingFsh("colortex0"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), samplingFsh("colortex1"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_block_translucent.vsh"), SIMPLE_VSH,
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_block_translucent.fsh"), samplingFsh("colortex1"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), samplingFsh("colortex0"), StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            List<OrderedPass> passes = compiled.executionPlan().passes();
            OrderedPass.GBufferPass opaque = gbuffer(passes, false);
            OrderedPass.GBufferPass translucent = gbuffer(passes, true);

            assertTrue(opaque.inputTargets().contains("colortex0"),
                    "the opaque half declares the target its own programs sample: "
                            + opaque.inputTargets());
            assertFalse(opaque.inputTargets().contains("colortex1"),
                    "the opaque half must not inherit the water program's sampled target: "
                            + opaque.inputTargets());
            assertTrue(translucent.inputTargets().contains("colortex1"),
                    "the translucent half declares the target the water program samples: "
                            + translucent.inputTargets());
            assertFalse(translucent.inputTargets().contains("colortex0"),
                    "the translucent half must not inherit the opaque programs' sampled "
                            + "targets - under the old union list this made the executor "
                            + "treat colortex0 as translucent feedback and flip the "
                            + "deferred-lit opaque scene away (hunt O-3): "
                            + translucent.inputTargets());
            assertEquals(opaque.outputTargets(), translucent.outputTargets(),
                    "the attachment scope stays one shared contract across the halves");
        }
    }

    @Test
    void explicitFlipFalseSuppressesTheDrawBufferFlip(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), """
                flip.deferred.colortex0 = false
                """, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), samplingFsh("colortex0"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("deferred.fsh"), samplingFsh("colortex0"),
                StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), samplingFsh("colortex0"), StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            OrderedPass.DeferredPass deferred = compiled.executionPlan().passes().stream()
                    .filter(OrderedPass.DeferredPass.class::isInstance)
                    .map(OrderedPass.DeferredPass.class::cast)
                    .findFirst()
                    .orElseThrow(() -> new AssertionError("no deferred pass"));
            assertEquals(List.of("colortex0"), deferred.outputTargets());
            assertEquals(List.of(), deferred.flipTargets(),
                    "flip.deferred.colortex0 = false is absolute: the draw-buffer flip "
                            + "of the pass's own output is suppressed (hunt O-2)");
        }
    }
}
