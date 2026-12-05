package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.fail;

/**
 * Contract for the depthtex0 feedback isolation (PR #560, q-facet-v040-0224):
 * a pack whose translucent water and hand-water programs sample depthtex0
 * must produce a plan where (a) the translucent G-buffer half and the hand
 * pass declare depthtex0 as an input, and (b) the depthtex0 render target
 * spec carries pingPong=true after refineColorPingPong, so the executor
 * isolates the sampled read image from the attached write image.
 */
class DepthFeedbackPingPongContractTest {

    private static final String SIMPLE_VSH = """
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

    private static final String WATER_FSH = """
            #version 120
            uniform sampler2D gtexture;
            uniform sampler2D depthtex0;
            varying vec2 texcoord;
            void main() {
                float d = texture2D(depthtex0, texcoord).r;
                gl_FragData[0] = texture2D(gtexture, texcoord) + vec4(d * 0.0);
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

    @Test
    void diagDepthFeedbackPlan(@TempDir Path tempDir) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("gbuffers_terrain.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_water.fsh"), WATER_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_hand.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_hand.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_hand_water.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("gbuffers_hand_water.fsh"), WATER_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("composite.fsh"), POST_FSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);

        FacetPackCompiler compiler = new FacetPackCompiler();
        StringBuilder out = new StringBuilder("DEPTH-FEEDBACK PLAN\n");
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            PackExecutionPlan plan = compiled.executionPlan();
            plan.targetNamed("depthtex0").ifPresentOrElse(
                    spec -> out.append("depthtex0 spec: kind=").append(spec.kind())
                            .append(" pingPong=").append(spec.pingPong()).append('\n'),
                    () -> out.append("depthtex0 spec: ABSENT\n"));
            for (OrderedPass pass : plan.passes()) {
                out.append(pass.getClass().getSimpleName())
                        .append(" name=").append(pass.name())
                        .append(" inputs=").append(pass.inputTargets())
                        .append(" outputs=").append(pass.outputTargets())
                        .append('\n');
            }
        }
        System.out.println(out);
        boolean pingPong = out.toString().contains("pingPong=true");
        boolean translucentInputs = out.toString().lines().anyMatch(
                line -> line.contains("gbuffers_translucent") && line.contains("depthtex0"));
        boolean handInputs = out.toString().lines().anyMatch(
                line -> line.contains("HandPass") && line.contains("depthtex0"));
        if (!pingPong || !translucentInputs || !handInputs) {
            fail("diag summary: pingPong=" + pingPong
                    + " translucentInputsHasDepth=" + translucentInputs
                    + " handInputsHasDepth=" + handInputs + "\n" + out);
        }
    }
}
