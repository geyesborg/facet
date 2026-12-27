package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;

/**
 * A buffer the render thread is still recording is queued together with the ticket that says so. The two used to be
 * separate steps, and a flush from the game thread between them submitted the buffer unfinished: the vignette and
 * the hotbar were missing for that frame. Runs against a real device, and skips where there is none.
 */
class RenderTicketSubmitTest {

    private VulkanContext context;
    private PipelinedRenderThread renderThread;
    private final CountDownLatch mayFinish = new CountDownLatch(1);
    private final AtomicReference<Throwable> failure = new AtomicReference<>();

    @BeforeEach
    void open() {
        try {
            this.context = VulkanContext.create("facet-render-ticket");
        } catch (RuntimeException | LinkageError unavailable) {
            Assumptions.abort("no Vulkan device: " + unavailable);
        }
        this.renderThread = new PipelinedRenderThread(packet -> {
            try {
                assertTrue(this.mayFinish.await(10, TimeUnit.SECONDS));
                assertEquals(VK10.VK_SUCCESS, VK10.vkEndCommandBuffer(packet.cmd));
            } catch (Throwable error) {
                this.failure.compareAndSet(null, error);
            }
        });
        this.context.facet$registerPipelinedRenderThread(this.renderThread);
    }

    @AfterEach
    void close() throws Exception {
        this.mayFinish.countDown();
        if (this.context != null) {
            this.renderThread.close();
            VulkanRetireQueue.flushFor(this.context.device().address());
            this.context.delete();
            java.nio.file.Files.deleteIfExists(java.nio.file.Path.of("facet", "pipeline-cache.bin"));
        }
    }

    /** Hands a begun buffer to the render thread, as the recorder does, and returns its ticket. */
    private long record(VkCommandBuffer commands) {
        PipelinedRenderThread.RenderBatchPacket packet = this.renderThread.preparePacket(0, 1L);
        packet.cmd = commands;
        return this.renderThread.commitPacket(packet);
    }

    private void assertAFlushWaits() throws Exception {
        CountDownLatch flushed = new CountDownLatch(1);
        Thread game = new Thread(() -> {
            try {
                this.context.facet$flushBatchedSubmits();
            } catch (Throwable error) {
                this.failure.compareAndSet(null, error);
            }
            flushed.countDown();
        }, "game");
        game.setDaemon(true);
        game.start();
        assertFalse(flushed.await(300, TimeUnit.MILLISECONDS), "the buffer was submitted while it was being recorded");
        this.mayFinish.countDown();
        assertTrue(flushed.await(10, TimeUnit.SECONDS), "the flush goes on once the recording is finished");
        this.context.facet$settleDeferredSubmits();
        assertNull(this.failure.get(), () -> "a thread failed: " + this.failure.get());
    }

    @Test
    void aFlushRightAfterTheBufferIsQueuedWaitsForItsRecording() throws Exception {
        VkCommandBuffer commands = this.context.beginCommands();
        this.context.facet$submitDeferredRecording(commands, record(commands));
        assertAFlushWaits();
    }

    @Test
    void anEarlierFlushDoesNotUseUpTheTicket() throws Exception {
        VkCommandBuffer commands = this.context.beginCommands();
        long ticket = record(commands);
        this.context.facet$submitDeferred(this.context.beginCommands(), 0L);
        this.context.facet$flushBatchedSubmits();
        this.context.facet$submitDeferredRecording(commands, ticket);
        assertAFlushWaits();
    }

    @Test
    void aLaterBufferWithoutARecordingKeepsTheWait() throws Exception {
        VkCommandBuffer commands = this.context.beginCommands();
        this.context.facet$submitDeferredRecording(commands, record(commands));
        VkCommandBuffer finished = this.context.beginCommands();
        assertEquals(VK10.VK_SUCCESS, VK10.vkEndCommandBuffer(finished));
        this.context.facet$submitDeferredRecording(finished, 0L);
        assertAFlushWaits();
    }
}
