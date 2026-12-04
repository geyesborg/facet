/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.compiler.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests pinning performance optimizations across {@link FacetPackCompiler},
 * {@link PackFrameExecutor}, and {@link PackAttachments} (PERF-BUG-HUNT-2026-12-04).
 */
class PackExecPerfContractTest {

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

    private static final String FINAL_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                gl_Position = ftransform();
                texcoord = gl_MultiTexCoord0.st;
            }
            """;

    private static final String FINAL_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragColor = texture2D(colortex0, texcoord);
            }
            """;

    private static Path writeMinimalPack(Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), MINIMAL_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), MINIMAL_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), FINAL_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), FINAL_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    @Test
    void b7ShadowDisabledSkipsShadowCompilationAndExecutorShadowDispatch(@TempDir Path tempDir) throws IOException {
        Path shaders = writeMinimalPack(tempDir);
        Files.writeString(shaders.resolve("shadow.vsh"), MINIMAL_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow.fsh"), MINIMAL_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow_entities.vsh"), MINIMAL_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shadow_entities.fsh"), MINIMAL_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("shaders.properties"), "shadow.enabled = false\n", StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertFalse(compiled.terrainPrograms().hasShadowPass(),
                    "shadow.enabled=false must not produce shadow terrain programs");
            assertTrue(compiled.namedBindings().keySet().stream()
                            .noneMatch(k -> k.startsWith("terrain:SHADOW_") || k.startsWith("shadow")),
                    "shadow.enabled=false must skip shadow shader compilation entirely, got keys: "
                            + compiled.namedBindings().keySet());
            assertTrue(compiled.nonTerrainPrograms().programFor("shadow_entities").isEmpty(),
                    "shadow.enabled=false must not compile shadow catalog programs");

            PackExecutionPlan plan = compiled.executionPlan();
            assertFalse(PackFrameExecutor.hasPlannedShadowPass(plan),
                    "executor must see no planned ShadowPass when shadow.enabled=false");
            assertFalse(PackFrameExecutor.needsShadowUniformSlice(plan),
                    "executor must skip SHADOW UBO slice when no shadow pass or shadow compute is planned");
        }
    }
}
