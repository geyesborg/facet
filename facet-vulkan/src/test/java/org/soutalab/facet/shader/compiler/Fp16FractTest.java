package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pack dither patterns take the fraction of a number built from the screen position. FP16 cannot
 * hold that number, so the fraction has to be taken before the value is narrowed.
 */
class Fp16FractTest {

    private static final int OP_EXT_INST = 12;
    private static final int OP_TYPE_FLOAT = 22;
    private static final int GLSL_FRACT = 10;

    @Test
    void fractOfAScreenPositionIsTakenInFp32() {
        SpirvFloat16Pass.Result result = SpirvFloat16Pass.lowerFragment(compile("""
                #version 450
                layout(location = 0) in vec3 colour;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    vec2 cell = floor(gl_FragCoord.xy);
                    float dither = fract(cell.x * 0.5 + cell.y * cell.y * 0.75);
                    fragColor = vec4(colour * 0.5 + (dither - 0.5) / 384.0, 1.0);
                }
                """), Set.of());

        assertTrue(result.loweredIds() > 0, "the colour maths around the dither must still lower");
        assertEquals(0, fp16Fracts(result.words()));
    }

    private static int fp16Fracts(int[] words) {
        Set<Integer> fp16Types = new HashSet<>();
        int fracts = 0;
        int seen = 0;
        for (int i = 5; i < words.length; i += words[i] >>> 16) {
            int op = words[i] & 0xFFFF;
            if (op == OP_TYPE_FLOAT && words[i + 2] == 16) {
                fp16Types.add(words[i + 1]);
            } else if (op == OP_EXT_INST && words[i + 4] == GLSL_FRACT) {
                seen++;
                fracts += fp16Types.contains(words[i + 1]) ? 1 : 0;
            }
        }
        assertEquals(1, seen, "the shader has exactly one fract");
        return fracts;
    }

    private static int[] compile(String source) {
        byte[] spirv = ModShaderCompiler.compile(source, false);
        int[] words = new int[spirv.length / 4];
        ByteBuffer.wrap(spirv).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }
}
