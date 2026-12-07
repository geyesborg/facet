package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.shader.compiler.PackStateVariants;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression test: fullscreen passes rewritten by {@code applyExplicitLodZero} (single-mip
 * targets like {@code colortex0}) must preserve {@code stateVariantBaseFragmentWords} and
 * {@code stateVariantLoweredFragment} so {@code registerStateVariant} registers {@code pass:*}
 * seats in {@link PackStateVariants} instead of silently dropping them.
 */
class FacetPackCompilerStateSpecPreservationTest {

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

    private static final String DEFERRED_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String DEFERRED_FSH = """
            #version 120
            uniform sampler2D colortex0;
            uniform float rainStrength;
            varying vec2 texcoord;
            void main() {
                /* DRAWBUFFERS:0 */
                vec4 c = texture2D(colortex0, texcoord);
                if (rainStrength > 0.0) {
                    c *= 0.5;
                }
                gl_FragData[0] = c;
            }
            """;

    @Test
    void explicitLodZeroPreservesStateVariantRegistrationForFullscreenPasses(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("gbuffers_terrain.vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("gbuffers_terrain.fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("deferred1.vsh"), DEFERRED_VSH, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("deferred1.fsh"), DEFERRED_FSH, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("final.vsh"), DEFERRED_VSH, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("final.fsh"), DEFERRED_FSH, StandardCharsets.UTF_8);

        String prevProbes = System.getProperty("facet.debug.probes");
        System.setProperty("facet.debug.probes", "facet.pack.stateSpec=true");
        try {
            FacetPackCompiler compiler = new FacetPackCompiler();
            CompiledShaderPack pack = compiler.compile(
                    root, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13);
            PackStateVariants variants = pack.stateVariants();
            assertNotNull(variants, "stateVariants must be populated when facet.pack.stateSpec=true");
            assertTrue(variants.isRegistered("pass:deferred1"),
                    "pass:deferred1 must remain registered after applyExplicitLodZero");

            int[] base = pack.executionPlan().passes().stream()
                    .filter(p -> p instanceof org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass.DeferredPass d
                            && "deferred1".equals(d.name()))
                    .findFirst()
                    .orElseThrow()
                    .program()
                    .orElseThrow()
                    .fragmentWords();
            int[] folded = variants.wordsFor("pass:deferred1", 0);
            assertNotNull(folded);
            assertFalse(Arrays.equals(base, folded),
                    "CLEAR bucket variant for pass:deferred1 must fold rainStrength");
        } finally {
            if (prevProbes == null) {
                System.clearProperty("facet.debug.probes");
            } else {
                System.setProperty("facet.debug.probes", prevProbes);
            }
        }
    }
}
