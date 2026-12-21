package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The capture-argument access split out of {@link DirectGlCaptureEntry} into
 * {@link DirectGlCaptureArgs} (issue #449): slot decoding is the raw bit
 * reinterpretation, the memory wrappers refuse empty spans, and the texture
 * sizing follows the component / type-size tables clamped to the int range.
 * These tests execute the production methods and judge by the returned
 * values. The entry's delegating methods must answer identically.
 */
final class DirectGlCaptureArgsTest {

    @Test
    void slotDecodingReinterpretsTheRawBits() {
        assertEquals(1.5f, DirectGlCaptureArgs.f(Float.floatToRawIntBits(1.5f) & 0xFFFFFFFFL));
        assertEquals(-0.0f, DirectGlCaptureArgs.f(Float.floatToRawIntBits(-0.0f) & 0xFFFFFFFFL));
        assertEquals(2.25d, DirectGlCaptureArgs.d(Double.doubleToRawLongBits(2.25d)));
        assertEquals(1.5f, DirectGlCaptureEntry.f(Float.floatToRawIntBits(1.5f) & 0xFFFFFFFFL));
    }

    @Test
    void memoryWrappersRefuseEmptySpans() {
        assertNull(DirectGlCaptureArgs.bytes(0L, 16));
        assertNull(DirectGlCaptureArgs.bytes(1234L, 0));
        assertNull(DirectGlCaptureArgs.bytes(1234L, -1));
        assertEquals("", DirectGlCaptureArgs.cString(0L));
        assertNull(DirectGlCaptureArgs.uploadPixels(1234L, 0));
        assertEquals("", DirectGlCaptureEntry.cString(0L));
        assertNull(DirectGlCaptureEntry.bytes(0L, 16));
    }

    @Test
    void texBytesFollowsTheComponentAndTypeTables() {
        // GL_RGBA (default 4 components) x GL_UNSIGNED_BYTE (default size 1), 4x3.
        assertEquals(48, DirectGlCaptureArgs.texBytes(0x1908, 0x1401, 4, 3));
        // GL_RGB (3 components) x GL_UNSIGNED_SHORT (size 2), 2x2.
        assertEquals(24, DirectGlCaptureArgs.texBytes(0x1907, 0x1403, 2, 2));
        // GL_RED (1 component) x GL_FLOAT (size 4), 1x1.
        assertEquals(4, DirectGlCaptureArgs.texBytes(0x1903, 0x1406, 1, 1));
        assertEquals(48, DirectGlCaptureEntry.texBytes(0x1908, 0x1401, 4, 3));
    }

    @Test
    void texSubImage3DBytesMultipliesThePerImageSizeByTheDepth() {
        long[] c = new long[10];
        c[5] = 2;      // width
        c[6] = 2;      // height
        c[7] = 3;      // depth
        c[8] = 0x1908; // GL_RGBA
        c[9] = 0x1401; // GL_UNSIGNED_BYTE
        assertEquals(48, DirectGlCaptureArgs.texSubImage3DBytes(c));
        assertEquals(48, DirectGlCaptureEntry.texSubImage3DBytes(c));
        c[7] = 0;
        assertEquals(0, DirectGlCaptureArgs.texSubImage3DBytes(c));
    }
}
