package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueueAccessTest {

    /** The present holds the queue until the window's thread answers it, which is what a Windows present may do. */
    @Test
    void theWindowThreadAnswersWhileItWaitsForTheQueue() throws Exception {
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch answered = new CountDownLatch(1);
        QueueAccess access = new QueueAccess(answered::countDown);
        access.claimWindowThread();
        Thread present = new Thread(() -> {
            access.lock();
            try {
                held.countDown();
                answered.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                access.unlock();
            }
        }, "present");
        present.setDaemon(true);
        present.start();
        assertTrue(held.await(5, TimeUnit.SECONDS));
        access.lock();
        access.unlock();
        assertEquals(0L, answered.getCount(), "the window's thread must answer while it waits");
    }

    @Test
    void anUncontendedLockPumpsNothing() {
        AtomicInteger pumps = new AtomicInteger();
        QueueAccess access = new QueueAccess(pumps::incrementAndGet);
        access.claimWindowThread();
        access.lock();
        access.unlock();
        assertEquals(0, pumps.get());
    }
}
