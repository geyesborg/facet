package org.soutalab.facet.impl.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

/**
 * The awaiter cancels a task that a stopped server can no longer run. When the
 * task finishes between its "not done" check and the cancel, the cancel is
 * refused; the result (or failure) of the finished task used to be dropped and
 * null returned.
 */
class ServerShutdownAwaiterContractTest {

    /** A future that reports "not done" once, finishes before the cancel lands, then behaves normally. */
    private static final class FinishesDuringCancel<T> implements Future<T> {
        private final CompletableFuture<T> inner = new CompletableFuture<>();
        private final AtomicBoolean firstDoneCheck = new AtomicBoolean(true);
        private final java.util.function.Consumer<CompletableFuture<T>> finish;
        boolean cancelCalled;

        FinishesDuringCancel(java.util.function.Consumer<CompletableFuture<T>> finish) {
            this.finish = finish;
        }

        @Override
        public boolean cancel(boolean mayInterruptIfRunning) {
            cancelCalled = true;
            finish.accept(inner);
            return false;
        }

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public boolean isDone() {
            return !firstDoneCheck.getAndSet(false) && inner.isDone();
        }

        @Override
        public T get() throws InterruptedException, ExecutionException {
            return inner.get();
        }

        @Override
        public T get(long timeout, TimeUnit unit) throws InterruptedException, ExecutionException,
                java.util.concurrent.TimeoutException {
            return inner.get(timeout, unit);
        }
    }

    @Test
    void aTaskThatFinishedDuringTheCancelKeepsItsResult() throws Exception {
        FinishesDuringCancel<String> task = new FinishesDuringCancel<>(f -> f.complete("saved"));

        assertEquals("saved", ServerShutdownAwaiter.await(task, () -> true));
        assertTrue(task.cancelCalled);
    }

    @Test
    void aTaskThatFailedDuringTheCancelStillReportsItsFailure() {
        FinishesDuringCancel<String> task =
                new FinishesDuringCancel<>(f -> f.completeExceptionally(new IllegalStateException("boom")));

        ExecutionException e = assertThrows(ExecutionException.class,
                () -> ServerShutdownAwaiter.await(task, () -> true));
        assertEquals("boom", e.getCause().getMessage());
    }

    @Test
    void aTaskThatNeverRunsOnAStoppedServerIsCancelledAndReturnsNull() throws Exception {
        CompletableFuture<String> never = new CompletableFuture<>();

        assertNull(ServerShutdownAwaiter.await(never, () -> true));
        assertTrue(never.isCancelled());
    }

    @Test
    void aFinishedTaskReturnsItsResultWithoutCancelling() throws Exception {
        CompletableFuture<String> done = CompletableFuture.completedFuture("ok");

        assertEquals("ok", ServerShutdownAwaiter.await(done, () -> true));
    }
}
