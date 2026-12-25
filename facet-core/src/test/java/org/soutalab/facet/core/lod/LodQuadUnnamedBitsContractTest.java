package org.soutalab.facet.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import org.junit.jupiter.api.Test;

/**
 * {@link LodQuad#of} refuses an axis outside X/Y/Z, but the raw-word
 * constructor and {@code readFrom} bypassed it. Axis 3 names no face: the
 * Lane 4 shader's else branch renders it as a Z face while its winding
 * mirror still tests {@code axis == 2}, so the quad draws mirrored with no
 * signal that the packed word was never valid. The reserved top nibble of
 * word2 is named by no reader either, so a quad carrying it compares and
 * writes to the slab as a different quad that renders identically. The
 * compact constructor refuses both shapes; the mesher writes raw words
 * through the packers (axis X/Y/Z, reserved zero) and never constructs
 * this record per quad, so the guard is not on the meshing path.
 */
class LodQuadUnnamedBitsContractTest {

    private static LodQuad quad(int axis, int reservedNibble) {
        int w0 = LodQuad.packWord0(3, 4, 64, axis, false, 1, 1);
        int w1 = LodQuad.packWord1(10, 20, 30, 63, false, false);
        int w2 = LodQuad.packWord2(15, 15, 0, LodQuad.MATERIAL_SOLID, 0)
                | (reservedNibble << 28);
        return new LodQuad(w0, w1, w2);
    }

    @Test
    void namedAxesAndZeroReservedAreAccepted() {
        assertEquals(LodQuad.AXIS_X, quad(LodQuad.AXIS_X, 0).axis());
        assertEquals(LodQuad.AXIS_Y, quad(LodQuad.AXIS_Y, 0).axis());
        assertEquals(LodQuad.AXIS_Z, quad(LodQuad.AXIS_Z, 0).axis());
        // Every other field at its widest still constructs.
        LodQuad widest = LodQuad.of(31, 31, 255, LodQuad.AXIS_Z, true, 32, 64,
                255, 255, 255, 63, true, true, 15, 15, 255, 255, 15);
        assertEquals(15, widest.subChunkMaskBit());
    }

    @Test
    void axisThreeIsRefusedNotRenderedAsZ() {
        assertThrows(IllegalArgumentException.class, () -> quad(3, 0));
    }

    @Test
    void nonzeroReservedNibbleIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> quad(LodQuad.AXIS_X, 1));
        assertThrows(IllegalArgumentException.class, () -> quad(LodQuad.AXIS_X, 0xF));
    }

    @Test
    void readFromCannotResurrectUnnamedBits() {
        LodQuad clean = quad(LodQuad.AXIS_Y, 0);
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment seg = arena.allocate(LodQuad.BYTE_SIZE);
            clean.writeTo(seg, 0L);
            assertEquals(clean, LodQuad.readFrom(seg, 0L));
            seg.set(ValueLayout.JAVA_INT, 0L, clean.word0() | (0x3 << 18));
            assertThrows(IllegalArgumentException.class, () -> LodQuad.readFrom(seg, 0L));
            seg.set(ValueLayout.JAVA_INT, 0L, clean.word0());
            seg.set(ValueLayout.JAVA_INT, 8L, clean.word2() | (1 << 28));
            assertThrows(IllegalArgumentException.class, () -> LodQuad.readFrom(seg, 0L));
        }
    }
}
