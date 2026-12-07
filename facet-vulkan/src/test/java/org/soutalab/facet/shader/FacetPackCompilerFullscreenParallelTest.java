package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.compiler.PackSpirvCompiler;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for fullscreen pass parallel compilation in {@link FacetPackCompiler}:
 * verifies that deferred/composite fullscreen programs compile concurrently on
 * {@code PROGRAM_COMPILE_POOL} while preserving exact pass order in the resulting plan.
 */
class FacetPackCompilerFullscreenParallelTest {

    private static final String TERRAIN_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord);
            }
            """;

    private static final String POST_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                /* DRAWBUFFERS:0 */
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    @Test
    void fullscreenDeferredAndCompositeCompileConcurrentlyAndPreserveOrder(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        for (String name : List.of("deferred", "deferred1", "composite", "composite1", "final")) {
            Files.writeString(root.resolve(name + ".vsh"), POST_VSH, StandardCharsets.UTF_8);
            Files.writeString(root.resolve(name + ".fsh"), POST_FSH, StandardCharsets.UTF_8);
        }

        CountDownLatch overlapLatch = new CountDownLatch(2);
        AtomicBoolean observedOverlap = new AtomicBoolean(false);

        PackSpirvCompiler spyCompiler = new PackSpirvCompiler() {
            @Override
            public CompiledProgram compileGraphics(
                    String programName,
                    String vertexGlsl,
                    String fragmentGlsl,
                    String geometryGlsl) {
                return compileGraphics(programName, vertexGlsl, fragmentGlsl, geometryGlsl, null);
            }

            @Override
            public CompiledProgram compileGraphics(
                    String programName,
                    String vertexGlsl,
                    String fragmentGlsl,
                    String geometryGlsl,
                    PackExecutionPlan.PackUniformLayout uniformLayout) {
                if ("deferred".equals(programName) || "deferred1".equals(programName)) {
                    overlapLatch.countDown();
                    try {
                        if (overlapLatch.await(5, TimeUnit.SECONDS)) {
                            observedOverlap.set(true);
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return PackSpirvCompiler.SHADERC.compileGraphics(
                        programName, vertexGlsl, fragmentGlsl, geometryGlsl, uniformLayout);
            }
        };

        FacetPackCompiler compiler = new FacetPackCompiler(spyCompiler);
        CompiledShaderPack pack = compiler.compile(root, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13);

        assertTrue(observedOverlap.get(),
                "deferred and deferred1 must overlap on PROGRAM_COMPILE_POOL instead of compiling serially");

        List<String> fullscreenOrder = pack.executionPlan().passes().stream()
                .filter(p -> p instanceof OrderedPass.DeferredPass
                        || p instanceof OrderedPass.CompositePass
                        || p instanceof OrderedPass.FinalPass)
                .map(OrderedPass::name)
                .toList();
        assertEquals(List.of("deferred", "deferred1", "composite", "composite1", "final"), fullscreenOrder);
    }
}
