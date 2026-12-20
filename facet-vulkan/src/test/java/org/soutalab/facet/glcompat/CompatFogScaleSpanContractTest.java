package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The compat transform rebuilds {@code gl_Fog} as a {@code glsm_FogParameters}
 * global initialized from scalar uniforms, where {@code scale} is the reciprocal
 * of the fog span. A host whose fog start equals its fog end (fog-disabled
 * states report both as the same value) makes the unguarded division produce
 * +INF, and a reversed span NaN through the shader's fog-factor math - the same
 * degenerate span the pack path already guards
 * ({@code CommonTransformer}'s {@code iris_Fog} initializer divides only when
 * {@code end > start} and emits 0.0 otherwise). The compat seat must compute
 * the same guarded scale: zero on a degenerate span, the exact reciprocal on a
 * valid one.
 */
class CompatFogScaleSpanContractTest {

    private static final String FOGGED_FSH = """
            #version 120
            uniform vec4 color;
            void main() {
                float fogFactor = clamp((gl_Fog.end - gl_FogFragCoord) * gl_Fog.scale, 0.0, 1.0);
                gl_FragData[0] = mix(gl_Fog.color, color, fogFactor);
            }
            """;

    private static final String FOGGED_VSH = """
            #version 120
            uniform float scale;
            void main() { gl_Position = ftransform(); float s = gl_Fog.scale * scale; }
            """;

    // CompatShaderTransformer re-serializes the AST, which spaces every token;
    // judge on the whitespace-stripped form.
    private static String packed(String source) {
        return source.replaceAll("\\s+", "");
    }

    @Test
    void fragmentScaleIsGuardedAgainstDegenerateSpan() {
        String out = CompatShaderTransformer.transform(FOGGED_FSH, true);
        assertTrue(packed(out).contains("glsm_FogEnd>glsm_FogStart?"),
                "the injected glsm_Fog.scale must divide only when end > start, got:\n" + out);
    }

    @Test
    void vertexScaleIsGuardedAgainstDegenerateSpan() {
        String out = CompatShaderTransformer.transform(FOGGED_VSH, false);
        assertTrue(packed(out).contains("glsm_FogEnd>glsm_FogStart?"),
                "the injected glsm_Fog.scale must divide only when end > start, got:\n" + out);
    }

    @Test
    void validSpanKeepsTheExactReciprocal() {
        String out = CompatShaderTransformer.transform(FOGGED_FSH, true);
        assertTrue(packed(out).contains("?1.0/(glsm_FogEnd-glsm_FogStart):0.0"),
                "a valid span must keep the exact reciprocal with 0.0 as the no-gradient value, got:\n" + out);
    }
}
