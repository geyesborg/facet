package org.soutalab.facet.core.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * An index span's end (offset plus byte length) must stay representable: a span whose end wraps
 * past {@link Long#MAX_VALUE} would hand the sink a negative end and an offset no buffer holds.
 */
class IndexSpanEndOverflowContractTest {

    @Test
    void refusesSpanWhoseEndOverflows() {
        assertThrows(IllegalArgumentException.class,
                () -> new IndexSpan(9L, Long.MAX_VALUE - 2L, 1, IndexSpan.IndexType.UINT32));
        assertThrows(IllegalArgumentException.class,
                () -> new IndexSpan(9L, Long.MAX_VALUE, 1, IndexSpan.IndexType.UINT16));
    }

    @Test
    void acceptsSpanEndingExactlyAtLongMax() {
        IndexSpan span = new IndexSpan(9L, Long.MAX_VALUE - 4L, 1, IndexSpan.IndexType.UINT32);
        assertEquals(4L, span.byteLength());
        assertEquals(Long.MAX_VALUE, span.offsetBytes() + span.byteLength());
    }

    @Test
    void acceptsOrdinaryAndEmptySpans() {
        assertEquals(144L, new IndexSpan(9L, 64L, 36, IndexSpan.IndexType.UINT32).byteLength());
        assertEquals(0L, new IndexSpan(9L, Long.MAX_VALUE, 0, IndexSpan.IndexType.UINT16).byteLength());
    }
}
