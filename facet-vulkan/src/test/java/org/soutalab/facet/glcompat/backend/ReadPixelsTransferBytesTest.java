package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The executor face's pack-form readback measures its destination slice with
 * {@link DirectGlFramebufferController#readPixelsTransferBytes}: GL's transfer size under the
 * default pixel-store state. An unmeasurable format/type is -1, which the caller turns into a
 * counted refusal rather than a guessed size.
 */
class ReadPixelsTransferBytesTest {
    private static final int GL_RGBA = 0x1908, GL_BGRA = 0x80E1, GL_RGB = 0x1907, GL_BGR = 0x80E0;
    private static final int GL_DEPTH_COMPONENT = 0x1902, GL_RED = 0x1903;
    private static final int GL_UNSIGNED_BYTE = 0x1401, GL_FLOAT = 0x1406, GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_UNSIGNED_INT_8_8_8_8_REV = 0x8367, GL_UNSIGNED_SHORT_5_6_5 = 0x8363;

    @Test
    void byteFormsAreComponentsTimesOne() {
        assertEquals(48L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_RGBA, GL_UNSIGNED_BYTE));
        assertEquals(36L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_RGB, GL_UNSIGNED_BYTE));
        assertEquals(48L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_BGRA, GL_UNSIGNED_BYTE));
    }

    @Test
    void widerComponentsScaleByTheirSize() {
        assertEquals(144L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_RGB, GL_FLOAT));
        assertEquals(48L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_DEPTH_COMPONENT, GL_FLOAT));
        assertEquals(24L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_RED, GL_UNSIGNED_SHORT));
    }

    @Test
    void packedTypesCarryOnePixelPerWordOrShort() {
        assertEquals(48L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV));
        assertEquals(24L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_RGB, GL_UNSIGNED_SHORT_5_6_5));
    }

    @Test
    void unmeasurableShapesAreMinusOne() {
        assertEquals(-1L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, 0x9999, GL_UNSIGNED_BYTE));
        assertEquals(-1L, DirectGlFramebufferController.readPixelsTransferBytes(4, 3, GL_RGBA, 0x9999));
        assertEquals(-1L, DirectGlFramebufferController.readPixelsTransferBytes(0, 3, GL_RGBA, GL_UNSIGNED_BYTE));
        assertEquals(-1L, DirectGlFramebufferController.readPixelsTransferBytes(4, -1, GL_RGBA, GL_UNSIGNED_BYTE));
    }
}
