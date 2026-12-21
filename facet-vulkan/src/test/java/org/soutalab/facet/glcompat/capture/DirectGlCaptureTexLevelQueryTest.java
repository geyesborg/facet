package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;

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
}
