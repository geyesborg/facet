package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract for double-suffix ({@code lf}/{@code LF}) floating initializers
 * on loose uniforms lowered by {@link ModGlslTranslator}. The numeric
 * literal pattern admitted only the float suffix {@code f}/{@code F}, so
 * a valid GLSL double initializer ({@code uniform double gain = 1.0lf;})
 * refused as unevaluated, and the literal seat stripped only one suffix
 * character, which would have left {@code 1.0l} for the decimal read.
 * The double suffix is admitted only on a float form with a dot or an
 * exponent: {@code 1lf}, the mixed-case {@code 1.0Lf} and a bare
 * {@code 1.0l} still refuse, and plain float, integer and unsigned forms
 * keep their existing reads.
 */
class ModGlslDoubleSuffixInitializerContractTest {

    private static ModGlslTranslator.Result translate(String fragment) {
        return ModGlslTranslator.translate(
                "void main() { gl_Position = vec4(0.0); }", fragment);
    }

    @Test
    void carriesDoubleSuffixInitializersAtTheirValue() {
        String fragment = """
                #version 120
                uniform double gain = 1.0lf;
                uniform double scale = 2.5LF;
                uniform double big = 1e3lf;
                uniform dvec2 pair = dvec2(.5lf, 1.lf);
                uniform float plainFloat = 1.0f;
                uniform int plainOctal = 010;
                uniform uint plainUnsigned = 10u;
                void main() { gl_FragColor = vec4(float(gain + scale + big + pair.x + pair.y) + plainFloat + float(plainOctal) + float(plainUnsigned)); }
                """;
        ModGlslTranslator.Result result = translate(fragment);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertArrayEquals(new float[] {1.0f}, result.uniformDefaults().get("gain"));
        assertArrayEquals(new float[] {2.5f}, result.uniformDefaults().get("scale"));
        assertArrayEquals(new float[] {1000.0f}, result.uniformDefaults().get("big"));
        assertArrayEquals(new float[] {0.5f, 1.0f}, result.uniformDefaults().get("pair"));
        assertArrayEquals(new float[] {1.0f}, result.uniformDefaults().get("plainFloat"));
        assertArrayEquals(new float[] {8.0f}, result.uniformDefaults().get("plainOctal"));
        assertArrayEquals(new float[] {10.0f}, result.uniformDefaults().get("plainUnsigned"));
    }

    @Test
    void refusesMalformedDoubleSuffixInitializers() {
        for (String spelling : new String[] {"1lf", "1.0Lf", "1.0lF", "1.0l", "1.0ff"}) {
            String fragment = """
                    #version 120
                    uniform double gain = %s;
                    void main() { gl_FragColor = vec4(float(gain)); }
                    """.formatted(spelling);
            ModGlslTranslator.Result result = translate(fragment);
            assertNotNull(result.failure(), spelling);
            assertTrue(result.failure().contains("initializer this lowering does not evaluate"),
                    result.failure());
        }
    }
}
