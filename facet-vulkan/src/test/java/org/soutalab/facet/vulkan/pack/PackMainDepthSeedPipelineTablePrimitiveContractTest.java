package org.soutalab.facet.vulkan.pack;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 72 under #1822: {@code pipelineFor} reads the per-depth-format
 * pipeline table on every depth-seed record, so the table is a primitive
 * fastutil map keyed by the VkFormat instead of a boxed {@code HashMap}. The
 * answers must stay exact: an unrecorded format is distinguishable from every
 * recorded one, including a recorded {@code VK_NULL_HANDLE}, exactly as the
 * boxed table's {@code null} distinguished them, and a failed creation stays
 * unrecorded so the next record retries it.
 */
class PackMainDepthSeedPipelineTablePrimitiveContractTest {

    private static Int2LongOpenHashMap table(PackMainDepthSeed seed) throws Exception {
        Field field = PackMainDepthSeed.class.getDeclaredField("pipelinesByDepthFormat");
        field.setAccessible(true);
        Object raw = field.get(seed);
        assertTrue(raw instanceof Int2LongOpenHashMap,
                "pipelinesByDepthFormat must be a primitive Int2Long table, was " + raw.getClass());
        return (Int2LongOpenHashMap) raw;
    }

    @Test
    void pipelineTableIsPrimitiveAndAbsentIsNotAHandle() throws Exception {
        // The constructor only stores the context; no device is touched here.
        PackMainDepthSeed seed = new PackMainDepthSeed(null);
        Int2LongOpenHashMap pipelines = table(seed);
        int format = VK10.VK_FORMAT_D32_SFLOAT;
        assertEquals(-1L, pipelines.get(format), "unrecorded format answers the absent sentinel");
        pipelines.put(format, VK10.VK_NULL_HANDLE);
        assertEquals(VK10.VK_NULL_HANDLE, pipelines.get(format),
                "a recorded VK_NULL_HANDLE still answers 0, not the absent sentinel");
        pipelines.put(format, 0x1234_5678L);
        assertEquals(0x1234_5678L, pipelines.get(format), "recorded handle answers whole");
        assertEquals(-1L, pipelines.get(VK10.VK_FORMAT_D24_UNORM_S8_UINT),
                "a neighbouring unrecorded format stays absent");
    }

    @Test
    void closeClearsTheTableBackToAbsent() throws Exception {
        PackMainDepthSeed seed = new PackMainDepthSeed(null);
        Int2LongOpenHashMap pipelines = table(seed);
        pipelines.put(VK10.VK_FORMAT_D32_SFLOAT, 0x1234_5678L);
        pipelines.put(VK10.VK_FORMAT_D24_UNORM_S8_UINT, 0x9abc_def0L);
        // Null context: close() destroys nothing and still clears the table.
        seed.close();
        assertTrue(pipelines.isEmpty(), "close() clears every recorded pipeline");
        assertEquals(-1L, pipelines.get(VK10.VK_FORMAT_D32_SFLOAT),
                "a cleared format answers the absent sentinel again");
    }
}
