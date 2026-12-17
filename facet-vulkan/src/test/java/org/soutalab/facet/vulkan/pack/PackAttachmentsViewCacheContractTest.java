package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Issue #1822: {@link PackAttachments#activeTargets} used to allocate one
 * {@link ActiveRenderTargets.RenderTargetView} per attachment per pass build.
 * A view is a pure value of (view handle, format, load op) with store always
 * STORE, and an image's view handle changes only when the image is (re)bound
 * or destroyed, so {@link PackAttachments.TargetImage#attachmentView} caches
 * the CLEAR and LOAD variants per image keyed on the handle and format.
 * These tests run the production helper on a device-free TargetImage (it is
 * a plain field holder; no Vulkan state is touched) and pin that the cache
 * returns the identical instance while the key is unchanged and rebuilds -
 * never returns a stale view - when the handle or format moves.
 */
class PackAttachmentsViewCacheContractTest {

    private static final int FORMAT_A = 44;
    private static final int FORMAT_B = 97;

    private static PackAttachments.TargetImage imageWithView(long view) {
        PackAttachments.TargetImage image = new PackAttachments.TargetImage();
        image.view = view;
        return image;
    }

    @Test
    void repeatedBuildsReturnTheCachedInstancePerLoadOp() {
        PackAttachments.TargetImage image = imageWithView(1234L);
        ActiveRenderTargets.RenderTargetView clear = image.attachmentView(FORMAT_A, true);
        ActiveRenderTargets.RenderTargetView load = image.attachmentView(FORMAT_A, false);
        assertSame(clear, image.attachmentView(FORMAT_A, true));
        assertSame(load, image.attachmentView(FORMAT_A, false));
        assertNotSame(clear, load);
    }

    @Test
    void cachedViewsCarryTheExactValuesTheInlineBuildProduced() {
        PackAttachments.TargetImage image = imageWithView(777L);
        assertEquals(new ActiveRenderTargets.RenderTargetView(
                        777L, FORMAT_A, ActiveRenderTargets.LoadOp.CLEAR,
                        ActiveRenderTargets.StoreOp.STORE),
                image.attachmentView(FORMAT_A, true));
        assertEquals(new ActiveRenderTargets.RenderTargetView(
                        777L, FORMAT_A, ActiveRenderTargets.LoadOp.LOAD,
                        ActiveRenderTargets.StoreOp.STORE),
                image.attachmentView(FORMAT_A, false));
    }

    @Test
    void aReboundHandleRebuildsInsteadOfReturningTheStaleView() {
        PackAttachments.TargetImage image = imageWithView(100L);
        ActiveRenderTargets.RenderTargetView before = image.attachmentView(FORMAT_A, false);
        image.view = 200L;
        ActiveRenderTargets.RenderTargetView after = image.attachmentView(FORMAT_A, false);
        assertNotSame(before, after);
        assertEquals(200L, after.imageViewHandle());
        assertSame(after, image.attachmentView(FORMAT_A, false));
    }

    @Test
    void aFormatChangeRebuildsInsteadOfReturningTheStaleView() {
        PackAttachments.TargetImage image = imageWithView(100L);
        ActiveRenderTargets.RenderTargetView before = image.attachmentView(FORMAT_A, true);
        ActiveRenderTargets.RenderTargetView after = image.attachmentView(FORMAT_B, true);
        assertNotSame(before, after);
        assertEquals(FORMAT_B, after.format());
    }

    @Test
    void theTwoPingPongSidesCacheIndependently() {
        PackAttachments.TargetImage read = imageWithView(11L);
        PackAttachments.TargetImage write = imageWithView(22L);
        assertEquals(11L, read.attachmentView(FORMAT_A, true).imageViewHandle());
        assertEquals(22L, write.attachmentView(FORMAT_A, true).imageViewHandle());
        assertSame(read.attachmentView(FORMAT_A, true), read.attachmentView(FORMAT_A, true));
    }

    @Test
    void nullColorViewIsTheSharedSkippedSlotValue() {
        assertEquals(new ActiveRenderTargets.RenderTargetView(
                        0L, 0, ActiveRenderTargets.LoadOp.DONT_CARE,
                        ActiveRenderTargets.StoreOp.DONT_CARE),
                PackAttachments.NULL_COLOR_VIEW);
    }
}
