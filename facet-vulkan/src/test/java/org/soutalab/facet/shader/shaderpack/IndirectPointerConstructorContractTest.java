package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The indirect-pointer constructor contract: the {@code indirect.<pass>}
 * parser log-and-drops a buffer outside the SSBO range 0-8 (9+ reserved)
 * and a negative or unaligned offset before constructing, because the
 * pointer reaches {@code vkCmdDispatchIndirect} with no downstream
 * validation. The records refuse the same shapes themselves, naming the
 * field, so direct construction cannot freeze a pointer the parser would
 * never have stored. Boundary buffers 0 and 8 and aligned offsets -
 * including the parser's own shapes - stay accepted.
 */
class IndirectPointerConstructorContractTest {

    @Test
    void parserShapesStayAccepted() {
        IndirectPointer first = new IndirectPointer(0, 0L);
        assertEquals(0, first.buffer());
        assertEquals(0L, first.offset());

        IndirectPointer last = new IndirectPointer(8, 16L);
        assertEquals(8, last.buffer());
        assertEquals(16L, last.offset());

        FilledIndirectPointer filled = new FilledIndirectPointer(2, 4096L);
        assertEquals(2, filled.buffer());
        assertEquals(4096L, filled.offset());
    }

    @Test
    void reservedOrNegativeBufferIsRefusedNamingTheField() {
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
                () -> new IndirectPointer(-1, 0L));
        assertTrue(negative.getMessage().contains("buffer"), negative.getMessage());

        IllegalArgumentException reserved = assertThrows(IllegalArgumentException.class,
                () -> new IndirectPointer(9, 0L));
        assertTrue(reserved.getMessage().contains("buffer"), reserved.getMessage());

        assertThrows(IllegalArgumentException.class, () -> new FilledIndirectPointer(-1, 0L));
        assertThrows(IllegalArgumentException.class, () -> new FilledIndirectPointer(9, 0L));
    }

    @Test
    void negativeOrUnalignedOffsetIsRefusedNamingTheField() {
        IllegalArgumentException negative = assertThrows(IllegalArgumentException.class,
                () -> new IndirectPointer(0, -4L));
        assertTrue(negative.getMessage().contains("offset"), negative.getMessage());

        IllegalArgumentException unaligned = assertThrows(IllegalArgumentException.class,
                () -> new IndirectPointer(0, 2L));
        assertTrue(unaligned.getMessage().contains("offset"), unaligned.getMessage());

        assertThrows(IllegalArgumentException.class, () -> new FilledIndirectPointer(0, -4L));
        assertThrows(IllegalArgumentException.class, () -> new FilledIndirectPointer(0, 6L));
    }
}
