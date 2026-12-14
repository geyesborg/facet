package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.lwjgl.vulkan.VK10.VK_TIMEOUT;

/** Every image is out, so the acquire can only finish after the other thread has presented one. */
class SwapchainAccessTest {

    @Test
    void presentGetsInWhileTheAcquireWaitsForAnImage() throws Exception {
        SwapchainAccess access = new SwapchainAccess();
        AtomicBoolean imageFree = new AtomicBoolean();
        AtomicInteger insideCalls = new AtomicInteger();
        AtomicBoolean overlapped = new AtomicBoolean();
        CountDownLatch waiting = new CountDownLatch(1);
        AtomicInteger result = new AtomicInteger(Integer.MIN_VALUE);
        Thread render = new Thread(() -> result.set(access.acquire(timeout -> {
            if (insideCalls.incrementAndGet() != 1) overlapped.set(true);
            assertTrue(timeout > 0L && timeout < 1_000_000_000L, "the wait under the lock must be bounded");
            waiting.countDown();
            java.util.concurrent.locks.LockSupport.parkNanos(timeout);
            int answer = imageFree.get() ? VK_SUCCESS : VK_TIMEOUT;
            insideCalls.decrementAndGet();
            return answer;
        })), "render");
        Thread present = new Thread(() -> {
            access.lock();
            try {
                if (insideCalls.incrementAndGet() != 1) overlapped.set(true);
                imageFree.set(true);
                insideCalls.decrementAndGet();
            } finally {
                access.unlock();
            }
        }, "present");
        render.setDaemon(true);
        present.setDaemon(true);
        render.start();
        assertTrue(waiting.await(5, TimeUnit.SECONDS));
        present.start();
        present.join(5_000L);
        render.join(5_000L);
        assertFalse(present.isAlive(), "the present must not wait for the acquire to finish");
        assertFalse(render.isAlive(), "the acquire must see the freed image");
        assertEquals(VK_SUCCESS, result.get());
        assertFalse(overlapped.get(), "acquire and present must never use the swapchain together");
    }

    @Test
    void anyOtherAnswerEndsTheWait() {
        assertEquals(VK_ERROR_OUT_OF_DATE_KHR, new SwapchainAccess().acquire(timeout -> VK_ERROR_OUT_OF_DATE_KHR));
    }
}
