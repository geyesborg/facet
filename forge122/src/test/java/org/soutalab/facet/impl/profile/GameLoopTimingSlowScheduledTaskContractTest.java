package org.soutalab.facet.impl.profile;

import org.junit.jupiter.api.Test;

import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The slow scheduled-task instrument must name the work inside the drain, not the wrapper: a bare
 * {@code FutureTask} class name cannot separate vanilla/mod packet work from Facet-side hooks, which is the
 * attribution gateleg16 (tick 570..574, 146.2ms burst) was missing. These cases execute the production
 * unwrapping on real {@code FutureTask} / runnable-adapter shapes and judge by the returned name.
 */
class GameLoopTimingSlowScheduledTaskContractTest {

    static final class NamedTask implements Runnable {
        @Override
        public void run() {
        }
    }

    static final class NamedCallable implements Callable<Object> {
        @Override
        public Object call() {
            return null;
        }
    }

    @Test
    void futureTaskWrappingRunnableIsUnwrappedToTheRunnable() {
        FutureTask<Object> task = new FutureTask<>(new NamedTask(), null);
        assertEquals(NamedTask.class.getName(), GameLoopTiming.describeScheduledTask(task));
    }

    @Test
    void futureTaskWrappingCallableIsUnwrappedToTheCallable() {
        FutureTask<Object> task = new FutureTask<>(new NamedCallable());
        assertEquals(NamedCallable.class.getName(), GameLoopTiming.describeScheduledTask(task));
    }

    @Test
    void executorsCallableAdapterIsUnwrappedToTheRunnable() {
        FutureTask<Object> task = new FutureTask<>(Executors.callable(new NamedTask(), null));
        assertEquals(NamedTask.class.getName(), GameLoopTiming.describeScheduledTask(task));
    }

    @Test
    void plainObjectIsNamedByItsOwnClass() {
        assertEquals(NamedTask.class.getName(),
                GameLoopTiming.describeScheduledTask(new NamedTask()));
    }
}
