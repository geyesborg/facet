package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlShaderCompiler.CompiledProgram;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator;

/**
 * A compiled program's attribute table names only the attributes its vertex
 * module consumes. The translator registers every attribute the source
 * mentions; a mention in dead code (or a fixed-function declaration the
 * generated main never reads) survives translation but not shaderc's
 * optimizer, and describing the dropped attribute in a pipeline is what the
 * validation layer reports as WARNING-Shader-OutputNotConsumed - the E2EE
 * census run's location 4 (glsm_Normal). GL agrees: an attribute the program
 * does not use is not active.
 */
final class DirectGlConsumedAttributesContractTest {

    /** Mentions gl_Normal only inside a function nothing calls. */
    private static final String DEAD_NORMAL_VSH = """
            #version 120
            vec3 deadNormal() {
                return gl_Normal;
            }
            void main() {
                gl_Position = ftransform();
            }
            """;

    /** Reads gl_Normal on the live path. */
    private static final String LIVE_NORMAL_VSH = """
            #version 120
            varying float vShade;
            void main() {
                vShade = gl_Normal.z;
                gl_Position = ftransform();
            }
            """;

    private static final String PLAIN_FSH = """
            #version 120
            void main() {
                gl_FragColor = vec4(1.0);
            }
            """;

    private static final String SHADE_FSH = """
            #version 120
            varying float vShade;
            void main() {
                gl_FragColor = vec4(vec3(vShade), 1.0);
            }
            """;

    private static boolean hasLocation(CompiledProgram compiled, int location) {
        for (ModGlslTranslator.Attribute attribute : compiled.attributes()) {
            if (attribute.location() == location) {
                return true;
            }
        }
        return false;
    }

    @Test
    void anAttributeMentionedOnlyInDeadCodeIsNotRegistered() {
        CompiledProgram compiled = DirectGlShaderCompiler.compileProgram(DEAD_NORMAL_VSH, PLAIN_FSH);
        Assumptions.assumeTrue(compiled.ok(),
                "shader compiler unavailable or the program refused: " + compiled.failure());
        assertTrue(hasLocation(compiled, 0),
                "gl_Vertex (location 0) is consumed by ftransform() and stays registered");
        assertTrue(!hasLocation(compiled, 4),
                "gl_Normal (location 4) is mentioned only in dead code: the compiled module "
                        + "does not consume it, so the program must not register it");
    }

    @Test
    void anAttributeTheShaderReadsStaysRegistered() {
        CompiledProgram compiled = DirectGlShaderCompiler.compileProgram(LIVE_NORMAL_VSH, SHADE_FSH);
        Assumptions.assumeTrue(compiled.ok(),
                "shader compiler unavailable or the program refused: " + compiled.failure());
        assertTrue(hasLocation(compiled, 4),
                "gl_Normal feeds a varying on the live path and stays registered");
        assertEquals(compiled.attributes().size(),
                compiled.attributes().stream().map(ModGlslTranslator.Attribute::location).distinct().count(),
                "the registered table carries each location once");
    }
}
