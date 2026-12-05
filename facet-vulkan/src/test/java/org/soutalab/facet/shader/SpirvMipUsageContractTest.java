package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.compiler.FacetPackCompiler;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Contract tests for {@link FacetPackCompiler#spirvBindingsNeedingMips(int[])}:
 * verifies that constant-LOD-0-only sampling ({@code textureLod(..., 0.0)} and
 * {@code texelFetch(..., 0)}) skips mip-chain regeneration while non-zero explicit
 * LOD and implicit-LOD sampling preserve it.
 */
class SpirvMipUsageContractTest {

    private static int[] compileFragmentWords(String glsl) {
        byte[] bytes = ModShaderCompiler.compile(glsl, false);
        assertNotNull(bytes);
        int[] words = new int[bytes.length / 4];
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(words);
        return words;
    }

    @Test
    void explicitZeroLodAndTexelFetchZeroDoNotRequireMips() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 1) uniform sampler2D colortex1;
                layout(set = 0, binding = 2) uniform sampler2D colortex3;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 outColor;
                void main() {
                    vec3 a = textureLod(colortex1, uv, 0.0).rgb;
                    vec3 b = texelFetch(colortex3, ivec2(gl_FragCoord.xy), 0).rgb;
                    outColor = vec4(a + b, 1.0);
                }
                """;
        Set<Integer> needed = FacetPackCompiler.spirvBindingsNeedingMips(compileFragmentWords(glsl));
        assertFalse(needed.contains(1), "textureLod(..., 0.0) only reads mip 0");
        assertFalse(needed.contains(2), "texelFetch(..., 0) only reads mip 0");
    }

    @Test
    void nonZeroLodAndImplicitLodRequireMips() {
        String glsl = """
                #version 450
                layout(set = 0, binding = 1) uniform sampler2D colortex0;
                layout(set = 0, binding = 2) uniform sampler2D colortex1;
                layout(set = 0, binding = 3) uniform sampler2D colortex2;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 outColor;
                void main() {
                    vec3 a = textureLod(colortex0, uv, 2.0).rgb;
                    vec3 b = texture(colortex1, uv).rgb;
                    vec3 c = textureLod(colortex2, uv, 0.0).rgb;
                    outColor = vec4(a + b + c, 1.0);
                }
                """;
        Set<Integer> needed = FacetPackCompiler.spirvBindingsNeedingMips(compileFragmentWords(glsl));
        assertTrue(needed.contains(1), "textureLod(..., 2.0) requires mip chain");
        assertTrue(needed.contains(2), "implicit-LOD texture() requires mip chain");
        assertFalse(needed.contains(3), "textureLod(..., 0.0) on another sampler stays excluded");
    }
}
