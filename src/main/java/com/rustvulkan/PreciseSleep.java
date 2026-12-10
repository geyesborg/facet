/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/**
 * A sleep that wakes on time. {@code LockSupport.parkNanos} and
 * {@code Thread.sleep} on Windows wake a millisecond or more late (the frame
 * pacer then missed frames); a high-resolution waitable timer (Windows 10
 * 1803 and later) is accurate to a fraction of a millisecond. Elsewhere, and
 * when the timer cannot be created, {@link #sleep} reports that it did not
 * sleep and the caller keeps spinning. One thread only (the client thread).
 */
final class PreciseSleep {
    private static final int HIGH_RESOLUTION = 0x2;
    private static final int TIMER_ALL_ACCESS = 0x1F0003;
    private static MethodHandle setTimer;
    private static MethodHandle waitFor;
    private static MemorySegment timer = MemorySegment.NULL;
    private static MemorySegment due;
    private static boolean tried;

    private PreciseSleep() {
    }

    private static boolean ready() {
        if (!tried) {
            tried = true;
            try {
                if (!System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")) {
                    return false;
                }
                Linker linker = Linker.nativeLinker();
                SymbolLookup kernel32 = SymbolLookup.libraryLookup("kernel32", Arena.global());
                MethodHandle create = linker.downcallHandle(kernel32.find("CreateWaitableTimerExW").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
                setTimer = linker.downcallHandle(kernel32.find("SetWaitableTimer").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
                waitFor = linker.downcallHandle(kernel32.find("WaitForSingleObject").orElseThrow(),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
                MemorySegment handle = (MemorySegment) create.invokeExact(MemorySegment.NULL, MemorySegment.NULL,
                        HIGH_RESOLUTION, TIMER_ALL_ACCESS);
                if (!handle.equals(MemorySegment.NULL)) {
                    timer = handle;
                    due = Arena.global().allocate(ValueLayout.JAVA_LONG);
                } else {
                    System.err.println("[rustvulkan] no high-resolution timer on this Windows: the frame pacer spins");
                }
            } catch (Throwable unavailable) {
                System.err.println("[rustvulkan] precise sleep unavailable (" + unavailable + "): the frame pacer spins");
            }
        }
        return !timer.equals(MemorySegment.NULL);
    }

    /** Sleeps about {@code nanos}; false when no precise timer exists (nothing slept). */
    static boolean sleep(long nanos) {
        if (!ready()) {
            return false;
        }
        try {
            // Relative due time, in 100 ns units, negative.
            due.set(ValueLayout.JAVA_LONG, 0, -Math.max(1L, nanos / 100L));
            int armed = (int) setTimer.invokeExact(timer, due, 0, MemorySegment.NULL, MemorySegment.NULL, 0);
            if (armed == 0) {
                return false;
            }
            int ignored = (int) waitFor.invokeExact(timer, 100);
            return true;
        } catch (Throwable failed) {
            timer = MemorySegment.NULL;
            return false;
        }
    }
}
