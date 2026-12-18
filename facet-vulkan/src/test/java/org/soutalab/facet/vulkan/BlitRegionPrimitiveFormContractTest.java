package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlitRegion;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next76 contract for the caller side of the blit region seat. The two
 * production {@code blitFramebuffer} call sites (the framebuffer controller's
 * glBlitFramebuffer path and the resource store's copyTexImage seat) each built a
 * fresh {@link BlitRegion} record per call, only for the one production sink to
 * read its ten values synchronously through the clip into its scratch (next74)
 * and discard it - the record was never stored anywhere. The boundary now carries
 * a primitive form: {@code FramebufferOps.blitFramebuffer} has a ten-value default
 * that materialises the record for record-only implementations, the production
 * sink overrides it and clips straight from the values, and both call sites use
 * it. Steady state removes one record allocation per production blit.
 * <p>
 * The execution tests drive the production clip in both forms and the core
 * default method through a record-only fake. The remaining assertions are source
 * pins, and say so per AGENTS.md: that the call sites no longer construct the
 * record and that the sink's framebuffer ops override the primitive form are
 * wiring shapes no device-free execution can observe (the entry point needs a
 * live device), so the shape itself is the contract there.
 */
class BlitRegionPrimitiveFormContractTest {

    private static String source(String relative) throws IOException {
        Path direct = Path.of("src/main/java").resolve(relative);
        if (Files.isRegularFile(direct)) {
            return Files.readString(direct);
        }
        return Files.readString(Path.of("facet-vulkan").resolve(direct));
    }

    private static ActiveRenderTargets targets(int width, int height) {
        return new ActiveRenderTargets(List.of(), null, width, height);
    }

    private static void assertScratchEqualsRecordClip(BlitRegion requested,
                                                      ActiveRenderTargets source,
                                                      ActiveRenderTargets destination) {
        var viaRecord = new VulkanDirectGlSink.BlitRegionScratch();
        var viaPrimitive = new VulkanDirectGlSink.BlitRegionScratch();
        VulkanDirectGlSink.facet$refillBlitRegion(viaRecord, 9, 9, 9, 9, 9, 9, 9, 9, 9, true);
        VulkanDirectGlSink.facet$refillBlitRegion(viaPrimitive, 9, 9, 9, 9, 9, 9, 9, 9, 9, true);
        boolean recordOk = VulkanDirectGlSink.facet$clipBlitRegionInto(viaRecord,
                new VulkanDirectGlSink.BlitAxis(), new VulkanDirectGlSink.BlitAxis(),
                requested, source, destination);
        boolean primitiveOk = VulkanDirectGlSink.facet$clipBlitRegionInto(viaPrimitive,
                new VulkanDirectGlSink.BlitAxis(), new VulkanDirectGlSink.BlitAxis(),
                requested.srcX0(), requested.srcY0(), requested.srcX1(), requested.srcY1(),
                requested.dstX0(), requested.dstY0(), requested.dstX1(), requested.dstY1(),
                requested.aspectMask(), requested.linearFilter(), source, destination);
        assertEquals(recordOk, primitiveOk, "both clip forms must agree on survival");
        assertEquals(viaRecord.srcX0(), viaPrimitive.srcX0());
        assertEquals(viaRecord.srcY0(), viaPrimitive.srcY0());
        assertEquals(viaRecord.srcX1(), viaPrimitive.srcX1());
        assertEquals(viaRecord.srcY1(), viaPrimitive.srcY1());
        assertEquals(viaRecord.dstX0(), viaPrimitive.dstX0());
        assertEquals(viaRecord.dstY0(), viaPrimitive.dstY0());
        assertEquals(viaRecord.dstX1(), viaPrimitive.dstX1());
        assertEquals(viaRecord.dstY1(), viaPrimitive.dstY1());
        assertEquals(viaRecord.aspectMask(), viaPrimitive.aspectMask());
        assertEquals(viaRecord.linearFilter(), viaPrimitive.linearFilter());
    }

    @Test
    void primitiveClipMatchesRecordClipValueForValue() {
        ActiveRenderTargets source = targets(100, 50);
        ActiveRenderTargets destination = targets(200, 80);
        // Inside both targets, mirrored on X, clipped on Y, plain copy.
        assertScratchEqualsRecordClip(
                new BlitRegion(10, 5, 90, 45, 190, 0, 20, 80, 1, true), source, destination);
        assertScratchEqualsRecordClip(
                new BlitRegion(0, 0, 100, 50, 0, 0, 200, 80, 7, false), source, destination);
        assertScratchEqualsRecordClip(
                new BlitRegion(-20, -10, 130, 90, -40, -30, 260, 120, 3, false), source, destination);
        // Rejected on X (zero extent) and on Y (fully outside): both forms refuse
        // and leave the pre-filled scratch untouched, as the refill assertions show.
        assertScratchEqualsRecordClip(
                new BlitRegion(40, 0, 40, 50, 0, 0, 100, 50, 1, false), source, destination);
        assertScratchEqualsRecordClip(
                new BlitRegion(0, 200, 100, 300, 0, 0, 100, 50, 1, false), source, destination);
    }

    @Test
    void coreDefaultPrimitiveFormMaterialisesTheSameRecordForRecordOnlySinks() {
        AtomicReference<BlitRegion> received = new AtomicReference<>();
        DirectGlVulkanSink.FramebufferOps recordOnly = new DirectGlVulkanSink.FramebufferOps() {
            @Override
            public long createFramebuffer(long[] colorTextureIds, long depthTextureId,
                                          int width, int height) {
                return 1L;
            }

            @Override
            public void destroyFramebuffer(long framebufferId) {
            }

            @Override
            public void clearFramebuffer(long framebufferId, DirectGlVulkanSink.ClearSpec spec) {
            }

            @Override
            public void blitFramebuffer(long srcFramebufferId, long dstFramebufferId,
                                        BlitRegion region) {
                received.set(region);
            }
        };
        recordOnly.blitFramebuffer(3L, 4L, 1, 2, 30, 14, 44, 8, 4, 24,
                DirectGlVulkanSink.COLOR_ASPECT, true);
        assertEquals(new BlitRegion(1, 2, 30, 14, 44, 8, 4, 24,
                DirectGlVulkanSink.COLOR_ASPECT, true), received.get());
    }

    @Test
    void productionCallSitesUseThePrimitiveFormAndTheSinkOverridesIt() throws IOException {
        String controller = source(
                "org/soutalab/facet/glcompat/backend/DirectGlFramebufferController.java");
        assertFalse(controller.contains("new BlitRegion("),
                "the glBlitFramebuffer call site must not allocate a region record per blit");
        assertTrue(controller.contains("framebufferOps().blitFramebuffer(source, destination,"),
                "the glBlitFramebuffer call site must use the primitive blit form");

        String store = source("org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java");
        assertFalse(store.contains("new BlitRegion("),
                "the copyTexImage call site must not allocate a region record per blit");
        assertTrue(store.contains("framebufferOps().blitFramebuffer(source, wrap,"),
                "the copyTexImage call site must use the primitive blit form");

        String sink = source("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        int opsAt = sink.indexOf("private final FramebufferOps framebufferOps");
        int opsEnd = sink.indexOf("public FramebufferOps framebufferOps()", opsAt);
        assertTrue(opsAt >= 0 && opsEnd > opsAt, "the framebuffer ops must be found");
        String ops = sink.substring(opsAt, opsEnd);
        assertTrue(ops.contains("int aspectMask, boolean linearFilter"),
                "the production sink must override the primitive blit form");
        assertTrue(ops.contains("recordFramebufferBlit(srcFramebufferId, dstFramebufferId,"),
                "the primitive override must record the blit from the values");
    }
}
