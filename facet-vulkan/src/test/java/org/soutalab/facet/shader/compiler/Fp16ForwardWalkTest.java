package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Packs use one depth twice: as an operand of the view-space matrix product, and directly in the
 * linear-depth formula. The first use marks the depth for the backward walk, which must not stop
 * the forward walk from protecting the second.
 */
class Fp16ForwardWalkTest {

    private static final int DEPTH_BINDING = 0;

    @Test
    void depthStaysFp32WhenItIsAlsoAMatrixOperand() {
        assertEquals(0, lowered("vec4(depth * 2.0 - 1.0)"));
        assertEquals(0, lowered("view + vec4(depth * 2.0 - 1.0)"));
    }

    @Test
    void reprojectedCoordinateStaysFp32WhenItIsAlsoATextureCoordinate() {
        assertEquals(0, lowered("texture(history, view.xy / view.w) + vec4((uv - view.xy / view.w), 0.0, 0.0)"));
    }

    @Test
    void colourAfterADistanceFunctionStillLowers() {
        assertTrue(lowered("vec4(colour * exp(-length(view.xyz)))") > 0);
    }

    private static int lowered(String result) {
        byte[] spirv = ModShaderCompiler.compile("""
                #version 450
                layout(set = 0, binding = 0) uniform sampler2D depthtex0;
                layout(set = 0, binding = 1) uniform sampler2D history;
                layout(set = 0, binding = 2) uniform Matrices { mat4 inverseProjection; };
                layout(location = 0) in vec2 uv;
                layout(location = 1) in float colour;
                layout(location = 0) out vec4 fragColor;
                void main() {
                    float depth = texture(depthtex0, uv).r;
                    vec4 view = inverseProjection * vec4(uv, depth, 1.0);
                    fragColor = %s;
                }
                """.formatted(result), false);
        int[] words = new int[spirv.length / 4];
        ByteBuffer.wrap(spirv).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return SpirvFloat16Pass.lowerFragment(words, Set.of(DEPTH_BINDING)).loweredIds();
    }
}
