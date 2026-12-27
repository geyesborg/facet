package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.ImmediateFogState;

/**
 * The hint fog doors write the fog owner directly, whose silent refusal
 * made a raw {@code glFogf(GL_FOG_DENSITY, -1)} report GL_NO_ERROR while
 * the GLSM seat recorded GL_INVALID_VALUE. Refused hint calls now record
 * the same error and leave the owner standing; valid calls land as before.
 */
class FacetGllessHintFogRefusalErrorContractTest {

    private static final int GL_FOG_DENSITY = 0x0B62;
    private static final int GL_FOG_MODE = 0x0B65;
    private static final int GL_FOG_COLOR = 0x0B66;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_NO_ERROR = 0;

    @Test
    void hintFogRefusalsRecordTheirError() {
        ImmediateFogState fog = ImmediateFogState.current();
        float savedDensity = fog.getFogDensity();
        int savedMode = fog.glMode();
        float[] savedColor = fog.getFogColor().clone();
        FloatBuffer params = MemoryUtil.memAllocFloat(4);
        try {
            FacetGllessHint.glFogf(GL_FOG_DENSITY, 0.375f);
            assertEquals(0.375f, fog.getFogDensity(), 1e-6f,
                    "a valid hint fog call still reaches the owner");
            DirectGlExecutor.EXECUTOR.getError();

            FacetGllessHint.glFogf(GL_FOG_DENSITY, -1.0f);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint negative density records GL_INVALID_VALUE");
            FacetGllessHint.glFogf(0x1234, 0.5f);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint undefined pname records GL_INVALID_ENUM");
            FacetGllessHint.glFogi(GL_FOG_MODE, 0x1234);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint unknown fog mode records GL_INVALID_ENUM");
            assertEquals(0.375f, fog.getFogDensity(), 1e-6f,
                    "hint refusals leave the owner's density standing");

            params.put(0, Float.NaN).put(1, 0.5f).put(2, 0.5f).put(3, 1.0f);
            FacetGllessHint.glFogfv(GL_FOG_COLOR, MemoryUtil.memAddress(params));
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint non-finite colour records GL_INVALID_VALUE");
            params.put(0, -2.0f);
            FacetGllessHint.glFogfv(GL_FOG_DENSITY, MemoryUtil.memAddress(params));
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint vector negative density records GL_INVALID_VALUE");
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        } finally {
            MemoryUtil.memFree(params);
            fog.parameter(GL_FOG_DENSITY, savedDensity);
            fog.parameter(GL_FOG_MODE, savedMode);
            fog.color(savedColor[0], savedColor[1], savedColor[2], savedColor[3]);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
