package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A qualifier run's tokens are split over a pattern compiled once instead of
 * recompiling the same constant whitespace regex for every declaration that
 * carries qualifiers. The ruling is unchanged: multi-qualifier runs written
 * with any whitespace still canonicalise to the same order in both stages,
 * and a repeated qualifier or an illegal combination still refuses.
 */
class ModGlslTranslatorQualifierWhitespacePatternContractTest {

    private static ModGlslTranslator.Result translate(String vertexRun, String fragmentRun) {
        return ModGlslTranslator.translate("""
                #version 450
                layout(location = 0) in vec3 position;
                %s out vec3 vFlat;
                noperspective\tsample out vec3 vSample;
                void main() {
                    gl_Position = vec4(position, 1.0);
                    vFlat = position;
                    vSample = position;
                }
                """.formatted(vertexRun), """
                #version 450
                %s in vec3 vFlat;
                sample   noperspective in vec3 vSample;
                layout(location = 0) out vec4 colour;
                void main() { colour = vec4(vFlat + vSample, 1.0); }
                """.formatted(fragmentRun));
    }

    @Test
    void multiQualifierRunsStillCanonicaliseAcrossStages() {
        ModGlslTranslator.Result result = translate("flat    invariant", "invariant\tflat");
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertTrue(result.vertex().contains("invariant flat out vec3 vFlat;"), result.vertex());
        assertTrue(result.fragment().contains("flat in vec3 vFlat;"), result.fragment());
        assertTrue(result.vertex().contains("noperspective sample out vec3 vSample;"), result.vertex());
        assertTrue(result.fragment().contains("noperspective sample in vec3 vSample;"), result.fragment());
    }

    @Test
    void repeatedAndIllegalQualifierRunsStillRefuse() {
        ModGlslTranslator.Result repeated = translate("flat  flat", "flat");
        assertNotNull(repeated.failure(), "a repeated qualifier must refuse the lowering");
        assertTrue(repeated.failure().contains("repeats the flat qualifier"),
                () -> "the refusal names the repeat: " + repeated.failure());

        ModGlslTranslator.Result illegal = translate("flat smooth", "flat smooth");
        assertNotNull(illegal.failure(), "two interpolation qualifiers must refuse the lowering");
        assertTrue(illegal.failure().contains("combines qualifiers"),
                () -> "the refusal names the combination: " + illegal.failure());
    }

    @Test
    void repeatedCallsOverTheSharedPatternAreIdentical() {
        ModGlslTranslator.Result first = translate("invariant flat", "flat invariant");
        assertNull(first.failure(), () -> "unexpected failure: " + first.failure());
        for (int i = 0; i < 3; i++) {
            ModGlslTranslator.Result again = translate("invariant flat", "flat invariant");
            assertNull(again.failure(), () -> "unexpected failure: " + again.failure());
            assertEquals(first.vertex(), again.vertex());
            assertEquals(first.fragment(), again.fragment());
        }
    }
}
