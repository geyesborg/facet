package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * {@link DispatchThreadGate} owner-exit contract: only the occupying thread unwinds its own
 * depth. A foreign, refused, null, or unmatched exit moves no gate state, and a null arrival
 * is refused instead of admitted into a gate that still looks free. Foreign actions run on a
 * real second thread and are joined, so every assertion is made after that thread provably
 * finished; no sleeps.
 */
class DispatchThreadGateOwnerExitContractTest {

    /** Runs {@code action} on a fresh thread as that thread and joins it. */
    private static Thread runForeign(java.util.function.Consumer<Thread> action) throws Exception {
        Thread foreign = new Thread(() -> action.accept(Thread.currentThread()));
        foreign.start();
        foreign.join(TimeUnit.SECONDS.toMillis(10));
        return foreign;
    }

    @Test
    void foreignExitDoesNotFreeTheGateUnderTheOwner() throws Exception {
        DispatchThreadGate gate = new DispatchThreadGate();
        Thread self = Thread.currentThread();
        assertEquals(DispatchThreadGate.ENTERED, gate.enter(self));
        runForeign(gate::exit);
        // The owner is still inside: the gate still names it and a foreign arrival is refused.
        assertSame(self, gate.activeThread());
        AtomicInteger arrival = new AtomicInteger(Integer.MIN_VALUE);
        runForeign(me -> arrival.set(gate.enter(me)));
        assertEquals(DispatchThreadGate.REFUSED, arrival.get());
        gate.exit(self);
        assertNull(gate.activeThread());
    }

    @Test
    void refusedArrivalExitDoesNotFreeTheGateUnderTheOwner() throws Exception {
        DispatchThreadGate gate = new DispatchThreadGate();
        Thread self = Thread.currentThread();
        assertEquals(DispatchThreadGate.ENTERED, gate.enter(self));
        AtomicInteger arrival = new AtomicInteger(Integer.MIN_VALUE);
        runForeign(me -> {
            arrival.set(gate.enter(me));
            gate.exit(me);
        });
        assertEquals(DispatchThreadGate.REFUSED, arrival.get());
        assertSame(self, gate.activeThread());
        gate.exit(self);
        assertNull(gate.activeThread());
    }

    @Test
    void foreignExitDoesNotUnwindNestedDepth() throws Exception {
        DispatchThreadGate gate = new DispatchThreadGate();
        Thread self = Thread.currentThread();
        assertEquals(DispatchThreadGate.ENTERED, gate.enter(self));
        assertEquals(DispatchThreadGate.REENTERED, gate.enter(self));
        runForeign(gate::exit);
        gate.exit(self);
        // One owner exit unwinds only the nested entry; the outer dispatch still holds the gate.
        assertSame(self, gate.activeThread());
        AtomicInteger arrival = new AtomicInteger(Integer.MIN_VALUE);
        runForeign(me -> arrival.set(gate.enter(me)));
        assertEquals(DispatchThreadGate.REFUSED, arrival.get());
        gate.exit(self);
        assertNull(gate.activeThread());
    }

    @Test
    void nullArrivalIsRefusedAndMovesNoState() {
        DispatchThreadGate gate = new DispatchThreadGate();
        assertEquals(DispatchThreadGate.REFUSED, gate.enter(null));
        assertNull(gate.activeThread());
        Thread self = Thread.currentThread();
        assertEquals(DispatchThreadGate.ENTERED, gate.enter(self));
        assertSame(self, gate.activeThread());
        gate.exit(self);
        assertNull(gate.activeThread());
    }

    @Test
    void nullExitDoesNotFreeTheGateUnderTheOwner() {
        DispatchThreadGate gate = new DispatchThreadGate();
        Thread self = Thread.currentThread();
        assertEquals(DispatchThreadGate.ENTERED, gate.enter(self));
        gate.exit(null);
        assertSame(self, gate.activeThread());
        gate.exit(self);
        assertNull(gate.activeThread());
    }

    @Test
    void unmatchedExitOnAFreeGateDoesNotPoisonTheNextArrival() throws Exception {
        DispatchThreadGate gate = new DispatchThreadGate();
        Thread self = Thread.currentThread();
        gate.exit(self);
        runForeign(gate::exit);
        assertNull(gate.activeThread());
        assertEquals(DispatchThreadGate.ENTERED, gate.enter(self));
        assertSame(self, gate.activeThread());
        AtomicInteger arrival = new AtomicInteger(Integer.MIN_VALUE);
        runForeign(me -> arrival.set(gate.enter(me)));
        assertEquals(DispatchThreadGate.REFUSED, arrival.get());
        gate.exit(self);
        assertNull(gate.activeThread());
    }

    @Test
    void matchedEnterReenterExitExitStillFreesTheGate() {
        DispatchThreadGate gate = new DispatchThreadGate();
        Thread self = Thread.currentThread();
        assertEquals(DispatchThreadGate.ENTERED, gate.enter(self));
        assertEquals(DispatchThreadGate.REENTERED, gate.enter(self));
        gate.exit(self);
        assertSame(self, gate.activeThread());
        gate.exit(self);
        assertNull(gate.activeThread());
    }
}
