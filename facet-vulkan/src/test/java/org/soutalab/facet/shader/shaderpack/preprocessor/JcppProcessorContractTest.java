package org.soutalab.facet.shader.shaderpack.preprocessor;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.StringPair;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BH20-C4, GLSL side: a failing directive in a GLSL source must fail the
 * preprocessing loudly. jcpp 1.4.14 reports directive failures (#error, a
 * bad #define, a missing #include, a broken #if) to the preprocessor
 * listener instead of throwing, and DefaultPreprocessorListener only
 * counts them. {@code JcppProcessor} used to never read the count, so the
 * token loop completed over a source whose failing lines were dropped and
 * the partial result was returned (and cached) as success - the #error
 * case even produced output byte-identical to the clean source. This pins
 * the GLSL side to the same contract the properties side was pinned to:
 * any counted error fails, with the count and the first error named.
 */
class JcppProcessorContractTest {

    @Test
    void errorDirectiveRaisesInsteadOfReturningThePartialResult() {
        String source = """
                #version 450
                #error facet contract probe failure
                void main() { gl_FragColor = vec4(1.0); }
                """;
        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> JcppProcessor.glslPreprocessSource(source, List.<StringPair>of()));
        assertTrue(thrown.getMessage().contains("GLSL source pre-processing failed"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("1 preprocessor error(s)"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("facet contract probe failure"), thrown.getMessage());
    }

    @Test
    void missingIncludeRaisesInsteadOfSilentlyDroppingIt() {
        String source = """
                #version 450
                #include "does/not/exist.glsl"
                void main() { gl_FragColor = vec4(1.0); }
                """;
        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> JcppProcessor.glslPreprocessSource(source, List.<StringPair>of()));
        assertTrue(thrown.getMessage().contains("GLSL source pre-processing failed"), thrown.getMessage());
    }

    @Test
    void brokenConditionalRaisesInsteadOfDroppingTheGuardedBlock() {
        String source = """
                #version 450
                #if @@@
                void main() {}
                #endif
                """;
        RuntimeException thrown = assertThrows(RuntimeException.class,
                () -> JcppProcessor.glslPreprocessSource(source, List.<StringPair>of()));
        assertTrue(thrown.getMessage().contains("GLSL source pre-processing failed"), thrown.getMessage());
    }

    @Test
    void cleanSourcePreprocessesWithVersionAndExtensionHoisted() {
        String source = """
                #version 450
                #extension GL_ARB_separate_shader_objects : enable
                void main() { gl_FragColor = vec4(1.0); }
                """;
        String result = JcppProcessor.glslPreprocessSource(source, List.<StringPair>of());
        assertTrue(result.contains("#version"), result);
        // The hoisted line is rebuilt from the marker warning, which leaves
        // the space that followed the original directive in place.
        assertTrue(result.contains("#extension"), result);
        assertTrue(result.contains("GL_ARB_separate_shader_objects : enable"), result);
        assertTrue(result.contains("void main()"), result);
    }

    @Test
    void warningsAreNotErrors() {
        // A plain #warning reaches the listener's warning counter, not the
        // error counter; the marker warnings the hoisting hack intercepts
        // ride the same path. Neither may trip the failure contract.
        String source = """
                #version 450
                #warning just a warning
                void main() { gl_FragColor = vec4(1.0); }
                """;
        String result = JcppProcessor.glslPreprocessSource(source, List.<StringPair>of());
        assertTrue(result.contains("void main()"), result);
    }
}
