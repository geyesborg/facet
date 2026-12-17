package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Issue #1822: the fullscreen optimizer's opaque-overwrite branch rewrote a
 * colour view to its {@code DONT_CARE}-load variant by allocating a fresh
 * {@code RenderTargetView} per attachment per pass. That variant is a pure
 * function of the input view (handle, format, store op), so it is now cached
 * per image in {@link PackAttachments.TargetImage} and served to
 * {@link PackFrameExecutor#optimizeFullscreenColorTargets} through a
 * name-keyed lookup; a lookup miss allocates exactly as before. These tests
 * run the production code paths device-free and pin instance identity for
 * the cached variant, the miss/fallback behaviour, and the cache's
 * invalidation when an image is rebound (handle change) or the store op
 * differs.
 */
class PackFullscreenDontCareViewCacheContractTest {

    private static ActiveRenderTargets.RenderTargetView view(long handle,
            ActiveRenderTargets.LoadOp loadOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, 37, loadOp, ActiveRenderTargets.StoreOp.STORE);
    }

    private static PackAttachments.TargetImage imageWithView(long handle) {
        PackAttachments.TargetImage image = new PackAttachments.TargetImage();
        image.view = handle;
        return image;
    }

    private static PackFrameExecutor.DontCareViewLookup lookupFor(
            PackAttachments.TargetImage image) {
        return (name, alternate, current) -> PackAttachments.dontCareViewFor(image, current);
    }

    @Test
    void dontCareViewIsCachedPerImageAndStoreOp() {
        PackAttachments.TargetImage image = imageWithView(101L);
        ActiveRenderTargets.RenderTargetView first =
                image.dontCareView(37, ActiveRenderTargets.StoreOp.STORE);
        assertSame(first, image.dontCareView(37, ActiveRenderTargets.StoreOp.STORE));
        assertEquals(101L, first.imageViewHandle());
        assertEquals(37, first.format());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, first.loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, first.storeOp());
        // A different store op is a different pure value: rebuilt, not shared.
        ActiveRenderTargets.RenderTargetView other =
                image.dontCareView(37, ActiveRenderTargets.StoreOp.DONT_CARE);
        assertNotSame(first, other);
        assertEquals(ActiveRenderTargets.StoreOp.DONT_CARE, other.storeOp());
    }

    @Test
    void dontCareViewRebuildsAfterRebind() {
        PackAttachments.TargetImage image = imageWithView(101L);
        ActiveRenderTargets.RenderTargetView first =
                image.dontCareView(37, ActiveRenderTargets.StoreOp.STORE);
        image.view = 202L;
        ActiveRenderTargets.RenderTargetView rebuilt =
                image.dontCareView(37, ActiveRenderTargets.StoreOp.STORE);
        assertNotSame(first, rebuilt);
        assertEquals(202L, rebuilt.imageViewHandle());
    }

    @Test
    void lookupMissesOnHandleMismatch() {
        PackAttachments.TargetImage image = imageWithView(101L);
        assertNull(PackAttachments.dontCareViewFor(image, view(999L,
                ActiveRenderTargets.LoadOp.CLEAR)));
        assertNull(PackAttachments.dontCareViewFor(null, view(101L,
                ActiveRenderTargets.LoadOp.CLEAR)));
    }

    @Test
    void optimizerServesTheCachedInstanceAcrossCalls() {
        PackAttachments.TargetImage image = imageWithView(101L);
        ActiveRenderTargets in = new ActiveRenderTargets(
                List.of(view(101L, ActiveRenderTargets.LoadOp.CLEAR)), null, 1920, 1080);
        PackFrameExecutor.DontCareViewLookup lookup = lookupFor(image);
        ActiveRenderTargets first = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, List.of("colortex0"), List.of(), null,
                true, false, -1, List.of(), lookup);
        ActiveRenderTargets second = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, List.of("colortex0"), List.of(), null,
                true, false, -1, List.of(), lookup);
        assertSame(first.colorAttachments().get(0), second.colorAttachments().get(0));
        assertSame(image.dontCareView(37, ActiveRenderTargets.StoreOp.STORE),
                first.colorAttachments().get(0));
    }

    @Test
    void optimizerFallsBackToAllocationOnLookupMiss() {
        PackAttachments.TargetImage image = imageWithView(101L);
        ActiveRenderTargets in = new ActiveRenderTargets(
                List.of(view(555L, ActiveRenderTargets.LoadOp.CLEAR)), null, 1920, 1080);
        ActiveRenderTargets out = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, List.of("colortex0"), List.of(), null,
                true, false, -1, List.of(), lookupFor(image));
        ActiveRenderTargets.RenderTargetView v = out.colorAttachments().get(0);
        assertEquals(555L, v.imageViewHandle());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, v.loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, v.storeOp());
    }
}
