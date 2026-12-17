package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contracts for the #1822 next17 seats in {@link PackFrameExecutor}: the
 * read-only Early-Z wrap cache. All device-free: the cache is a pure
 * function of the base targets and the read-only depth view identity.
 */
class Pack1822Next17ContractTest {

    private static ActiveRenderTargets.RenderTargetView view(
            long handle, int format, ActiveRenderTargets.LoadOp loadOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, format, loadOp, ActiveRenderTargets.StoreOp.STORE);
    }

    private static ActiveRenderTargets base(long colorHandle, int width, int height) {
        return new ActiveRenderTargets(
                List.of(view(colorHandle, 37, ActiveRenderTargets.LoadOp.LOAD)),
                view(999L, 126, ActiveRenderTargets.LoadOp.LOAD), width, height);
    }

    @Test
    void wrapServesSameInstanceForValueEqualBaseAndDepth() {
        PackFrameExecutor.EarlyZWrapCache cache = new PackFrameExecutor.EarlyZWrapCache();
        var first = cache.wrap(base(111L, 1920, 1080), 555L, 126);
        // A freshly built but value-equal base (the per-pass shape) still hits.
        var second = cache.wrap(base(111L, 1920, 1080), 555L, 126);
        assertSame(first, second);
        assertSame(first.depthAttachment(), second.depthAttachment());
        assertEquals(555L, first.depthAttachment().imageViewHandle());
        assertEquals(126, first.depthAttachment().format());
        assertEquals(ActiveRenderTargets.LoadOp.LOAD, first.depthAttachment().loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.NONE, first.depthAttachment().storeOp());
        assertEquals(base(111L, 1920, 1080).colorAttachments(), first.colorAttachments());
        assertEquals(1920, first.width());
        assertEquals(1080, first.height());
    }

    @Test
    void wrapRebuildsOnDepthColorOrSizeChange() {
        PackFrameExecutor.EarlyZWrapCache cache = new PackFrameExecutor.EarlyZWrapCache();
        var first = cache.wrap(base(111L, 1920, 1080), 555L, 126);

        var otherDepth = cache.wrap(base(111L, 1920, 1080), 556L, 126);
        assertNotSame(first, otherDepth);
        assertEquals(556L, otherDepth.depthAttachment().imageViewHandle());
        // The rebuilt entry is the one now cached.
        assertSame(otherDepth, cache.wrap(base(111L, 1920, 1080), 556L, 126));

        var otherFormat = cache.wrap(base(111L, 1920, 1080), 556L, 127);
        assertNotSame(otherDepth, otherFormat);
        assertEquals(127, otherFormat.depthAttachment().format());

        var otherColor = cache.wrap(base(112L, 1920, 1080), 556L, 127);
        assertNotSame(otherFormat, otherColor);

        var otherSize = cache.wrap(base(112L, 1280, 720), 556L, 127);
        assertNotSame(otherColor, otherSize);
        assertEquals(1280, otherSize.width());
    }

    @Test
    void wrapIgnoresBaseDepthAttachment() {
        PackFrameExecutor.EarlyZWrapCache cache = new PackFrameExecutor.EarlyZWrapCache();
        var first = cache.wrap(base(111L, 1920, 1080), 555L, 126);
        // Same colours/size/depth identity but a different base depth view:
        // the wrap replaces the base depth unconditionally, so it still hits.
        var differentBaseDepth = new ActiveRenderTargets(
                base(111L, 1920, 1080).colorAttachments(),
                view(4242L, 130, ActiveRenderTargets.LoadOp.CLEAR), 1920, 1080);
        assertSame(first, cache.wrap(differentBaseDepth, 555L, 126));
    }
}
