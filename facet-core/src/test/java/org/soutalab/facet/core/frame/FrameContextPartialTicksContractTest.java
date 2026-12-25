package org.soutalab.facet.core.frame;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The partial-tick factor is the interpolation fraction every native call
 * is allowed to assume lies in [0, 1). The range guard was written as
 * {@code partialTicks < 0 || partialTicks >= 1}, and both comparisons are
 * false for NaN, so a NaN partial tick froze into the context instead of
 * being refused where the frame is named. The infinities were already
 * refused by the direct form and stay refused; the endpoints keep their
 * documented meaning (0 included, 1 excluded).
 */
class FrameContextPartialTicksContractTest {

    @Test
    void inRangePartialTicksConstruct() {
        assertEquals(0.0f, new FrameContext(1L, 0, 0.0f).partialTicks(), 0.0f);
        assertEquals(0.5f, new FrameContext(1L, 0, 0.5f).partialTicks(), 0.0f);
        assertEquals(Math.nextDown(1.0f),
                new FrameContext(1L, 0, Math.nextDown(1.0f)).partialTicks(), 0.0f);
    }

    @Test
    void nanPartialTicksAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new FrameContext(1L, 0, Float.NaN));
    }

    @Test
    void outOfRangePartialTicksStayRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new FrameContext(1L, 0, -0.25f));
        assertThrows(IllegalArgumentException.class,
                () -> new FrameContext(1L, 0, 1.0f));
        assertThrows(IllegalArgumentException.class,
                () -> new FrameContext(1L, 0, Float.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class,
                () -> new FrameContext(1L, 0, Float.NEGATIVE_INFINITY));
    }
}
