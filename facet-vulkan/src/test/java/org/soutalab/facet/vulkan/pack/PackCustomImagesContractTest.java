package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R8G8B8A8_SINT;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R8G8B8A8_UINT;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R32_SFLOAT;
import static org.lwjgl.vulkan.VK13.VK_FORMAT_R32_UINT;

/**
 * The custom-image addressing and format contracts (shadow hunt H2-03 /
 * C4-07): every spec is reachable under both its image name and its sampler
 * name, a name two specs claim is refused instead of silently resolving to
 * one of them, and the integer-format classification the executor's sampler
 * choice reads covers the *_UINT / *_SINT family and nothing else.
 */
class PackCustomImagesContractTest {

    private static PackExecutionPlan.CustomImageSpec spec(String name, String samplerName) {
        return new PackExecutionPlan.CustomImageSpec(
                name, samplerName, VK_FORMAT_R8G8B8A8_UNORM, 64, 64, 1, false, 0f, 0f);
    }

    @Test
    void nameIndexRegistersBothSpellingsOfEverySpec() {
        Map<String, Integer> index = PackCustomImages.nameIndex(List.of(
                spec("voxelimg", "voxelSampler"),
                spec("lightimg", "lightimg")));
        assertEquals(0, index.get("voxelimg"), "storage access spells the image name");
        assertEquals(0, index.get("voxelSampler"), "sampled access spells the sampler name");
        assertEquals(1, index.get("lightimg"),
                "a spec whose two names agree claims the key once");
        assertEquals(3, index.size());
    }

    @Test
    void nameIndexRefusesANameClaimedByTwoSpecs() {
        IllegalStateException failure = assertThrows(IllegalStateException.class, () ->
                PackCustomImages.nameIndex(List.of(
                        spec("shared", "firstSampler"),
                        spec("other", "shared"))));
        assertTrue(failure.getMessage().contains("shared"),
                "the refusal names the contested key: " + failure.getMessage());
        assertTrue(failure.getMessage().contains("other"),
                "the refusal names both images: " + failure.getMessage());
    }

    @Test
    void integerFormatsClassifyAsInteger() {
        assertTrue(PackCustomImages.isIntegerFormat(VK_FORMAT_R8G8B8A8_UINT));
        assertTrue(PackCustomImages.isIntegerFormat(VK_FORMAT_R8G8B8A8_SINT));
        assertTrue(PackCustomImages.isIntegerFormat(VK_FORMAT_R32_UINT));
    }

    @Test
    void floatAndUnormFormatsDoNotClassifyAsInteger() {
        assertFalse(PackCustomImages.isIntegerFormat(VK_FORMAT_R8G8B8A8_UNORM));
        assertFalse(PackCustomImages.isIntegerFormat(VK_FORMAT_R32_SFLOAT));
        assertFalse(PackCustomImages.isIntegerFormat(0), "VK_FORMAT_UNDEFINED is not integer");
    }
}
