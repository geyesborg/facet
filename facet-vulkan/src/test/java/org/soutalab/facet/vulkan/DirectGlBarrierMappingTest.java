package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK13;

/**
 * The GL barrier-bit translation (bundle I): each named bit lands on the stages and
 * accesses its ordering covers, an unnamed bit widens to the strongest barrier rather
 * than being dropped, and a zero bitmask is GL's no-op - all zeros, so the sink records
 * nothing for it.
 */
final class DirectGlBarrierMappingTest {

    private static final int GL_SHADER_STORAGE_BARRIER_BIT = 0x00002000;
    private static final int GL_TRANSFORM_FEEDBACK_BARRIER_BIT = 0x00000800;
    private static final int GL_UNIFORM_BARRIER_BIT = 0x00000004;
    private static final int GL_ALL_BARRIER_BITS = 0xFFFFFFFF;

    @Test
    void aZeroBitmaskMapsToNoBarrier() {
        long[] masks = DirectGlBarrierMapping.map(0);
        assertEquals(0L, masks[0]);
        assertEquals(0L, masks[1]);
        assertEquals(0L, masks[2]);
        assertEquals(0L, masks[3]);
    }

    @Test
    void shaderStorageOrdersComputeAndGraphicsStorageAccess() {
        long[] masks = DirectGlBarrierMapping.map(GL_SHADER_STORAGE_BARRIER_BIT);
        assertTrue((masks[0] & VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT) != 0,
                "producer side includes compute");
        assertTrue((masks[1] & VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT) != 0,
                "producer side waits for storage writes");
        assertTrue((masks[2] & VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT) != 0,
                "consumer side includes compute");
        assertTrue((masks[3] & VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT) != 0,
                "consumer side makes storage reads visible-to");
        assertTrue((masks[3] & VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT) != 0,
                "consumer side also covers later storage writes (read-write ordering)");
    }

    @Test
    void uniformOrdersPriorWritesBeforeShaderUniformReads() {
        long[] masks = DirectGlBarrierMapping.map(GL_UNIFORM_BARRIER_BIT);
        assertEquals(VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, masks[0]);
        assertTrue((masks[1] & VK13.VK_ACCESS_2_MEMORY_WRITE_BIT) != 0);
        assertTrue((masks[3] & VK13.VK_ACCESS_2_UNIFORM_READ_BIT) != 0);
    }

    @Test
    void transformFeedbackOrdersFeedbackWritesBeforeVertexInputReads() {
        long[] masks = DirectGlBarrierMapping.map(GL_TRANSFORM_FEEDBACK_BARRIER_BIT);
        assertTrue((masks[0] & KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFORM_FEEDBACK_BIT_EXT) != 0,
                "producer side is the transform feedback stage");
        assertTrue((masks[1] & KHRSynchronization2.VK_ACCESS_2_TRANSFORM_FEEDBACK_WRITE_BIT_EXT) != 0,
                "producer side waits for transform feedback writes");
        assertTrue((masks[2] & VK13.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT) != 0,
                "consumer side is vertex input");
        assertTrue((masks[3] & VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT) != 0,
                "consumer side covers attribute reads of the captured output");
    }

    @Test
    void allBarrierBitsIsTheFullBarrier() {
        long[] masks = DirectGlBarrierMapping.map(GL_ALL_BARRIER_BITS);
        assertTrue((masks[0] & VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT) != 0);
        assertTrue((masks[2] & VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT) != 0);
        assertTrue((masks[1] & VK13.VK_ACCESS_2_MEMORY_READ_BIT) != 0);
        assertTrue((masks[1] & VK13.VK_ACCESS_2_MEMORY_WRITE_BIT) != 0);
        assertTrue((masks[3] & VK13.VK_ACCESS_2_MEMORY_READ_BIT) != 0);
        assertTrue((masks[3] & VK13.VK_ACCESS_2_MEMORY_WRITE_BIT) != 0);
    }

    @Test
    void mapIntoWritesTheSameMasksIntoTheCallersArray() {
        int[] patterns = {0, GL_SHADER_STORAGE_BARRIER_BIT, GL_UNIFORM_BARRIER_BIT,
                GL_TRANSFORM_FEEDBACK_BARRIER_BIT, 0x00010000, GL_ALL_BARRIER_BITS,
                GL_SHADER_STORAGE_BARRIER_BIT | GL_UNIFORM_BARRIER_BIT};
        long[] scratch = new long[4];
        for (int bits : patterns) {
            assertSame(scratch, DirectGlBarrierMapping.mapInto(bits, scratch),
                    "mapInto returns the caller's array");
            assertArrayEquals(DirectGlBarrierMapping.map(bits), scratch,
                    "mapInto agrees with map for bits 0x" + Integer.toHexString(bits));
        }
    }

    @Test
    void mapIntoFullyOverwritesAPreviousMapping() {
        long[] scratch = new long[4];
        DirectGlBarrierMapping.mapInto(GL_ALL_BARRIER_BITS, scratch);
        DirectGlBarrierMapping.mapInto(0, scratch);
        assertArrayEquals(new long[4], scratch,
                "no stage or access bit survives from the previous caller's mapping");
    }

    @Test
    void anUnnamedBitWidensInsteadOfVanishing() {
        long[] masks = DirectGlBarrierMapping.map(0x00010000);
        assertTrue((masks[0] & VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT) != 0);
        assertTrue((masks[2] & VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT) != 0);
        assertTrue((masks[1] & VK13.VK_ACCESS_2_MEMORY_WRITE_BIT) != 0);
        assertTrue((masks[3] & VK13.VK_ACCESS_2_MEMORY_READ_BIT) != 0);
    }
}
