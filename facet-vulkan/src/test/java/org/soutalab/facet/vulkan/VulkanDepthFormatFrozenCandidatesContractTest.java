package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D16_UNORM;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D16_UNORM_S8_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D24_UNORM_S8_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT_S8_UINT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_X8_D24_UNORM_PACK32;

/**
 * The depth-candidate tables are frozen: {@code CANDIDATES} order is the preference contract
 * (stencil-bearing formats first) and {@code NAMES} names the candidate at the same index, so a
 * writable array would let any holder of the reference reorder the preference or misalign a name
 * with its format. Both tables are unmodifiable lists with the same members in the same order,
 * and the package accessors read them unchanged.
 */
class VulkanDepthFormatFrozenCandidatesContractTest {

    @Test
    void candidatesAreFrozenInPreferenceOrder() throws Exception {
        List<?> candidates = table("CANDIDATES");
        assertEquals(List.of(
                VK_FORMAT_D32_SFLOAT_S8_UINT,
                VK_FORMAT_D24_UNORM_S8_UINT,
                VK_FORMAT_D16_UNORM_S8_UINT,
                VK_FORMAT_D32_SFLOAT,
                VK_FORMAT_X8_D24_UNORM_PACK32,
                VK_FORMAT_D16_UNORM), candidates);
        assertFrozen(candidates);
    }

    @Test
    void namesAreFrozenAlignedWithCandidates() throws Exception {
        List<?> names = table("NAMES");
        assertEquals(List.of(
                "D32_SFLOAT_S8_UINT",
                "D24_UNORM_S8_UINT",
                "D16_UNORM_S8_UINT",
                "D32_SFLOAT",
                "X8_D24_UNORM_PACK32",
                "D16_UNORM"), names);
        assertFrozen(names);
        assertEquals(names.size(), VulkanDepthFormat.candidateCount());
        for (int i = 0; i < names.size(); i++) {
            assertEquals(names.get(i), VulkanDepthFormat.candidateNameAt(i),
                    "the name aligned with candidate " + i);
            assertEquals(VulkanDepthFormat.candidateAt(i),
                    VulkanDepthFormat.formatNamed(VulkanDepthFormat.candidateNameAt(i)),
                    "candidate " + i + " resolves by its aligned name");
        }
    }

    private static List<?> table(String fieldName) throws Exception {
        Field field = VulkanDepthFormat.class.getDeclaredField(fieldName);
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError(fieldName + " is not a frozen list: " + value);
        }
        return list;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void assertFrozen(List<?> list) {
        List raw = list;
        assertThrows(UnsupportedOperationException.class, () -> raw.add(null),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.set(0, null),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.remove(0),
                "the table must not shrink through a held reference");
    }
}
