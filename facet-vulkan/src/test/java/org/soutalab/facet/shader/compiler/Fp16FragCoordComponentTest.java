package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code gl_FragCoord.z} compiles to a load through an {@code OpAccessChain}, not to a load of the
 * built-in itself. FP16 rounds depths near 1.0 to the far plane, so every FP16 pass must keep the
 * component at FP32 as well.
 */
class Fp16FragCoordComponentTest {

    @Test
    void valueLevelPassKeepsTheDepthComponentFp32() {
        assertEquals(0, SpirvFloat16Pass.lowerFragment(shader("gl_FragCoord.z"), Set.of()).loweredIds());
        assertTrue(SpirvFloat16Pass.lowerFragment(shader("colour"), Set.of()).loweredIds() > 0);
    }

    @Test
    void typeLevelPassKeepsTheDepthComponentFp32() {
        assertEquals(0, SpirvFp16Convert.convertFragment(shader("gl_FragCoord.z"), Set.of()).converted());
        assertTrue(SpirvFp16Convert.convertFragment(shader("colour"), Set.of()).converted() > 0);
    }

    @Test
    void decorationPassKeepsTheDepthComponentFp32() {
        assertEquals(0, SpirvRelaxedPrecision.relaxFragment(shader("gl_FragCoord.z"), Set.of()).decorated());
        assertTrue(SpirvRelaxedPrecision.relaxFragment(shader("colour"), Set.of()).decorated() > 0);
    }

    /** The first step of every pack's screen-to-view conversion, applied to {@code source}. */
    private static int[] shader(String source) {
        byte[] spirv = ModShaderCompiler.compile("""
                #version 450
                layout(location = 0) in float colour;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    fragColor = vec4(%s * 2.0 - 1.0);
                }
                """.formatted(source), false);
        int[] words = new int[spirv.length / 4];
        ByteBuffer.wrap(spirv).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }
}
