package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An undefined filter/wrap value is GL_INVALID_ENUM with the texture
 * parameter unchanged. Recording it overwrote the cached filter/wrap, so
 * glGetTexParameteri answered a refused value back.
 */
class GLSMTexParameterEnumContractTest {

    private static final int GL_TEXTURE0 = 0x84C0;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_MIN_FILTER = 0x2801;
    private static final int GL_TEXTURE_WRAP_S = 0x2802;
    private static final int GL_TEXTURE_WRAP_T = 0x2803;
    private static final int GL_NEAREST = 0x2600;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_NEAREST_MIPMAP_LINEAR = 0x2702;
    private static final int GL_REPEAT = 0x2901;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;
    private static final int BOGUS = 0x1234;

    @Test
    void undefinedFilterAndWrapValuesLeaveTheParameterUnchanged() {
        GLSMTextures.glActiveTexture(GL_TEXTURE0);
        int tex = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, tex);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, BOGUS);
            // A mipmap filter is defined for minification only.
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST_MIPMAP_LINEAR);
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, BOGUS);
            GLSMTextures.glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, BOGUS);

            assertEquals(GL_LINEAR, GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER));
            assertEquals(GL_NEAREST, GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER));
            assertEquals(GL_REPEAT, GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S));
            assertEquals(GL_CLAMP_TO_EDGE, GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T));

            // Defined values still land, mipmap minification included.
            GLSMTextures.glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST_MIPMAP_LINEAR);
            assertEquals(GL_NEAREST_MIPMAP_LINEAR,
                    GLSMTextures.glGetTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER));
        } finally {
            GLSMTextures.glBindTexture(GL_TEXTURE_2D, 0);
            GLSMTextures.glDeleteTextures(tex);
        }
    }

    @Test
    void validEnumTableCoversOnlyTheEnumPnames() {
        assertTrue(GLSMTextures.validTexParameterEnum(GL_TEXTURE_MIN_FILTER, GL_NEAREST_MIPMAP_LINEAR));
        assertFalse(GLSMTextures.validTexParameterEnum(GL_TEXTURE_MAG_FILTER, GL_NEAREST_MIPMAP_LINEAR));
        assertFalse(GLSMTextures.validTexParameterEnum(GL_TEXTURE_WRAP_S, BOGUS));
        // A numeric pname is not this seat's to refuse.
        assertTrue(GLSMTextures.validTexParameterEnum(0x813C, -3));
    }
}
