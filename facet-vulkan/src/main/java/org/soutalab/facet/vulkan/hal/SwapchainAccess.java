package org.soutalab.facet.vulkan.hal;

import java.util.concurrent.locks.ReentrantLock;

import static org.lwjgl.vulkan.VK10.VK_NOT_READY;
import static org.lwjgl.vulkan.VK10.VK_TIMEOUT;

/**
 * Host access to one window's swapchain, shared by the thread that acquires and the thread that presents.
 * Vulkan requires {@code VkSwapchainKHR} to be externally synchronized across {@code vkAcquireNextImageKHR} and
 * {@code vkQueuePresentKHR}.
 * <p>
 * An acquire waits here in short slices and gives the lock back between them. A single unbounded acquire under
 * the lock never returns once every image is acquired or queued: the present that would free one needs this lock.
 * The lock is fair, so the waiting present goes in front of the acquire's next slice.
 */
public final class SwapchainAccess {

    /** The longest one acquire attempt keeps a present waiting. */
    public static final long ACQUIRE_SLICE_NANOS = 2_000_000L;

    /** One {@code vkAcquireNextImageKHR} attempt with the given timeout. */
    @FunctionalInterface
    public interface Acquire {
        int attempt(long timeoutNanos);
    }

    private final ReentrantLock lock = new ReentrantLock(true);

    public void lock() {
        this.lock.lock();
    }

    public void unlock() {
        this.lock.unlock();
    }

    /** {@return the first answer that is not "no image yet"}. The caller must not hold the lock. */
    public int acquire(Acquire acquire) {
        while (true) {
            int result;
            this.lock.lock();
            try {
                result = acquire.attempt(ACQUIRE_SLICE_NANOS);
            } finally {
                this.lock.unlock();
            }
            if (result != VK_TIMEOUT && result != VK_NOT_READY) {
                return result;
            }
        }
    }
}
