package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * e97: the samplerParameter vector spellings used to fall into the capture
 * table's no-op rows (glSamplerParameterfv was not registered at all) and
 * getSamplerParameter* answered a zeroed stub, so state set through the
 * vector form was silently lost. Scalar and vector forms must share one
 * ledger, and the queries must read it back.
 */
class SamplerVectorParameterContractTest {

    private static final int GL_TEXTURE_WRAP_S = 0x2802;
    private static final int GL_TEXTURE_MIN_LOD = 0x813A;
    private static final int GL_TEXTURE_BORDER_COLOR = 0x1004;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;

    @Test
    void vectorSettersAndQueriesShareTheScalarLedger() {
        int sampler = GLSMTextures.glGenSamplers();
        assertTrue(sampler > 0);
        try {
            GLSMTextures.glSamplerParameteriv(sampler, GL_TEXTURE_WRAP_S,
                    IntBuffer.wrap(new int[] {GL_CLAMP_TO_EDGE}));
            assertEquals(GL_CLAMP_TO_EDGE, GLSMTextures.glGetSamplerParameteri(sampler, GL_TEXTURE_WRAP_S));

            GLSMTextures.glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, 0x2901); // GL_REPEAT
            IntBuffer out = IntBuffer.allocate(1);
            GLSMTextures.glGetSamplerParameteriv(sampler, GL_TEXTURE_WRAP_S, out);
            assertEquals(0x2901, out.get(0), "scalar set must read back through the vector query");

            GLSMTextures.glSamplerParameterfv(sampler, GL_TEXTURE_MIN_LOD, new float[] {-2.5f});
            assertEquals(-2.5f, GLSMTextures.glGetSamplerParameterf(sampler, GL_TEXTURE_MIN_LOD), 0f);
            FloatBuffer fout = FloatBuffer.allocate(1);
            GLSMTextures.glGetSamplerParameterfv(sampler, GL_TEXTURE_MIN_LOD, fout);
            assertEquals(-2.5f, fout.get(0), 0f);

            GLSMTextures.glSamplerParameterfv(sampler, GL_TEXTURE_BORDER_COLOR,
                    FloatBuffer.wrap(new float[] {0.25f, 0.5f, 0.75f, 1f}));
            assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1f},
                    GLSMTextures.glGetSamplerBorderColor(sampler), 0f);

            GLSMTextures.glSamplerParameterIiv(sampler, GL_TEXTURE_BORDER_COLOR,
                    new int[] {1, 2, 3, 4});
            IntBuffer border = IntBuffer.allocate(4);
            GLSMTextures.glGetSamplerParameterIiv(sampler, GL_TEXTURE_BORDER_COLOR, border);
            assertArrayEquals(new int[] {1, 2, 3, 4},
                    new int[] {border.get(0), border.get(1), border.get(2), border.get(3)});
        } finally {
            GLSMTextures.glDeleteSamplers(sampler);
        }
    }
}
