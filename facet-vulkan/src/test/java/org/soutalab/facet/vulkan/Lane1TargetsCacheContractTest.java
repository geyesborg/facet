package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract for the Lane 1 terrain target ring cache (#1822): the production
 * {@link VulkanBackendAdapter.Lane1TargetsCache} is executed directly. The
 * borrowed swapchain colour view rotates per frame, so the cache must hold
 * every borrow view plus the owned fallback at once and return the identical
 * immutable record when a view comes round again - the single-slot cache it
 * replaces rebuilt the record on the first terrain pass of nearly every
 * borrowed frame. Every key field change must miss, eviction past capacity
 * must never serve a neighbour's targets, and a refused extent must leave
 * the cache exactly as it was.
 */
class Lane1TargetsCacheContractTest {

    private static final int COLOR_FORMAT = VK10.VK_FORMAT_B8G8R8A8_UNORM;
    private static final int DEPTH_FORMAT = VK10.VK_FORMAT_D24_UNORM_S8_UINT;
    private static final long DEPTH_VIEW = 5000L;

    private static ActiveRenderTargets fresh(long colorView, int colorFormat,
                                             long depthView, int depthFormat,
                                             int width, int height) {
        return new ActiveRenderTargets(
                java.util.List.of(new ActiveRenderTargets.RenderTargetView(
                        colorView, colorFormat,
                        ActiveRenderTargets.LoadOp.LOAD,
                        ActiveRenderTargets.StoreOp.STORE)),
                new ActiveRenderTargets.RenderTargetView(
                        depthView, depthFormat,
                        ActiveRenderTargets.LoadOp.LOAD,
                        ActiveRenderTargets.StoreOp.STORE),
                width, height);
    }

    @Test
    void rotatingBorrowViewsAndOwnedFallbackAllHitOnReturn() {
        VulkanBackendAdapter.Lane1TargetsCache cache =
                new VulkanBackendAdapter.Lane1TargetsCache();
        // Three swapchain borrow images plus the owned fallback image, one
        // terrain pass each in frame order, three layers per frame.
        long[] views = {2000L, 2001L, 2002L, 2003L};
        ActiveRenderTargets[] first = new ActiveRenderTargets[views.length];
        for (int frame = 0; frame < views.length; frame++) {
            for (int layer = 0; layer < 3; layer++) {
                ActiveRenderTargets targets = cache.getOrCreate(
                        views[frame], COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080);
                if (layer == 0) {
                    first[frame] = targets;
                } else {
                    assertSame(first[frame], targets,
                            "layers of one frame share the identical record");
                }
            }
        }
        // The rotation comes round: every view hits its own first record,
        // where the single-slot cache rebuilt on each frame's first pass.
        for (int frame = 0; frame < views.length; frame++) {
            assertSame(first[frame], cache.getOrCreate(
                    views[frame], COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080),
                    "view " + views[frame] + " must hit after a full rotation");
            assertEquals(fresh(views[frame], COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080),
                    first[frame], "cached record equals a fresh build");
        }
        // Exact contents: one LOAD/STORE colour attachment, LOAD/STORE depth.
        ActiveRenderTargets targets = first[0];
        assertEquals(1, targets.colorAttachments().size());
        assertEquals(2000L, targets.colorAttachments().get(0).imageViewHandle());
        assertEquals(COLOR_FORMAT, targets.colorAttachments().get(0).format());
        assertEquals(ActiveRenderTargets.LoadOp.LOAD,
                targets.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE,
                targets.colorAttachments().get(0).storeOp());
        assertNotNull(targets.depthAttachment());
        assertEquals(DEPTH_VIEW, targets.depthAttachment().imageViewHandle());
        assertEquals(DEPTH_FORMAT, targets.depthAttachment().format());
        assertEquals(ActiveRenderTargets.LoadOp.LOAD, targets.depthAttachment().loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, targets.depthAttachment().storeOp());
        assertEquals(1920, targets.width());
        assertEquals(1080, targets.height());
    }

    @Test
    void everyKeyFieldChangeMissesInBothFillOrders() {
        for (boolean reversed : new boolean[] {false, true}) {
            VulkanBackendAdapter.Lane1TargetsCache cache =
                    new VulkanBackendAdapter.Lane1TargetsCache();
            ActiveRenderTargets base = cache.getOrCreate(
                    2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080);
            long[][] variants = {
                    // colorView, colorFormat, depthView, depthFormat, width, height
                    {2001L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080},
                    {2000L, VK10.VK_FORMAT_R8G8B8A8_UNORM, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080},
                    {2000L, COLOR_FORMAT, DEPTH_VIEW + 1, DEPTH_FORMAT, 1920, 1080},
                    {2000L, COLOR_FORMAT, DEPTH_VIEW, VK10.VK_FORMAT_D32_SFLOAT, 1920, 1080},
                    {2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1921, 1080},
                    {2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1081},
            };
            for (int i = 0; i < variants.length; i++) {
                long[] v = variants[reversed ? variants.length - 1 - i : i];
                ActiveRenderTargets variant = cache.getOrCreate(
                        v[0], (int) v[1], v[2], (int) v[3], (int) v[4], (int) v[5]);
                assertNotSame(base, variant, "key field change " + i + " must miss");
                assertEquals(fresh(v[0], (int) v[1], v[2], (int) v[3], (int) v[4], (int) v[5]),
                        variant, "variant " + i + " carries its own key");
            }
            // Base plus six variants fit the ring, so the base tuple still hits.
            assertSame(base, cache.getOrCreate(
                    2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080));
        }
    }

    @Test
    void evictionPastCapacityNeverServesStaleOrNeighbourTargets() {
        VulkanBackendAdapter.Lane1TargetsCache cache =
                new VulkanBackendAdapter.Lane1TargetsCache();
        ActiveRenderTargets base = cache.getOrCreate(
                2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080);
        for (int i = 0; i < VulkanBackendAdapter.Lane1TargetsCache.CAPACITY * 2; i++) {
            ActiveRenderTargets entry = cache.getOrCreate(
                    4000L + i, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 800, 600);
            assertEquals(4000L + i, entry.colorAttachments().get(0).imageViewHandle());
            assertEquals(800, entry.width());
            assertEquals(600, entry.height());
        }
        // The base tuple was evicted; re-asking rebuilds its exact record
        // rather than returning a surviving neighbour's.
        ActiveRenderTargets rebuilt = cache.getOrCreate(
                2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080);
        assertNotSame(base, rebuilt);
        assertEquals(base, rebuilt);
        assertSame(rebuilt, cache.getOrCreate(
                2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080));
    }

    @Test
    void refusedExtentThrowsAndLeavesCacheUnchanged() {
        VulkanBackendAdapter.Lane1TargetsCache cache =
                new VulkanBackendAdapter.Lane1TargetsCache();
        ActiveRenderTargets base = cache.getOrCreate(
                2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080);
        assertThrows(IllegalArgumentException.class, () -> cache.getOrCreate(
                2001L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 0, 1080),
                "zero width is refused by the record, as before");
        assertThrows(IllegalArgumentException.class, () -> cache.getOrCreate(
                2001L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, -1),
                "negative height is refused by the record, as before");
        assertSame(base, cache.getOrCreate(
                2000L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080),
                "a refused build moves no cache state");
        // The refused tuple was not cached half-built: its valid form builds
        // fresh and then hits.
        ActiveRenderTargets valid = cache.getOrCreate(
                2001L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080);
        assertEquals(fresh(2001L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080), valid);
        assertSame(valid, cache.getOrCreate(
                2001L, COLOR_FORMAT, DEPTH_VIEW, DEPTH_FORMAT, 1920, 1080));
    }

    @Test
    void zeroDepthHandleKeepsTheSeatsNonNullDepthAttachment() {
        // Both terrain seats always attach a depth view record, even when the
        // handle reads 0; the ring preserves that shape exactly rather than
        // adopting the publication cache's null-depth form.
        VulkanBackendAdapter.Lane1TargetsCache cache =
                new VulkanBackendAdapter.Lane1TargetsCache();
        ActiveRenderTargets targets = cache.getOrCreate(
                2000L, COLOR_FORMAT, 0L, DEPTH_FORMAT, 1920, 1080);
        assertNotNull(targets.depthAttachment());
        assertEquals(0L, targets.depthAttachment().imageViewHandle());
        assertEquals(fresh(2000L, COLOR_FORMAT, 0L, DEPTH_FORMAT, 1920, 1080), targets);
    }
}
