package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.shader.BlendStateSpec;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for the #1822 next16 seats: the swapchain {@code DONT_CARE}
 * colour view cache in {@link PackFrameExecutor} and the retired-buffer
 * sweeps that replaced the capturing {@code removeIf} lambdas in
 * {@link PackGpuVertexRepack#beginFrame} and {@link PackRepackCache#beginFrame}.
 * All device-free: retired entries carry a null buffer and a recording
 * closer stands in for the device close.
 */
class Pack1822Next16ContractTest {

    private static ActiveRenderTargets.RenderTargetView view(
            long handle, int format, ActiveRenderTargets.StoreOp storeOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, format, ActiveRenderTargets.LoadOp.LOAD, storeOp);
    }

    @Test
    void swapchainCacheReturnsSameInstanceForSameImage() {
        PackFrameExecutor.SwapchainDontCareViewCache cache =
                new PackFrameExecutor.SwapchainDontCareViewCache();
        var first = cache.dontCareView(view(777L, 37, ActiveRenderTargets.StoreOp.STORE));
        var second = cache.dontCareView(view(777L, 37, ActiveRenderTargets.StoreOp.STORE));
        assertSame(first, second);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, first.loadOp());
        assertEquals(777L, first.imageViewHandle());
        assertEquals(37, first.format());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, first.storeOp());
    }

    @Test
    void swapchainCacheSeparatesImagesAndRebuildsOnFormatOrStoreChange() {
        PackFrameExecutor.SwapchainDontCareViewCache cache =
                new PackFrameExecutor.SwapchainDontCareViewCache();
        var a = cache.dontCareView(view(1L, 37, ActiveRenderTargets.StoreOp.STORE));
        var b = cache.dontCareView(view(2L, 37, ActiveRenderTargets.StoreOp.STORE));
        assertNotSame(a, b);
        var reformatted = cache.dontCareView(view(1L, 44, ActiveRenderTargets.StoreOp.STORE));
        assertNotSame(a, reformatted);
        assertEquals(44, reformatted.format());
        // The rebuilt entry is the one now cached for that handle.
        assertSame(reformatted, cache.dontCareView(view(1L, 44, ActiveRenderTargets.StoreOp.STORE)));
        var dontStore = cache.dontCareView(view(1L, 44, ActiveRenderTargets.StoreOp.DONT_CARE));
        assertNotSame(reformatted, dontStore);
        assertEquals(ActiveRenderTargets.StoreOp.DONT_CARE, dontStore.storeOp());
    }

    @Test
    void swapchainOptimizerServesCachedViewAcrossPasses() {
        PackFrameExecutor.SwapchainDontCareViewCache cache =
                new PackFrameExecutor.SwapchainDontCareViewCache();
        var swapColor = view(777L, 37, ActiveRenderTargets.StoreOp.STORE);
        var swapDepth = view(888L, 126, ActiveRenderTargets.StoreOp.STORE);
        var swapchain = new ActiveRenderTargets(List.of(swapColor), swapDepth, 1920, 1080);
        var first = PackFrameExecutor.optimizeSwapchainColorTargets(
                swapchain, BlendStateSpec.opaque(1), true, false, cache);
        var second = PackFrameExecutor.optimizeSwapchainColorTargets(
                swapchain, BlendStateSpec.opaque(1), true, false, cache);
        assertSame(first.colorAttachments().get(0), second.colorAttachments().get(0));
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                first.colorAttachments().get(0).loadOp());
    }

    @Test
    void gpuRepackSweepBoundaryOrderAndEmpty() {
        List<PackGpuVertexRepack.RetiredBuffer> retired = new ArrayList<>();
        List<PackGpuVertexRepack.RetiredBuffer> closed = new ArrayList<>();
        PackGpuVertexRepack.sweepRetiredBuffers(retired, 100L, 3, closed::add);
        assertTrue(retired.isEmpty());
        assertTrue(closed.isEmpty());

        var boundary = new PackGpuVertexRepack.RetiredBuffer(null, 97L); // delta 3, survives
        var expiredA = new PackGpuVertexRepack.RetiredBuffer(null, 90L);
        var expiredB = new PackGpuVertexRepack.RetiredBuffer(null, 96L); // delta 4, expires
        retired.addAll(List.of(expiredA, boundary, expiredB));
        PackGpuVertexRepack.sweepRetiredBuffers(retired, 100L, 3, closed::add);
        assertEquals(List.of(boundary), retired);
        assertEquals(List.of(expiredA, expiredB), closed);
    }

    @Test
    void repackCacheSweepBoundaryOrderAndEmpty() {
        List<PackRepackCache.RetiredBuffer> retired = new ArrayList<>();
        List<PackRepackCache.RetiredBuffer> closed = new ArrayList<>();
        PackRepackCache.sweepRetiredBuffers(retired, 100L, 3, closed::add);
        assertTrue(retired.isEmpty());
        assertTrue(closed.isEmpty());

        var boundary = new PackRepackCache.RetiredBuffer(null, 97L);
        var expiredA = new PackRepackCache.RetiredBuffer(null, 90L);
        var expiredB = new PackRepackCache.RetiredBuffer(null, 96L);
        retired.addAll(List.of(expiredA, boundary, expiredB));
        PackRepackCache.sweepRetiredBuffers(retired, 100L, 3, closed::add);
        assertEquals(List.of(boundary), retired);
        assertEquals(List.of(expiredA, expiredB), closed);
    }
}
