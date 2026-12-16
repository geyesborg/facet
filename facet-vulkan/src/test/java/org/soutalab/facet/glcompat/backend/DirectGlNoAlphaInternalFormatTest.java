package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

/**
 * Issue #1880 contract: a texture whose internal format has no alpha channel samples
 * alpha 1.0 in GL, whatever the upload's fourth byte holds. The RGBA8 conversion must
 * therefore force alpha opaque for such textures (Xaero's map tiles are uploaded
 * GL_BGRA / GL_UNSIGNED_INT_8_8_8_8 with the alpha byte ~0), and must leave the alpha
 * of an alpha-carrying internal format untouched.
 */
class DirectGlNoAlphaInternalFormatTest {

    private static final int GL_BGRA = 0x80E1;
    private static final int GL_RGB = 0x1907;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_INT_8_8_8_8 = 0x8035;

    private static ByteBuffer directBytes(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(bytes.length).order(ByteOrder.nativeOrder());
        buffer.put(bytes);
        buffer.flip();
        return buffer;
    }

    @Test
    void noAlphaInternalFormatForcesOpaqueAlphaOnPackedBgraUpload() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        // Two BGRA/8888 pixels, RGB present, alpha byte 0 - the #1880 tile shape.
        byte[] source = {10, 20, 30, 0, 40, 50, 60, 0};
        ByteBuffer out = runtime.resourceStore.toRgba(2, 1, GL_BGRA,
                GL_UNSIGNED_INT_8_8_8_8, directBytes(source), GL_RGB);
        assertEquals(0xFF, out.get(3) & 0xFF);
        assertEquals(0xFF, out.get(7) & 0xFF);
        // RGB conversion is unchanged (BGRA/8888 memory order A,R,G,B -> R,G,B,A).
        assertEquals(20, out.get(0) & 0xFF);
        assertEquals(30, out.get(1) & 0xFF);
        assertEquals(0, out.get(2) & 0xFF);
    }

    @Test
    void alphaCarryingInternalFormatKeepsUploadedAlpha() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        byte[] source = {10, 20, 30, 0, 40, 50, 60, 0};
        ByteBuffer out = runtime.resourceStore.toRgba(2, 1, GL_BGRA,
                GL_UNSIGNED_INT_8_8_8_8, directBytes(source), GL_RGBA);
        // BGRA/8888 memory order is A,R,G,B: the uploaded alpha is the first byte.
        assertEquals(10, out.get(3) & 0xFF);
        assertEquals(40, out.get(7) & 0xFF);
    }
}
