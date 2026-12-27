package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PipelinePrewarmTest {

    private static final class FakeCompiler implements PipelinePrewarm.Compiler {
        final Set<Long> compiled = new HashSet<Long>();
        final Set<Long> failing = new HashSet<Long>();

        @Override
        public synchronized boolean compile(long pipelineKey) {
            if (this.failing.contains(pipelineKey)) {
                return false;
            }
            this.compiled.add(pipelineKey);
            return true;
        }
    }

    private static void awaitUninterruptibly(CountDownLatch latch) {
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException ignored) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void warmUpCompilesUpToTheBudgetAndReportsTheRest() {
        FakeCompiler compiler = new FakeCompiler();
        PipelinePrewarm prewarm = new PipelinePrewarm(compiler);
        prewarm.registerStartup(1);
        prewarm.registerStartup(2);
        prewarm.registerStartup(3);
        assertEquals(2, prewarm.warmUp(1));
        assertEquals(1, prewarm.readyCount());
        assertEquals(0, prewarm.warmUp(10));
        assertEquals(3, prewarm.readyCount());
        assertFalse(prewarm.needsFallback(2));
        prewarm.close();
    }

    @Test
    void requestedKeysCompileInTheBackground() throws Exception {
        FakeCompiler compiler = new FakeCompiler();
        PipelinePrewarm prewarm = new PipelinePrewarm(compiler);
        assertTrue(prewarm.needsFallback(77));
        prewarm.request(77);
        assertTrue(prewarm.awaitIdle(5000));
        assertTrue(prewarm.isReady(77));
        assertFalse(prewarm.needsFallback(77));
        prewarm.close();
    }

    @Test
    void failedCompilesAreTerminalUntilRetried() throws Exception {
        FakeCompiler compiler = new FakeCompiler();
        compiler.failing.add(9L);
        PipelinePrewarm prewarm = new PipelinePrewarm(compiler);
        prewarm.request(9);
        assertTrue(prewarm.awaitIdle(5000));
        assertTrue(prewarm.isFailed(9));
        assertEquals(1, prewarm.failedCount());
        // A repeated request does not silently retry.
        prewarm.request(9);
        assertTrue(prewarm.awaitIdle(5000));
        assertTrue(prewarm.isFailed(9));
        compiler.failing.remove(9L);
        prewarm.retry(9);
        assertTrue(prewarm.awaitIdle(5000));
        assertTrue(prewarm.isReady(9));
        prewarm.close();
    }

    @Test
    void duplicateRequestsCompileOnce() throws Exception {
        final int[] calls = {0};
        PipelinePrewarm prewarm = new PipelinePrewarm(new PipelinePrewarm.Compiler() {
            @Override
            public boolean compile(long pipelineKey) {
                calls[0]++;
                return true;
            }
        });
        prewarm.request(5);
        prewarm.request(5);
        assertTrue(prewarm.awaitIdle(5000));
        assertEquals(1, calls[0]);
        prewarm.close();
    }

    @Test
    void requestsAndRetriesAfterCloseDoNotCompileOrRestartTheWorker() throws Exception {
        FakeCompiler compiler = new FakeCompiler();
        compiler.failing.add(9L);
        PipelinePrewarm prewarm = new PipelinePrewarm(compiler);
        prewarm.request(9L);
        assertTrue(prewarm.awaitIdle(5000));
        assertTrue(prewarm.isFailed(9L));
        prewarm.close();

        synchronized (compiler) {
            compiler.failing.remove(9L);
        }
        prewarm.retry(9L);
        prewarm.request(10L);

        assertTrue(prewarm.awaitIdle(5000));
        assertTrue(prewarm.isFailed(9L), "retry after close must leave the failed key unchanged");
        assertFalse(prewarm.isReady(9L));
        assertFalse(prewarm.isFailed(10L), "request after close must not record a new key");
        assertFalse(prewarm.isReady(10L), "request after close must not compile");
        synchronized (compiler) {
            assertFalse(compiler.compiled.contains(9L), "retry after close must not compile");
            assertFalse(compiler.compiled.contains(10L), "request after close must not compile");
        }
    }

    @Test
    void requestAfterCloseDoesNotStartAWorkerOnAFreshPrewarm() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PipelinePrewarm prewarm = new PipelinePrewarm(pipelineKey -> {
            calls.incrementAndGet();
            return true;
        });
        prewarm.close();
        prewarm.request(11L);
        assertTrue(prewarm.awaitCompilesIdle(5000));
        assertEquals(0, calls.get());
        assertFalse(prewarm.isReady(11L));
    }

    @Test
    void closeWhileAQueuedKeyAwaitsTheWorkerTransitionPreventsThatCompile() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        PipelinePrewarm prewarm = new PipelinePrewarm(pipelineKey -> {
            calls.incrementAndGet();
            return true;
        });
        synchronized (prewarm) {
            prewarm.request(7L);
            prewarm.close();
        }
        assertTrue(prewarm.awaitCompilesIdle(5000));
        assertEquals(0, calls.get(), "a key queued before close must not compile after close");
        assertFalse(prewarm.isReady(7L));
    }

    @Test
    void awaitCompilesIdleWaitsForABlockedCompileAfterClose() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        PipelinePrewarm prewarm = new PipelinePrewarm(pipelineKey -> {
            calls.incrementAndGet();
            if (pipelineKey == 1L) {
                entered.countDown();
                awaitUninterruptibly(release);
            }
            return true;
        });
        prewarm.request(1L);
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        prewarm.request(2L);
        prewarm.close();
        assertFalse(prewarm.awaitCompilesIdle(100L),
                "awaitCompilesIdle must not return while a compile is in flight");
        release.countDown();
        assertTrue(prewarm.awaitCompilesIdle(5000L));
        assertEquals(1, calls.get(),
                "a key queued before close must not start after the in-flight compile finishes");
        assertFalse(prewarm.isReady(2L));
    }
}
