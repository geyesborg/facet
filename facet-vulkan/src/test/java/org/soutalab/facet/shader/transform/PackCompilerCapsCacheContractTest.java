package org.soutalab.facet.shader.transform;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * BH20-C1: the transform cache and the keyword-hoist tables must follow the
 * capabilities of the compile in progress. Before the fix, the cache key
 * carried no capabilities at all and the hoist tables were frozen from
 * whichever caps were active at class initialisation, so a second compile
 * under different caps was served the first compile's output and hoist rules.
 *
 * <p>The probe is a fragment declaring {@code std430} at GLSL 330: the hoist
 * raises it to 430 only when the active caps support SSBO, so the negotiated
 * output version is a direct readout of which caps the transform ran under.
 */
class PackCompilerCapsCacheContractTest {

    private static final String VERTEX = """
            #version 330 core
            void main() { gl_Position = vec4(0.0); }
            """;

    private static final String FRAGMENT = """
            #version 330 core
            layout(std430, binding = 0) readonly buffer Data { float values[]; };
            out vec4 fragColor;
            void main() { fragColor = vec4(values[0]); }
            """;

    @AfterEach
    void restoreDefaultCaps() {
        PackCompilerCapabilities.setActive(PackCompilerCapabilities.DEFAULT_VULKAN_13);
    }

    @Test
    void cacheAndHoistRulesFollowTheActiveCapabilities() {
        PackCompilerCapabilities withSsbo = PackCompilerCapabilities.DEFAULT_VULKAN_13;
        PackCompilerCapabilities withoutSsbo = new PackCompilerCapabilities(
                true, false, true, true, false, true, 450, 8, 8, 8, true, true);

        PackCompilerCapabilities.setActive(withSsbo);
        Map<PatchShaderType, String> first = TransformPatcher.patchComposite(VERTEX, null, FRAGMENT);
        assertNotNull(first);
        String firstFragment = first.get(PatchShaderType.FRAGMENT);
        assertNotNull(firstFragment);
        assertTrue(firstFragment.contains("#version 430"), firstFragment);

        // Same sources, different caps: neither the cached entry nor the
        // frozen hoist tables of the first compile may leak into this one.
        PackCompilerCapabilities.setActive(withoutSsbo);
        Map<PatchShaderType, String> second = TransformPatcher.patchComposite(VERTEX, null, FRAGMENT);
        assertNotNull(second);
        String secondFragment = second.get(PatchShaderType.FRAGMENT);
        assertNotNull(secondFragment);
        assertTrue(secondFragment.contains("#version 330"), secondFragment);
        assertNotEquals(firstFragment, secondFragment);

        // Back under the first caps, the first compile's result is served again.
        PackCompilerCapabilities.setActive(withSsbo);
        Map<PatchShaderType, String> third = TransformPatcher.patchComposite(VERTEX, null, FRAGMENT);
        assertNotNull(third);
        assertEquals(firstFragment, third.get(PatchShaderType.FRAGMENT));
    }
}
