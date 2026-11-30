package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The centre-depth upload's entry barrier contract (diagnosis PACK-WAVE4-BSL
 * seat D): the first upload keeps the TOP_OF_PIPE form beside an empty access
 * mask - the only legal pairing for that stage - while a re-upload waits on
 * the fragment and compute stages that read the value, with the shader-read
 * access those stages perform. The old re-upload form (TOP_OF_PIPE beside
 * SHADER_READ) was VUID-02819 on every second upload of a run.
 */
class PackCenterDepthUploadBarrierTest {

    @Test
    void firstUploadKeepsTheTopOfPipeForm() {
        int[] barrier = PackTextures.centerDepthUploadEntryBarrier(true);
        assertEquals(VK10.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, barrier[0],
                "the first upload has no reader to wait for");
        assertEquals(0, barrier[1],
                "TOP_OF_PIPE supports no access mask: the source access stays empty");
    }

    @Test
    void reuploadWaitsOnTheReadingStages() {
        int[] barrier = PackTextures.centerDepthUploadEntryBarrier(false);
        assertNotEquals(VK10.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, barrier[0],
                "a re-upload may not name TOP_OF_PIPE beside a source access");
        assertTrue((barrier[0] & VK10.VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT) != 0,
                "the fragment consumers of the centre-depth value are waited on");
        assertTrue((barrier[0] & VK10.VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT) != 0,
                "the compute consumers of the centre-depth value are waited on");
        assertEquals(VK10.VK_ACCESS_SHADER_READ_BIT, barrier[1],
                "the waited-on accesses are the readers' shader reads");
    }
}
