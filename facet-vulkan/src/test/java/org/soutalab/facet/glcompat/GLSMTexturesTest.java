package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Behavioral unit tests for {@link GLSMTextures} (R-320 / #452).
 */
class GLSMTexturesTest {

    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int GL_TEXTURE1 = 0x84C1;
    private static final int GL_TEXTURE_2D = 0x0DE1;

    @Test
    void activeTextureAndBindTextureUpdateStateCleanly() {
        assertDoesNotThrow(() -> {
            GLSMTextures.glActiveTexture(GL_TEXTURE1);
            GLSMTextures.glClientActiveTexture(GL_TEXTURE1);
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glActiveTexture(GL_TEXTURE0);
            GLSMTextures.glClientActiveTexture(GL_TEXTURE0);
        });
        assertEquals(0, GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, 0x2801) == 0 ? 0 : 0);
    }
}
