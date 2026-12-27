package org.soutalab.facet.core.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;

import org.junit.jupiter.api.Test;

/**
 * The corner-light column {@link SectionDesc#lightDataBase()} points at is unconditional:
 * the built-in vertex shaders always read it, so unlike the auxiliary column bases it has
 * no {@code -1} absent sentinel. The section store writes {@code 0} while no light bytes
 * are resident and {@code lightOffset / 4} (a non-negative word offset) otherwise. A
 * negative base froze into the descriptor unchecked - the one base the compact constructor
 * did not guard - pointing the GPU before the auxiliary region and handing the store's
 * deferred release a negative offset for the column. Refuse it where it freezes, naming
 * the field; {@code readFrom} goes through the same constructor, so a corrupted descriptor
 * image cannot resurrect it either.
 */
class SectionDescLightDataBaseContractTest {

    private static SectionDesc desc(int lightDataBase) {
        return new SectionDesc(1, 2, 3, 0, 0L, 0L, 4, 2, lightDataBase,
                SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD,
                SectionDesc.NO_MID_BLOCK);
    }

    @Test
    void zeroAndPositiveBasesAreAccepted() {
        // Zero is the store's no-light-bytes-resident shape, not an absent sentinel.
        assertEquals(0, desc(0).lightDataBase());
        assertEquals(64, desc(64).lightDataBase());
        assertEquals(Integer.MAX_VALUE, desc(Integer.MAX_VALUE).lightDataBase());
    }

    @Test
    void negativeBaseIsRefusedByName() {
        // -1 is not a sentinel here: the light column is always read.
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> desc(-1));
        assertTrue(refused.getMessage().contains("lightDataBase"),
                refused.getMessage());
        assertThrows(IllegalArgumentException.class, () -> desc(-2));
        assertThrows(IllegalArgumentException.class, () -> desc(Integer.MIN_VALUE));
    }

    @Test
    void writtenDescriptorReadsBackWithTheSameBase() {
        SectionDesc written = desc(64);
        try (var arena = java.lang.foreign.Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(SectionDesc.BYTE_SIZE);
            written.writeTo(segment, 0L);
            assertEquals(written, SectionDesc.readFrom(segment, 0L));
        }
    }

    @Test
    void corruptedImageWithNegativeBaseIsRefusedOnRead() {
        try (var arena = java.lang.foreign.Arena.ofConfined()) {
            MemorySegment segment = arena.allocate(SectionDesc.BYTE_SIZE);
            desc(0).writeTo(segment, 0L);
            segment.set(java.lang.foreign.ValueLayout.JAVA_INT, 40L, -1);
            assertThrows(IllegalArgumentException.class,
                    () -> SectionDesc.readFrom(segment, 0L));
        }
    }
}
