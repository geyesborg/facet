package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_COMPUTE_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_GRAPHICS_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_SPARSE_BINDING_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_TRANSFER_BIT;

/**
 * Contract tests for v0.4.1 #10b dedicated compute queue selection and compatibility fallback
 * across all four target GPU topologies (RX 6400 RADV, UHD 630 ANV, HD 620 ANV, Mali r49p1).
 */
class AsyncComputeQueueSelectionContractTest {
    private static final int GCT = VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_COMPUTE_BIT | VK_QUEUE_TRANSFER_BIT;
    private static final int GCTS = GCT | VK_QUEUE_SPARSE_BINDING_BIT;
    private static final int CTS = VK_QUEUE_COMPUTE_BIT | VK_QUEUE_TRANSFER_BIT | VK_QUEUE_SPARSE_BINDING_BIT;
    private static final int CT = VK_QUEUE_COMPUTE_BIT | VK_QUEUE_TRANSFER_BIT;
    private static final int C = VK_QUEUE_COMPUTE_BIT;

    @Test
    void rx6400RadvSelectsDedicatedComputeFamily() {
        // AMD Radeon RX 6400 (RADV Navi 24): Family 0 universal (count=1), Family 1 ACE compute (count=4).
        int[] flags = {GCTS, CTS};
        int[] counts = {1, 4};
        int graphics = QueueFamilySelection.chooseQueueFamily(flags, counts, null);
        assertEquals(0, graphics);
        int compute = QueueFamilySelection.chooseDedicatedComputeQueueFamily(flags, counts, graphics);
        assertEquals(1, compute);
        assertTrue(QueueFamilySelection.shouldUseDedicatedCompute(compute, true, null));
        assertEquals("dedicated", QueueFamilySelection.asyncComputeFallbackReason(compute, true, null));
    }

    @Test
    void uhd630AndHd620AnvFallBackToSingleQueue() {
        // Intel UHD 630 / HD 620 (Mesa ANV Gen9.5): single universal RCS queue family.
        int[] flags = {GCT};
        int[] counts = {1};
        int graphics = QueueFamilySelection.chooseQueueFamily(flags, counts, null);
        assertEquals(0, graphics);
        int compute = QueueFamilySelection.chooseDedicatedComputeQueueFamily(flags, counts, graphics);
        assertEquals(-1, compute);
        assertFalse(QueueFamilySelection.shouldUseDedicatedCompute(compute, true, null));
        assertEquals("no-dedicated-compute-family",
                QueueFamilySelection.asyncComputeFallbackReason(compute, true, null));
    }

    @Test
    void maliR49p1SingleAndDualQueueUnifiedFamilyFallsBackToSingleQueue() {
        // ARM Mali r49p1 (Valhall TBDR): unified family (queueCount=1 or vendor-wrapped queueCount=2).
        int[] flags = {GCT};
        assertEquals(-1, QueueFamilySelection.chooseDedicatedComputeQueueFamily(flags, new int[]{1}, 0));
        assertEquals(-1, QueueFamilySelection.chooseDedicatedComputeQueueFamily(flags, new int[]{2}, 0));
        // Even if a second graphics-capable family is exposed, it is not a dedicated compute engine.
        assertEquals(-1, QueueFamilySelection.chooseDedicatedComputeQueueFamily(
                new int[]{GCT, GCT}, new int[]{1, 1}, 0));
    }

    @Test
    void prefersComputeWithTransferOverBareComputeOnly() {
        int[] flags = {GCT, C, CT};
        int[] counts = {1, 2, 2};
        assertEquals(2, QueueFamilySelection.chooseDedicatedComputeQueueFamily(flags, counts, 0));
        // When only bare compute exists, it is still selected.
        assertEquals(1, QueueFamilySelection.chooseDedicatedComputeQueueFamily(
                new int[]{GCT, C}, new int[]{1, 2}, 0));
    }

    @Test
    void skipsZeroCountComputeFamilies() {
        assertEquals(-1, QueueFamilySelection.chooseDedicatedComputeQueueFamily(
                new int[]{GCT, CT}, new int[]{1, 0}, 0));
        assertEquals(2, QueueFamilySelection.chooseDedicatedComputeQueueFamily(
                new int[]{GCT, CT, CT}, new int[]{1, 0, 1}, 0));
    }

    @Test
    void probeFlagCanForceFallbackForAbBenchmarking() {
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag(null));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag(""));
        assertTrue(QueueFamilySelection.isAsyncComputeEnabledFlag("true"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("false"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("FALSE"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("off"));
        assertFalse(QueueFamilySelection.isAsyncComputeEnabledFlag("0"));

        assertFalse(QueueFamilySelection.shouldUseDedicatedCompute(1, true, "false"));
        assertEquals("disabled-by-flag", QueueFamilySelection.asyncComputeFallbackReason(1, true, "false"));
    }

    @Test
    void missingTimelineSemaphoreForcesSingleQueueFallback() {
        assertFalse(QueueFamilySelection.shouldUseDedicatedCompute(1, false, null));
        assertEquals("no-timeline-semaphore", QueueFamilySelection.asyncComputeFallbackReason(1, false, null));
    }
}
