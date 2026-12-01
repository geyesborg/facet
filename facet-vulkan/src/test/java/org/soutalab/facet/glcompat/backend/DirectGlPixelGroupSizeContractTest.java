package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL12;

/**
 * R-357 contracts for {@link DirectGlResourceStore#pixelGroupSize}: the packed
 * case labelled 0x8033 as GL_UNSIGNED_INT_10_10_10_2 was wrong in the value
 * itself, not only in the comment. Per the GL spec (and LWJGL's GL12
 * constants, cross-checked below) 0x8033 is GL_UNSIGNED_SHORT_4_4_4_4, a
 * 2-byte packed type, and GL_UNSIGNED_INT_10_10_10_2 is 0x8036, a 4-byte
 * packed type. Before the fix the function returned 4 for the short type
 * (wrong stride for the UNPACK row walk and the clear-pattern fill, its two
 * readers) and matched nothing for the int type, which fell through to -1.
 */
final class DirectGlPixelGroupSizeContractTest {

    private static final int GL_RGB = 0x1907;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_SHORT_4_4_4_4 = 0x8033;
    private static final int GL_UNSIGNED_INT_10_10_10_2 = 0x8036;
    private static final int GL_UNSIGNED_INT_2_10_10_10_REV = 0x8368;

    @Test
    void literalsMatchTheSpecConstants() {
        assertEquals(GL_UNSIGNED_SHORT_4_4_4_4, GL12.GL_UNSIGNED_SHORT_4_4_4_4);
        assertEquals(GL_UNSIGNED_INT_10_10_10_2, GL12.GL_UNSIGNED_INT_10_10_10_2);
        assertEquals(GL_UNSIGNED_INT_2_10_10_10_REV, GL12.GL_UNSIGNED_INT_2_10_10_10_REV);
    }

    @Test
    void packedTypesReportTheirTotalSize() {
        assertEquals(4, DirectGlResourceStore.pixelGroupSize(GL_RGBA, GL_UNSIGNED_INT_10_10_10_2));
        assertEquals(4, DirectGlResourceStore.pixelGroupSize(GL_RGB, GL_UNSIGNED_INT_10_10_10_2));
        assertEquals(2, DirectGlResourceStore.pixelGroupSize(GL_RGBA, GL_UNSIGNED_SHORT_4_4_4_4));
        assertEquals(4, DirectGlResourceStore.pixelGroupSize(GL_RGBA, GL_UNSIGNED_INT_2_10_10_10_REV));
    }

    @Test
    void packedTypesResolveThroughTheSpecConstants() {
        assertEquals(4, DirectGlResourceStore.pixelGroupSize(GL_RGBA, GL12.GL_UNSIGNED_INT_10_10_10_2));
        assertEquals(2, DirectGlResourceStore.pixelGroupSize(GL_RGBA, GL12.GL_UNSIGNED_SHORT_4_4_4_4));
    }
}
