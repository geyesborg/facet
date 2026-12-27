package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.hal.TransientAttachmentSlab;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6773: the direct-GL sink is born with the texture registry and its attachment
 * slab, but the backend teardown never released either. The regression is pinned two ways:
 * an executed recording-{@link TransientAttachmentSlab.Backing} close asserts the slab and
 * its live acquisitions are returned exactly once, and source contracts pin the settled
 * backend delete invoking the teardown before the registry goes, with the static converter
 * seats and funnel fields cleared afterwards.
 */
class DirectGlSinkTeardownContractTest {

    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";
    private static final String BRIDGE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/DirectGlFrameBridge.java";
    private static final String RECORDER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java";
    private static final String COPY_READ_SIDE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java";
    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String CONTEXT =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java";

    private static final class RecordingBacking implements TransientAttachmentSlab.Backing {
        final List<Long> allocated = new ArrayList<>();
        final List<Long> freed = new ArrayList<>();
        final Set<Long> live = new LinkedHashSet<>();
        private long next = 1L;

        @Override
        public synchronized long allocate(long bytes) {
            long handle = this.next++;
            this.allocated.add(handle);
            this.live.add(handle);
            return handle;
        }

        @Override
        public synchronized void free(long handle) {
            assertTrue(this.live.remove(handle),
                    "each backing segment is freed at most once: 0x" + Long.toHexString(handle));
            this.freed.add(handle);
        }
    }

    @Test
    void closeReleasesEveryOwnedResourceAndSlabAndIsIdempotent() throws Exception {
        RecordingBacking backing = new RecordingBacking();
        TransientAttachmentSlab slab = new TransientAttachmentSlab(backing);
        VulkanDirectGlSink sink = new VulkanDirectGlSink(newContext(), null, slab);
        TransientAttachmentSlab.Allocation allocation = slab.acquire(1024L, 256L);
        assertEquals(1, slab.liveAllocations(), "the simulated sink attachment is live before teardown");

        Object attachment = newAttachment(allocation);
        Object textureRec = newTextureRec(attachment);
        Map<Long, Object> textureRecs = mapField(sink, "textureRecs");
        textureRecs.put(77L, textureRec);
        Object framebuffer = newFramebuffer(new long[] {0x33L});
        Map<Long, Object> framebuffers = mapField(sink, "framebuffers");
        framebuffers.put(9L, framebuffer);
        Object[] heldPool = (Object[]) getField(sink, "heldEntryPool");
        heldPool[0] = newHeldEntry(sink);
        setField(sink, "heldEntryPoolSize", 1);

        Method release = VulkanDirectGlSink.class.getDeclaredMethod("releaseSinkResourcesIdle");
        release.setAccessible(true);
        release.invoke(sink);

        assertEquals(0, slab.liveAllocations(),
                "releaseSinkResourcesIdle returns every attachment before the slab closes");
        assertEquals(1, backing.live.size(), "the slab backing stays open until close()");
        assertTrue(textureRecs.isEmpty(), "releaseSinkResourcesIdle releases texture attachments");
        assertTrue(framebuffers.isEmpty(), "releaseSinkResourcesIdle releases framebuffer views");
        assertNull(heldPool[0], "releaseSinkResourcesIdle clears held draw pool entries");
        assertEquals(0, ((Integer) getField(sink, "heldEntryPoolSize")).intValue());

        sink.close();

        assertEquals(0, slab.liveAllocations(), "close returns every attachment slab acquisition");
        assertEquals(0L, slab.allocatedBytes(), "close releases the slab backing");
        assertTrue(backing.live.isEmpty(), "no backing segment survives teardown");
        assertEquals(backing.allocated, backing.freed, "every backing segment is freed exactly once");
        assertTrue(textureRecs.isEmpty(), "textureRecs attachments and sampled images are released");
        assertTrue(framebuffers.isEmpty(), "framebuffer view records are released");
        assertNull(heldPool[0], "held draw pool entries are cleared");
        assertEquals(0, ((Integer) getField(sink, "heldEntryPoolSize")).intValue());

        int freesAfterFirstClose = backing.freed.size();
        sink.close();
        assertEquals(freesAfterFirstClose, backing.freed.size(), "a second close is a no-op");
        assertEquals(0, slab.liveAllocations());
    }

    @Test
    void closeStaysRetryableAfterASlabFreeFailure() throws Exception {
        List<Long> allocated = new ArrayList<>();
        List<Long> freed = new ArrayList<>();
        Set<Long> live = new LinkedHashSet<>();
        boolean[] failFirstFree = {true};
        TransientAttachmentSlab.Backing backing = new TransientAttachmentSlab.Backing() {
            private long next = 1L;

            @Override
            public synchronized long allocate(long bytes) {
                long handle = this.next++;
                allocated.add(handle);
                live.add(handle);
                return handle;
            }

            @Override
            public synchronized void free(long handle) {
                if (failFirstFree[0]) {
                    failFirstFree[0] = false;
                    throw new IllegalStateException("injected slab free failure");
                }
                assertTrue(live.remove(handle), "each backing segment is freed at most once");
                freed.add(handle);
            }
        };
        TransientAttachmentSlab slab = new TransientAttachmentSlab(backing);
        VulkanDirectGlSink sink = new VulkanDirectGlSink(newContext(), null, slab);
        TransientAttachmentSlab.Allocation allocation = slab.acquire(1024L, 256L);
        mapField(sink, "textureRecs").put(77L, newTextureRec(newAttachment(allocation)));

        assertThrows(IllegalStateException.class, sink::close,
                "the injected backing failure propagates from the first close");
        assertEquals(0, slab.liveAllocations(),
                "the attachment is released before the slab close that failed");
        assertEquals(1, live.size(), "the slab backing is still live after the failed free");
        assertFalse((Boolean) getField(sink, "closed"),
                "a failed teardown does not latch closed");

        sink.close();
        assertEquals(0, slab.liveAllocations());
        assertTrue(live.isEmpty(), "the retry frees the slab backing");
        assertEquals(allocated, freed, "the backing is freed exactly once on the successful retry");
        assertTrue((Boolean) getField(sink, "closed"),
                "closed latches only after the complete teardown");

        int frees = freed.size();
        sink.close();
        assertEquals(frees, freed.size(), "close is idempotent after the retry completes");
    }

    @Test
    void contextTeardownGuardsTheDirectGlCallback() throws IOException {
        String context = read(CONTEXT);
        String guarded = region(context,
                "if (ringDrained && this.directGlTeardown != null) {",
                "if (ringDrained && this.vanillaPostTeardown != null) {");
        assertTrue(guarded.contains("this.directGlTeardown = null;"),
                "the callback seat clears before it runs");
        assertTrue(guarded.contains("try {"), "context delete guards the direct-GL teardown callback");
        assertTrue(guarded.contains("catch (RuntimeException | LinkageError failure)"),
                "a failing direct-GL callback does not abort context delete");
        assertTrue(guarded.contains("continuing context delete"),
                "the failure is reported while teardown continues");
    }

    @Test
    void contextTeardownCallbackClosesTheSinkWithoutDoubleFree() throws Exception {
        RecordingBacking backing = new RecordingBacking();
        TransientAttachmentSlab slab = new TransientAttachmentSlab(backing);
        VulkanContext context = newContext();
        VulkanDirectGlSink sink = new VulkanDirectGlSink(context, null, slab);
        slab.acquire(512L, 64L);

        Runnable teardown = (Runnable) getField(context, "directGlTeardown");
        assertNotNull(teardown, "the sink installs the context direct-GL teardown seat");
        teardown.run();
        assertEquals(0, slab.liveAllocations());
        assertTrue(backing.live.isEmpty());
        int frees = backing.freed.size();

        teardown.run();
        sink.close();
        assertEquals(frees, backing.freed.size(),
                "the context teardown seat and close() share one idempotent release");
        assertEquals(0, slab.liveAllocations());
    }

    @Test
    void closeClearsRegisteredStaticConverterSeats() throws Exception {
        RecordingBacking backing = new RecordingBacking();
        TransientAttachmentSlab slab = new TransientAttachmentSlab(backing);
        VulkanDirectGlSink sink = new VulkanDirectGlSink(newContext(), null, slab);
        Field converterSink = DirectGlFrameBridge.class.getDeclaredField("converterSink");
        converterSink.setAccessible(true);
        var previousExecutor = DirectGlExecutor.EXECUTOR.sink();
        Object previousBridge = converterSink.get(null);
        try {
            DirectGlExecutor.EXECUTOR.setSink(sink);
            DirectGlFrameBridge.registerConverterSink(sink);
            sink.close();
            assertNull(DirectGlExecutor.EXECUTOR.sink(),
                    "the executor's static sink seat is cleared after teardown");
            assertNull(converterSink.get(null),
                    "the frame bridge's static converter seat is cleared after teardown");
        } finally {
            DirectGlExecutor.EXECUTOR.setSink(previousExecutor);
            DirectGlFrameBridge.registerConverterSink((VulkanDirectGlSink) previousBridge);
        }
    }

    @Test
    void settledDeleteInvokesDirectGlTeardownBeforeRegistryTeardown() throws IOException {
        String adapter = read(ADAPTER);
        int start = adapter.indexOf("void facet$deleteSettled() {");
        assertTrue(start >= 0, "facet$deleteSettled is declared");
        String body = adapter.substring(start, Math.min(adapter.length(), start + 12000));
        int windowExit = body.indexOf("if (this.windowOwned) {");
        int teardown = body.indexOf("this.funnel.facet$teardownDirectGlSink();");
        int registry = body.indexOf("this.funnel.textureRegistry.delete();");
        int completed = body.indexOf("this.fullyDeleted = true;");
        assertTrue(windowExit >= 0 && teardown > windowExit,
                "the window-owned exit keeps the shared sink; a full delete tears it down");
        assertTrue(teardown < registry,
                "the sink and its slab die before the texture registry they publish into");
        assertTrue(registry < completed, "the release precedes the completed-teardown flag");
    }

    @Test
    void sinkTeardownReleasesResourcesAndClosesAttachmentSlab() throws IOException {
        String sink = read(SINK);
        assertTrue(sink.contains("public void close() {\n        destroyShaderResourcesIdle();\n    }"),
                "close is the cohesive sink teardown entry");
        String destroy = region(sink, "private void destroyShaderResourcesIdle() {",
                "private void releaseSinkResourcesIdle() {");
        assertTrue(destroy.contains("if (this.closed)"), "teardown is guarded against a second run");
        assertTrue(destroy.contains("releaseSinkResourcesIdle();"),
                "resource attachments, framebuffers, held draws and buffers release before shader resources");
        assertTrue(destroy.indexOf("this.closed = true;") > destroy.indexOf("releaseSinkResourcesIdle();"),
                "closed latches only after the release and shader teardown succeed");
        assertTrue(destroy.contains("this.attachmentSlab.close();"),
                "the attachment slab closes after the sink-owned attachments release");
        assertTrue(destroy.indexOf("this.attachmentSlab.close();")
                        > destroy.indexOf("releaseSinkResourcesIdle();"),
                "the attachment slab closes only after the release completes");
        assertTrue(destroy.contains("unregisterSinkSeats();"),
                "static converter seats clear in the teardown finally");
        String release = region(sink, "private void releaseSinkResourcesIdle() {",
                "private void destroyFramebufferViewsIdle(");
        assertTrue(release.contains("this.framebuffers.keySet().toLongArray()"),
                "every framebuffer record is walked");
        assertTrue(release.contains("this.textureRecs.keySet().toLongArray()"),
                "every texture record is walked");
        assertTrue(release.contains("rec.sampled.destroy()"),
                "sink-held sampled images destroy in place at the idle teardown");
        assertTrue(release.contains("destroyAttachmentIdle(rec.depth)"),
                "depth attachments destroy and release their slab allocation");
        assertTrue(release.contains("this.heldEntryPool"), "held main-draw entries are cleared");
        assertTrue(release.contains("this.buffers.keySet().toLongArray()"),
                "every sink buffer record is walked");
        assertTrue(release.contains("rec.buffer.delete()"), "sink buffers release at teardown");
        assertFalse(release.contains("flushPendingCompute()"),
                "teardown never submits pending compute work from the context-delete callback");
        assertTrue(release.contains("facet$discardUnsubmittedCommands("),
                "a pending compute recording is dropped without submitting");

        String framebufferDestroy = region(sink,
                "private void destroyFramebufferViewsIdle(FboRec fbo) {",
                "private void destroyAttachmentIdle(AttachmentImage attachment) {");
        assertTrue(framebufferDestroy.contains("VK10.vkDestroyImageView(this.device, view, null)"),
                "framebuffer teardown destroys its colour views");
        String attachmentDestroy = region(sink,
                "private void destroyAttachmentIdle(AttachmentImage attachment) {",
                "/** Clears the static converter seats");
        assertTrue(attachmentDestroy.contains(
                        "VK10.vkDestroyImageView(this.device, attachment.sampleView(), null)"),
                "attachment teardown destroys the sample view");
        assertTrue(attachmentDestroy.contains(
                        "VK10.vkDestroyImageView(this.device, attachment.view(), null)"),
                "attachment teardown destroys the attachment view");
        assertTrue(attachmentDestroy.contains(
                        "VK10.vkDestroyImage(this.device, attachment.image(), null)"),
                "attachment teardown destroys the attachment image");
    }

    @Test
    void staticSeatsAndFunnelFieldsClearThroughTheTeardownSeat() throws IOException {
        String bridge = read(BRIDGE);
        assertTrue(bridge.contains("public static void unregisterConverterSink(VulkanDirectGlSink sink)"));
        assertTrue(bridge.contains("converterSink = null;"));
        String sink = read(SINK);
        assertTrue(sink.contains("DirectGlExecutor.EXECUTOR.setSink(null)"),
                "the static executor sink clears after teardown");
        assertTrue(sink.contains("DirectGlFrameBridge.unregisterConverterSink(this)"),
                "the frame bridge's converter seat clears after teardown");

        String recorder = read(RECORDER);
        int start = recorder.indexOf("void facet$teardownDirectGlSink() {");
        assertTrue(start >= 0, "the funnel owns the direct-GL teardown seat");
        String body = recorder.substring(start, Math.min(recorder.length(), start + 1400));
        assertTrue(body.contains("this.directGlSink = null;"), "funnel sink field is cleared");
        assertTrue(body.contains("this.directGlAttachmentSlab = null;"), "funnel slab field is cleared");
        assertTrue(body.contains("sink.close();"), "the funnel closes its sink");
        assertTrue(body.contains("slab.close();"), "a stray slab closes when no sink was installed");

        String copy = read(COPY_READ_SIDE);
        assertTrue(copy.contains("frame.context.setDirectGlTeardown(funnel::facet$teardownDirectGlSink);"),
                "context teardown runs the same funnel-owned teardown seat");
    }

    // -- helpers ---------------------------------------------------------------

    private static VulkanContext newContext() throws Exception {
        Constructor<VulkanContext> constructor = VulkanContext.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static Object newAttachment(TransientAttachmentSlab.Allocation allocation) throws Exception {
        Class<?> attachment = Class.forName(
                "org.soutalab.facet.vulkan.VulkanDirectGlSink$AttachmentImage");
        Constructor<?> constructor = attachment.getDeclaredConstructor(
                long.class, long.class, long.class, TransientAttachmentSlab.Allocation.class);
        constructor.setAccessible(true);
        return constructor.newInstance(0x11L, 0x22L, 0x22L, allocation);
    }

    private static Object newTextureRec(Object attachment) throws Exception {
        Class<?> rec = Class.forName("org.soutalab.facet.vulkan.VulkanDirectGlSink$TextureRec");
        Constructor<?> constructor = rec.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object instance = constructor.newInstance();
        setField(instance, "depth", attachment);
        return instance;
    }

    private static Object newFramebuffer(long[] colorViews) throws Exception {
        Class<?> rec = Class.forName("org.soutalab.facet.vulkan.VulkanDirectGlSink$FboRec");
        Constructor<?> constructor = rec.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object instance = constructor.newInstance();
        setField(instance, "colorViews", colorViews);
        return instance;
    }

    private static Object newHeldEntry(VulkanDirectGlSink sink) throws Exception {
        Class<?> entry = Class.forName(
                "org.soutalab.facet.vulkan.VulkanDirectGlSink$HeldMainDrawEntry");
        Constructor<?> constructor = entry.getDeclaredConstructor(VulkanDirectGlSink.class);
        constructor.setAccessible(true);
        return constructor.newInstance(sink);
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, Object> mapField(Object target, String name) throws Exception {
        return (Map<Long, Object>) getField(target, name);
    }

    private static Object getField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static String region(String source, String startMarker, String endMarker) {
        int start = source.indexOf(startMarker);
        assertTrue(start >= 0, "cannot find " + startMarker);
        int end = source.indexOf(endMarker, start + startMarker.length());
        assertTrue(end > start, "cannot find " + endMarker + " after " + startMarker);
        return source.substring(start, end);
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
