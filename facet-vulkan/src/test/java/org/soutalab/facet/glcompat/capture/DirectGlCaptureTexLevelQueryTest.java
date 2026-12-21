package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the #449 split owner: the tex-level size answers live in
 * {@code DirectGlCaptureTexLevelQuery}. The guard seats answer 0 without
 * touching any recorded state: a non-2D target, a negative level, and a
 * non-positive texture name are all unanswerable, and the entry's delegating
 * wrappers agree with the owner on those seats.
 */
final class DirectGlCaptureTexLevelQueryTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_1D = 0x0DE0;
    private static final int GL_TEXTURE_WIDTH = 0x1000;

    @Test
    void boundFormRejectsNon2dTargetsAndNegativeLevels() {
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelSize(
                GL_TEXTURE_1D, 0, GL_TEXTURE_WIDTH));
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelSize(
                0, 0, GL_TEXTURE_WIDTH));
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelSize(
                GL_TEXTURE_2D, -1, GL_TEXTURE_WIDTH));
    }

    @Test
    void namedFormRejectsNonPositiveTexturesAndNegativeLevels() {
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelSizeNamed(
                0, 0, GL_TEXTURE_WIDTH));
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelSizeNamed(
                -3, 0, GL_TEXTURE_WIDTH));
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelSizeNamed(
                7, -1, GL_TEXTURE_WIDTH));
    }

    @Test
    void entryWrappersAgreeWithTheOwnerOnTheGuardSeats() {
        assertEquals(0, DirectGlCaptureEntry.texLevelSize(
                GL_TEXTURE_1D, 0, GL_TEXTURE_WIDTH));
        assertEquals(0, DirectGlCaptureEntry.texLevelSizeNamed(
                0, 0, GL_TEXTURE_WIDTH));
    }

    @Test
    void namedLevelParameterWritesZeroForAnUnrecordedTextureAndIgnoresNullOut() {
        ByteBuffer out = MemoryUtil.memAlloc(8);
        try {
            long addr = MemoryUtil.memAddress(out);
            // Texture 0 never resolves to a recorded extent, so the answer is 0
            // in both the int and the wide spellings.
            DirectGlCaptureTexLevelQuery.getTexLevelParameterNamed(
                    0, 0, GL_TEXTURE_WIDTH, addr, false);
            assertEquals(0, MemoryUtil.memGetInt(addr));
            DirectGlCaptureTexLevelQuery.getTexLevelParameterNamed(
                    0, 0, GL_TEXTURE_WIDTH, addr, true);
            assertEquals(0L, MemoryUtil.memGetLong(addr));
            // The entry wrapper agrees on the same seat.
            DirectGlCaptureEntry.getTexLevelParameterNamed(
                    0, 0, GL_TEXTURE_WIDTH, addr, false);
            assertEquals(0, MemoryUtil.memGetInt(addr));
        } finally {
            MemoryUtil.memFree(out);
        }
        // A null out pointer is a no-op, not a crash.
        DirectGlCaptureTexLevelQuery.getTexLevelParameterNamed(
                0, 0, GL_TEXTURE_WIDTH, 0L, false);
    }
    @Test
    void dispatchLevelParameterAnswersZeroForAnUnrecordedTarget() {
        // Nothing is bound or recorded in this JVM, so the target resolves to no
        // texture and every pname seat answers 0, including the component-size
        // seat that answers 8 only when a level record exists.
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelParam(
                GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH));
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelParam(
                GL_TEXTURE_2D, 0, 0x1005)); // GL_TEXTURE_BORDER
        assertEquals(0, DirectGlCaptureTexLevelQuery.texLevelParam(
                GL_TEXTURE_2D, 0, 0x805C)); // GL_TEXTURE_RED_SIZE
    }

}
