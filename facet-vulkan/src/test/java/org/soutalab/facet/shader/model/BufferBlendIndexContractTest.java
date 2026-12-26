package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A per-buffer blend override names its buffer by colortex number. The
 * directive parser only ever produces colortex0..colortex15 and consumers
 * match the index against the program's non-negative draw buffers, so a
 * negative index would freeze an override that silently matches no buffer.
 * Both carriers of that index refuse it at construction; the null blend
 * mode (blend off for that buffer) stays legal.
 */
class BufferBlendIndexContractTest {

    @Test
    void informationRefusesNegativeIndex() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new BufferBlendInformation(-1, null));
        assertTrue(e.getMessage().contains("index"), e.getMessage());
    }

    @Test
    void overrideRefusesNegativeIndex() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new BufferBlendOverride(-2, new GlBlendState(1, 0, 1, 0)));
        assertTrue(e.getMessage().contains("index"), e.getMessage());
    }

    @Test
    void ordinaryIndicesAndOffBlendStayLegal() {
        BufferBlendInformation info = new BufferBlendInformation(0, null);
        assertEquals(0, info.getIndex());
        assertNull(info.getBlendMode());

        GlBlendState blend = new GlBlendState(1, 0, 1, 0);
        BufferBlendOverride override = new BufferBlendOverride(15, blend);
        assertEquals(15, override.getIndex());
        assertEquals(blend, override.getBlendMode());
        assertNull(new BufferBlendOverride(3, null).getBlendMode());
    }
}
