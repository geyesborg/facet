package org.soutalab.facet.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.GLSMLighting;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * The hint lighting doors used to pre-guard an invalid light/face/pname/
 * pointer and drop the call before GLSMLighting could record its error,
 * so a raw glLightf(GL_LIGHT0 + 99, ...) reported GL_NO_ERROR while the
 * GLSM spelling recorded GL_INVALID_ENUM. Invalid hint calls now reach
 * the seat and record the same error (a null pointer with valid enums is
 * GL_INVALID_VALUE), with state and generation unchanged; valid calls
 * land as before.
 */
class FacetGllessHintLightingRefusalErrorContractTest {

    private static final int GL_LIGHT0 = 0x4000;
    private static final int GL_SPOT_CUTOFF = 0x1206;
    private static final int GL_SPOT_DIRECTION = 0x1204;
    private static final int GL_FRONT = 0x0404;
    private static final int GL_DIFFUSE = 0x1201;
    private static final int GL_SHININESS = 0x1601;
    private static final int GL_LIGHT_MODEL_AMBIENT = 0x0B53;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_NO_ERROR = 0;
    private static final int BAD = 0x1234;

    @Test
    void hintLightingRefusalsRecordTheirError() {
        var ctx = GLStateManager.ctx();
        float cutoffBefore = ctx.lightDataStates[0].spotCutoff;
        float shininessBefore = ctx.frontMaterial.shininess;
        FloatBuffer floats = MemoryUtil.memAllocFloat(4);
        try {
            floats.put(0, 0.25f).put(1, -0.5f).put(2, 0.75f).put(3, 1.0f);
            long addr = MemoryUtil.memAddress(floats);
            FacetGllessHint.glLightf(GL_LIGHT0, GL_SPOT_CUTOFF, 42.5f);
            FacetGllessHint.glMaterialf(GL_FRONT, GL_SHININESS, 17.25f);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "valid hint lighting calls record no error");
            int generation = GLSMLighting.getLightingGeneration();

            FacetGllessHint.glLightf(GL_LIGHT0 + 99, GL_SPOT_CUTOFF, 1.0f);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint invalid light records GL_INVALID_ENUM");
            FacetGllessHint.glLighti(GL_LIGHT0 - 1, 0x1205, 1);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint invalid light (int form) records GL_INVALID_ENUM");
            FacetGllessHint.glMaterialf(BAD, GL_SHININESS, 1.0f);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint invalid material face records GL_INVALID_ENUM");
            FacetGllessHint.glMateriali(BAD, GL_SHININESS, 1);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint invalid material face (int form) records GL_INVALID_ENUM");
            FacetGllessHint.glLightfv(GL_LIGHT0 + 99, GL_SPOT_DIRECTION, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint invalid light (vector form) records GL_INVALID_ENUM");
            FacetGllessHint.glLightiv(GL_LIGHT0, BAD, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint undefined light pname records GL_INVALID_ENUM");
            FacetGllessHint.glMaterialfv(BAD, GL_DIFFUSE, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint invalid material face (vector form) records GL_INVALID_ENUM");
            FacetGllessHint.glMaterialiv(GL_FRONT, BAD, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint undefined material pname records GL_INVALID_ENUM");
            FacetGllessHint.glLightModelfv(BAD, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint undefined light-model pname records GL_INVALID_ENUM");
            FacetGllessHint.glLightModeliv(BAD, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                    "hint undefined light-model pname (int form) records GL_INVALID_ENUM");
            FacetGllessHint.glMaterialfv(GL_FRONT, GL_DIFFUSE, 0L);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint null material pointer records GL_INVALID_VALUE");
            FacetGllessHint.glLightfv(GL_LIGHT0, GL_SPOT_DIRECTION, 0L);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint null light pointer records GL_INVALID_VALUE");
            FacetGllessHint.glLightModelfv(GL_LIGHT_MODEL_AMBIENT, 0L);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError(),
                    "hint null light-model pointer records GL_INVALID_VALUE");

            assertEquals(42.5f, ctx.lightDataStates[0].spotCutoff, 1e-6f,
                    "hint refusals leave the cutoff standing");
            assertEquals(17.25f, ctx.frontMaterial.shininess, 1e-6f,
                    "hint refusals leave the shininess standing");
            assertEquals(generation, GLSMLighting.getLightingGeneration(),
                    "hint refusals move no generation");
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                    "the recorded error is read-and-clear");
        } finally {
            GLSMLighting.glLightf(GL_LIGHT0, GL_SPOT_CUTOFF, cutoffBefore);
            GLSMLighting.glMaterialf(GL_FRONT, GL_SHININESS, shininessBefore);
            MemoryUtil.memFree(floats);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
