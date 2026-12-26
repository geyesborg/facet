package org.soutalab.facet.core.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * A vertex span's end (offset plus stride times count) must stay representable: a span whose end
 * wraps past {@link Long#MAX_VALUE} would hand the sink a negative end and an offset no buffer
 * holds.
 */
class VertexBindingSpanEndOverflowContractTest {

    @Test
    void refusesSpanWhoseEndOverflows() {
        assertThrows(IllegalArgumentException.class,
                () -> new VertexBindingSpan(9L, Long.MAX_VALUE - 31L, 32, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new VertexBindingSpan(9L, Long.MAX_VALUE, 32, 1));
        assertThrows(IllegalArgumentException.class,
                () -> new VertexBindingSpan(9L, Long.MAX_VALUE - 63L, 32, 2, null));
    }

    @Test
    void acceptsSpanEndingExactlyAtLongMax() {
        VertexBindingSpan span = new VertexBindingSpan(9L, Long.MAX_VALUE - 32L, 32, 1);
        assertEquals(32L, span.byteLength());
        assertEquals(Long.MAX_VALUE, span.offsetBytes() + span.byteLength());
    }

    @Test
    void acceptsOrdinaryAndEmptySpans() {
        assertEquals(3200L, new VertexBindingSpan(9L, 64L, 32, 100).byteLength());
        assertEquals(0L, new VertexBindingSpan(9L, Long.MAX_VALUE, 32, 0).byteLength());
    }
}
