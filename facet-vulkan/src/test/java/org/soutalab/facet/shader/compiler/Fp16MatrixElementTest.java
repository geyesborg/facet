package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Packs that only need the diagonal of the inverse projection read its elements one by one, which
 * compiles to access chains into the matrix instead of a matrix load. Rounding those elements to
 * FP16 breaks the view position, because the last two z/w terms nearly cancel at a distance.
 */
class Fp16MatrixElementTest {

    private static final String[] ELEMENTS = {
            "vec4(inverse[0].x, inverse[1].y, inverse[2].zw)",
            "vec4(inverse[2].z * 2.0)",
            "cascades[1][2] * 2.0"
    };

    @Test
    void matrixElementsStayFp32InTheValuePass() {
        for (String element : ELEMENTS) {
            assertEquals(0, SpirvFloat16Pass.lowerFragment(compile(element), Set.of()).loweredIds(), element);
        }
    }

    @Test
    void matrixElementsAreProtectedInTheTypePass() {
        for (String element : ELEMENTS) {
            assertTrue(SpirvFp16Convert.convertFragment(compile(element), Set.of()).protectedIds() > 0, element);
        }
    }

    @Test
    void matrixElementsAreProtectedInTheDecorationPass() {
        for (String element : ELEMENTS) {
            assertTrue(SpirvRelaxedPrecision.relaxFragment(compile(element), Set.of()).protectedIds() > 0, element);
        }
    }

    @Test
    void plainUniformsStillLower() {
        for (String plain : new String[] {"tint * 2.0", "vec4(tints[1].x * 2.0)"}) {
            assertTrue(SpirvFloat16Pass.lowerFragment(compile(plain), Set.of()).loweredIds() > 0, plain);
            assertEquals(0, SpirvFp16Convert.convertFragment(compile(plain), Set.of()).protectedIds(), plain);
            assertEquals(0, SpirvRelaxedPrecision.relaxFragment(compile(plain), Set.of()).protectedIds(), plain);
        }
    }

    private static int[] compile(String result) {
        byte[] spirv = ModShaderCompiler.compile("""
                #version 450
                layout(set = 0, binding = 0) uniform Frame {
                    vec4 tint;
                    vec4 tints[2];
                    mat4 inverse;
                    mat4 cascades[2];
                };
                layout(location = 0) out vec4 fragColor;
                void main() {
                    fragColor = %s;
                }
                """.formatted(result), false);
        int[] words = new int[spirv.length / 4];
        ByteBuffer.wrap(spirv).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }
}
