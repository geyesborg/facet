package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.vulkan.hal.PresentEngine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Function;

import static org.lwjgl.vulkan.KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR;
import static org.lwjgl.vulkan.KHRSwapchain.VK_SUBOPTIMAL_KHR;
import static org.lwjgl.vulkan.KHRSurface.VK_ERROR_SURFACE_LOST_KHR;
import static org.lwjgl.vulkan.VK10.VK_ERROR_DEVICE_LOST;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

/**
 * Single-threaded FIFO worker that executes direct-present {@code vkQueueSubmit} and
 * {@code vkQueuePresentKHR} off the render thread, decoupling the render thread from
 * driver-specific kernel CS ioctl and WSI present IPC latency.
 * <p>
 * Ordering and thread-safety invariants:
 * <ul>
 *   <li>Jobs are executed strictly in FIFO submission order on a single daemon thread, so
 *       timeline semaphore signals, command buffer queue order, and presentation order are
 *       identical to synchronous submission.</li>
 *   <li>Every synchronous {@code VkQueue} / {@code VkDevice} / swapchain-lifecycle caller
 *       drains {@link #awaitIdle()} first, guaranteeing exclusive {@code VkQueue} ownership
 *       (zero {@code VUID-vkQueueSubmit-queue-00063} / {@code VUID-vkQueuePresentKHR-queue-00063}).</li>
 *   <li>Every non-success present verdict carries the {@code swapchainHandle} it was issued
 *       against; verdicts from an already-retired swapchain generation are discarded cleanly.</li>
 * </ul>
 */
final class AsyncPresentSubmitter<B, E> {

    /**
     * Opt-out switch ({@code -Dfacet.vulkan.asyncPresent=false}); enabled by default, except on a
     * hardware profile {@link HardwareProfileGates} records against this feature - there the default
     * is the single-threaded present until the driver is validated, and only a deliberate property
     * opt-in (either way) overrides the gate.
     */
    static final boolean ENABLED = asyncPresentEnabled();

    private static boolean asyncPresentEnabled() {
        String property = System.getProperty("facet.vulkan.asyncPresent");
        if (property != null) {
            return !"false".equalsIgnoreCase(property);
        }
        return asyncPresentDefaultForOs(System.getProperty("os.name", ""));
    }

    /**
     * {@return the async presenter's default on an OS with no property set}: off where a recorded
     * hardware profile gates it (Windows - see {@link HardwareProfileGates}), on elsewhere. String-in
     * so the gate's contract stays testable, in the shape of {@code VulkanContext.isMacintosh}.
     */
    static boolean asyncPresentDefaultForOs(String osName) {
        return !HardwareProfileGates.gated(HardwareProfileGates.GatedFeature.ASYNC_PRESENT, osName, null);
    }

    /**
     * Maximum number of jobs allowed in flight (queued + currently executing on the worker)
     * before the render thread applies bounded backpressure.
     */
    private static final int MAX_IN_FLIGHT = 3;

    /** Non-success verdict from an async submit or present, tagged with its swapchain handle. */
    static final class Verdict {
        final long swapchainHandle;
        final int presentResult;
        final long renderFinishedSemaphore;
        final Throwable submitFailure;

        Verdict(long swapchainHandle, int presentResult, long renderFinishedSemaphore, Throwable submitFailure) {
            this.swapchainHandle = swapchainHandle;
            this.presentResult = presentResult;
            this.renderFinishedSemaphore = renderFinishedSemaphore;
            this.submitFailure = submitFailure;
        }
    }

    static final class Job<B, E> {
        B batch;
        ArrayList<E> entries;
        long swapchainHandle;
        PresentEngine.BorrowedImage borrowed;
        long renderFinished;
        Runnable postSubmitHook;

        void reset() {
            this.batch = null;
            this.entries = null;
            this.swapchainHandle = VK_NULL_HANDLE;
            this.borrowed = null;
            this.renderFinished = VK_NULL_HANDLE;
            this.postSubmitHook = null;
        }
    }

    @FunctionalInterface
    interface SubmitFn<B, E> {
        Throwable submit(B batch, ArrayList<E> entries);
    }

    @FunctionalInterface
    interface PresentFn {
        int present(PresentEngine.BorrowedImage borrowed, long renderFinished);
    }

    private final SubmitFn<B, E> submitFn;
    private final PresentFn presentFn;
    private final BiConsumer<B, ArrayList<E>> onSubmitFailure;
    private final Function<PresentEngine.BorrowedImage, Void> onAbandonBorrow;

    private final Object lock = new Object();
    private final ArrayDeque<Job<B, E>> queue = new ArrayDeque<>(4);
    private final ArrayDeque<Job<B, E>> jobPool = new ArrayDeque<>(4);
    private final ArrayDeque<ArrayList<E>> entriesPool = new ArrayDeque<>(4);
    private final ArrayDeque<Verdict> verdicts = new ArrayDeque<>(4);

    private int inFlight;
    private boolean shutdown;
    private final Thread worker;
    private final AtomicBoolean alive = new AtomicBoolean(true);

    private final AtomicLong workerSubmitNanos = new AtomicLong();
    private final AtomicLong workerQueueNanos = new AtomicLong();
    private final AtomicLong asyncEnqueues = new AtomicLong();
    private final AtomicLong workerCompleted = new AtomicLong();

    AsyncPresentSubmitter(SubmitFn<B, E> submitFn, PresentFn presentFn,
            BiConsumer<B, ArrayList<E>> onSubmitFailure,
            Function<PresentEngine.BorrowedImage, Void> onAbandonBorrow) {
        this.submitFn = submitFn;
        this.presentFn = presentFn;
        this.onSubmitFailure = onSubmitFailure;
        this.onAbandonBorrow = onAbandonBorrow;
        this.worker = new Thread(this::runLoop, "Facet-PresentSubmit");
        this.worker.setDaemon(true);
        this.worker.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.NORM_PRIORITY + 1));
        this.worker.start();
    }

    /** Borrows a reusable entries list for detaching pending submissions without per-frame allocation. */
    ArrayList<E> borrowEntriesList() {
        synchronized (this.lock) {
            ArrayList<E> list = this.entriesPool.pollFirst();
            return list != null ? list : new ArrayList<>(4);
        }
    }

    /**
     * Enqueues a detached batch and its direct present onto the worker's FIFO queue.
     * Applies bounded backpressure only if {@link #MAX_IN_FLIGHT} jobs are already queued/running.
     */
    void enqueue(B batch, ArrayList<E> entries, long swapchainHandle,
            PresentEngine.BorrowedImage borrowed, long renderFinished) {
        enqueue(batch, entries, swapchainHandle, borrowed, renderFinished, null);
    }

    void enqueue(B batch, ArrayList<E> entries, long swapchainHandle,
            PresentEngine.BorrowedImage borrowed, long renderFinished, Runnable postSubmitHook) {
        synchronized (this.lock) {
            while (!this.shutdown && this.inFlight >= MAX_IN_FLIGHT) {
                try {
                    this.lock.wait();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (this.shutdown) {
                throw new IllegalStateException("AsyncPresentSubmitter is shut down");
            }
            Job<B, E> job = this.jobPool.pollFirst();
            if (job == null) {
                job = new Job<>();
            }
            job.batch = batch;
            job.entries = entries;
            job.swapchainHandle = swapchainHandle;
            job.borrowed = borrowed;
            job.renderFinished = renderFinished;
            job.postSubmitHook = postSubmitHook;
            this.queue.addLast(job);
            this.inFlight++;
            this.asyncEnqueues.incrementAndGet();
            this.lock.notifyAll();
        }
    }

    /**
     * Waits until all previously enqueued async jobs have finished both {@code vkQueueSubmit}
     * and {@code vkQueuePresentKHR}. Fast-path returns immediately when nothing is in flight.
     */
    void awaitIdle() {
        synchronized (this.lock) {
            while (this.inFlight > 0 && this.alive.get()) {
                try {
                    this.lock.wait();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    /** Drains all recorded non-success verdicts since the last call. */
    List<Verdict> drainVerdicts() {
        synchronized (this.lock) {
            if (this.verdicts.isEmpty()) {
                return java.util.Collections.emptyList();
            }
            ArrayList<Verdict> out = new ArrayList<>(this.verdicts.size());
            while (!this.verdicts.isEmpty()) {
                out.add(this.verdicts.pollFirst());
            }
            return out;
        }
    }

    boolean hasPendingVerdicts() {
        synchronized (this.lock) {
            return !this.verdicts.isEmpty();
        }
    }

    /** Stops the worker cleanly after draining any in-flight jobs. */
    void close() {
        synchronized (this.lock) {
            this.shutdown = true;
            this.lock.notifyAll();
        }
        try {
            this.worker.join(5_000L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    long workerSubmitNanos() {
        return this.workerSubmitNanos.get();
    }

    long workerQueueNanos() {
        return this.workerQueueNanos.get();
    }

    long asyncEnqueues() {
        return this.asyncEnqueues.get();
    }

    long workerCompleted() {
        return this.workerCompleted.get();
    }

    private void runLoop() {
        try {
            while (true) {
                Job<B, E> job;
                synchronized (this.lock) {
                    while (this.queue.isEmpty() && !this.shutdown) {
                        try {
                            this.lock.wait();
                        } catch (InterruptedException interrupted) {
                            if (this.shutdown) {
                                break;
                            }
                        }
                    }
                    if (this.queue.isEmpty() && this.shutdown) {
                        return;
                    }
                    job = this.queue.pollFirst();
                }
                if (job != null) {
                    executeJob(job);
                }
            }
        } finally {
            this.alive.set(false);
            synchronized (this.lock) {
                this.lock.notifyAll();
            }
        }
    }

    private void executeJob(Job<B, E> job) {
        Throwable submitFailure = null;
        int presentResult = VK_SUCCESS;
        boolean recordVerdict = false;
        try {
            long t0 = System.nanoTime();
            submitFailure = this.submitFn.submit(job.batch, job.entries);
            this.workerSubmitNanos.addAndGet(System.nanoTime() - t0);
            if (submitFailure != null) {
                if (this.onSubmitFailure != null) {
                    this.onSubmitFailure.accept(job.batch, job.entries);
                }
                if (this.onAbandonBorrow != null && job.borrowed != null) {
                    this.onAbandonBorrow.apply(job.borrowed);
                }
                recordVerdict = true;
            } else {
                if (job.postSubmitHook != null) {
                    job.postSubmitHook.run();
                }
                if (job.borrowed != null) {
                    long t1 = System.nanoTime();
                    try {
                        presentResult = this.presentFn.present(job.borrowed, job.renderFinished);
                    } catch (IllegalStateException stale) {
                        presentResult = VK_ERROR_OUT_OF_DATE_KHR;
                    }
                    this.workerQueueNanos.addAndGet(System.nanoTime() - t1);
                    if (presentResult != VK_SUCCESS) {
                        recordVerdict = true;
                    }
                }
            }
        } catch (Throwable unexpected) {
            submitFailure = unexpected;
            recordVerdict = true;
        } finally {
            ArrayList<E> entries = job.entries;
            long swHandle = job.swapchainHandle;
            long rf = job.renderFinished;
            job.reset();
            synchronized (this.lock) {
                if (recordVerdict) {
                    this.verdicts.addLast(new Verdict(swHandle, presentResult, rf, submitFailure));
                }
                if (entries != null) {
                    entries.clear();
                    if (this.entriesPool.size() < 8) {
                        this.entriesPool.addLast(entries);
                    }
                }
                if (this.jobPool.size() < 8) {
                    this.jobPool.addLast(job);
                }
                this.inFlight--;
                this.workerCompleted.incrementAndGet();
                this.lock.notifyAll();
            }
        }
    }
}
