package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for issue #1879: the main depth seed's descriptor write must
 * declare {@code descriptorCount(1)}.
 *
 * <p>The seat is device-bound (it builds a {@code VkWriteDescriptorSet} on a
 * live device inside frame recording), so it cannot execute without a GPU;
 * the shape of the write itself is the contract, per AGENTS.md. The measured
 * failure on tip 946a03908 (RX 6400 leg, gvcr2 pack) was a calloc-zeroed
 * count: validation reported
 * {@code VUID-VkWriteDescriptorSet-descriptorCount-arraylength} ten times,
 * the depth sampler descriptor was never written, the following draws tripped
 * {@code VUID-vkCmdDraw-None-08114} (descriptor never updated), terrain was
 * missing from every presented frame, and the frame submit ended in
 * {@code VK_ERROR_DEVICE_LOST}.
 */
class PackMainDepthSeedDescriptorWriteContractTest {

    @Test
    void depthSeedWriteDeclaresDescriptorCount() throws IOException {
        Path source = Paths.get("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackMainDepthSeed.java");
        if (!Files.exists(source)) {
            source = Paths.get("src/main/java/org/soutalab/facet/vulkan/pack/PackMainDepthSeed.java");
        }
        String text = Files.readString(source);
        int writeAt = text.indexOf("VkWriteDescriptorSet.Buffer write = VkWriteDescriptorSet.calloc(1, stack);");
        assertTrue(writeAt >= 0, "depth seed descriptor write not found");
        int updateAt = text.indexOf("vkUpdateDescriptorSets", writeAt);
        assertTrue(updateAt > writeAt, "depth seed vkUpdateDescriptorSets not found");
        String block = text.substring(writeAt, updateAt);
        assertTrue(block.contains(".descriptorCount(1)"),
                "depth seed write must declare descriptorCount(1); a zero count makes "
                        + "vkUpdateDescriptorSets invalid and leaves the set unwritten (#1879)");
        assertTrue(block.contains(".descriptorType(VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER)"),
                "depth seed write must stay a combined image sampler write");
    }
}
