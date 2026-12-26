package org.soutalab.facet.glcompat.gtnh.bytebuf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

/** Contract: stackWalkArray converts frames in order, exactly as the stream form did. */
class StackWalkUtilLoopContractTest {

    private static StackWalker.StackFrame[] currentFrames() {
        return StackWalker.getInstance().walk(stream -> stream.toArray(StackWalker.StackFrame[]::new));
    }

    @Test
    void convertsEveryFrameInOrderMatchingStreamOracle() {
        StackWalker.StackFrame[] frames = currentFrames();
        StackTraceElement[] expected = Arrays.stream(frames)
                .map(StackWalker.StackFrame::toStackTraceElement)
                .toArray(StackTraceElement[]::new);
        StackTraceElement[] actual = StackWalkUtil.stackWalkArray(frames);
        assertArrayEquals(expected, actual);
        assertEquals(frames.length, actual.length);
    }

    @Test
    void emptyArrayConvertsToEmptyArray() {
        StackTraceElement[] actual = StackWalkUtil.stackWalkArray(new StackWalker.StackFrame[0]);
        assertEquals(0, actual.length);
    }

    @Test
    void resultIsAFreshArray() {
        StackWalker.StackFrame[] frames = currentFrames();
        StackTraceElement[] first = StackWalkUtil.stackWalkArray(frames);
        StackTraceElement[] second = StackWalkUtil.stackWalkArray(frames);
        assertNotSame(first, second);
        assertArrayEquals(first, second);
    }

    @Test
    void nullArrayAndNullFrameAreRefused() {
        assertThrows(NullPointerException.class, () -> StackWalkUtil.stackWalkArray(null));
        assertThrows(NullPointerException.class,
                () -> StackWalkUtil.stackWalkArray(new StackWalker.StackFrame[] { null }));
    }
}
