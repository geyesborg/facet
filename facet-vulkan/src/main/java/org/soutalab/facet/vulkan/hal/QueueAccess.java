package org.soutalab.facet.vulkan.hal;

import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.KHRSwapchain;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkSubmitInfo;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Host access to the graphics queue. Vulkan requires a {@code VkQueue} to be externally synchronized, and the loading
 * screen presents from the present worker while the client thread uploads. The lock covers the call alone, never the
 * recording.
 * <p>
 * On Windows a present may send the window a message and wait for the window's own thread to answer it. The client
 * thread owns the window, so while it waits here it keeps answering: a plain wait could leave both threads waiting
 * for each other.
 */
public final class QueueAccess {
    private static final long WINDOW_PUMP_NANOS = 1_000_000L;

    /**
     * {@code vkQueuePresentKHR} calls issued through any {@code QueueAccess}
     * instance - the single choke point every present in the tree passes
     * (issue #1878 census v2: the burst census reads its window delta, so
     * {@code presents} counts actual presents, not present-accompanying
     * submits). Static because present engines hold their own instances.
     * Written under the queue lock on the presenting thread; read as a
     * snapshot by the submit path, so no extra synchronisation is taken.
     */
    private static long presentsIssued;

    /** {@return the total number of {@code vkQueuePresentKHR} calls issued so far}. */
    public static long presentsIssued() {
        return presentsIssued;
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final Runnable pumpWindow;
    private volatile Thread windowThread;

    public QueueAccess(Runnable pumpWindow) {
        this.pumpWindow = pumpWindow;
    }

    /** Names the calling thread as the one that owns the window. */
    public void claimWindowThread() {
        this.windowThread = Thread.currentThread();
    }

    public void lock() {
        if (this.lock.tryLock()) {
            return;
        }
        if (Thread.currentThread() != this.windowThread) {
            this.lock.lock();
            return;
        }
        boolean interrupted = false;
        while (true) {
            try {
                if (this.lock.tryLock(WINDOW_PUMP_NANOS, TimeUnit.NANOSECONDS)) {
                    break;
                }
                this.pumpWindow.run();
            } catch (InterruptedException caught) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    public void unlock() {
        this.lock.unlock();
    }

    public int submit(VkQueue queue, VkSubmitInfo submit, long fence) {
        lock();
        try {
            return VK10.vkQueueSubmit(queue, submit, fence);
        } finally {
            unlock();
        }
    }

    public int submit(VkQueue queue, VkSubmitInfo.Buffer submits, long fence) {
        lock();
        try {
            return VK10.vkQueueSubmit(queue, submits, fence);
        } finally {
            unlock();
        }
    }

    public int present(VkQueue queue, VkPresentInfoKHR present) {
        lock();
        try {
            presentsIssued++;
            return KHRSwapchain.vkQueuePresentKHR(queue, present);
        } finally {
            unlock();
        }
    }

    public int waitIdle(VkQueue queue) {
        lock();
        try {
            return VK10.vkQueueWaitIdle(queue);
        } finally {
            unlock();
        }
    }

    /** A device-wide idle needs every queue to itself. */
    public int deviceWaitIdle(VkDevice device) {
        lock();
        try {
            return VK10.vkDeviceWaitIdle(device);
        } finally {
            unlock();
        }
    }
}
