package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * Lighting pname guard contract: an undefined pname (or a vector pname in a
 * scalar form) is GL_INVALID_ENUM with state unchanged, the same answer an
 * invalid face/light gets. The setters used to record the dead call into a
 * compiling display list, mark the state modified and bump the lighting
 * generation on a call that changed nothing, so replay re-ran it too.
 */
final class LightingUndefinedPnameContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int BAD_PNAME = 0x1234;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780215;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        // Refused lighting calls now record GL_INVALID_ENUM; drain it so
        // it cannot leak into another test's glGetError.
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void undefinedPnameIsDroppedWithoutMovingGeneration() {
        int generation = GLSMLighting.getLightingGeneration();
        assertDoesNotThrow(() -> {
            GLSMLighting.glMaterial(GL11.GL_FRONT, BAD_PNAME, floats(1.0f, 2.0f, 3.0f, 4.0f));
            GLSMLighting.glMaterial(GL11.GL_FRONT, BAD_PNAME, ints(1, 2, 3, 4));
            GLSMLighting.glMaterialf(GL11.GL_FRONT, BAD_PNAME, 64.0f);
            GLSMLighting.glMateriali(GL11.GL_FRONT, BAD_PNAME, 64);
            GLSMLighting.glLight(GL11.GL_LIGHT0, BAD_PNAME, floats(1.0f, 2.0f, 3.0f, 4.0f));
            GLSMLighting.glLight(GL11.GL_LIGHT0, BAD_PNAME, ints(1, 2, 3, 4));
            GLSMLighting.glLightf(GL11.GL_LIGHT0, BAD_PNAME, 1.0f);
            GLSMLighting.glLighti(GL11.GL_LIGHT0, BAD_PNAME, 1);
            GLSMLighting.glLightModel(BAD_PNAME, floats(1.0f, 2.0f, 3.0f, 4.0f));
            GLSMLighting.glLightModel(BAD_PNAME, ints(1, 2, 3, 4));
            GLSMLighting.glLightModelf(BAD_PNAME, 1.0f);
            GLSMLighting.glLightModeli(BAD_PNAME, 1);
        });
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "undefined pname must not move generation");
    }

    @Test
    void vectorPnameInScalarFormIsDroppedWithoutMovingGeneration() {
        int generation = GLSMLighting.getLightingGeneration();
        assertDoesNotThrow(() -> {
            GLSMLighting.glMaterialf(GL11.GL_FRONT, GL11.GL_AMBIENT, 64.0f);
            GLSMLighting.glLightf(GL11.GL_LIGHT0, GL11.GL_POSITION, 1.0f);
            GLSMLighting.glLighti(GL11.GL_LIGHT0, GL11.GL_DIFFUSE, 1);
            GLSMLighting.glLightModelf(GL11.GL_LIGHT_MODEL_AMBIENT, 1.0f);
            GLSMLighting.glLightModeli(GL11.GL_LIGHT_MODEL_AMBIENT, 1);
        });
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "vector pname in a scalar form must not move generation");
    }

    @Test
    void undefinedPnameIsNotRecordedIntoADisplayList() {
        int generation = GLSMLighting.getLightingGeneration();
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        assertDoesNotThrow(() -> {
            GLSMLighting.glMaterial(GL11.GL_FRONT, BAD_PNAME, floats(1.0f, 2.0f, 3.0f, 4.0f));
            GLSMLighting.glLightf(GL11.GL_LIGHT0, BAD_PNAME, 1.0f);
            GLSMLighting.glLightModeli(BAD_PNAME, 1);
        });
        DisplayListManager.glEndList();
        assertDoesNotThrow(() -> DisplayListManager.glCallList(LIST_ID));
        assertEquals(generation, GLSMLighting.getLightingGeneration(),
                "replaying a list compiled with a bad pname must not move generation");
    }

    @Test
    void definedPnamesStillApply() {
        var front = GLStateManager.ctx().frontMaterial;
        float shininess = front.shininess;
        int generation = GLSMLighting.getLightingGeneration();
        try {
            GLSMLighting.glMaterialf(GL11.GL_FRONT, GL11.GL_SHININESS, 32.0f);
            assertEquals(32.0f, front.shininess, 1e-6f);
            GLSMLighting.glLightf(GL11.GL_LIGHT0, GL11.GL_SPOT_CUTOFF, 45.0f);
            GLSMLighting.glLightModeli(GL11.GL_LIGHT_MODEL_TWO_SIDE, 1);
            assertTrue(GLSMLighting.getLightingGeneration() > generation,
                    "defined pnames still land and move generation");
        } finally {
            front.shininess = shininess;
            GLSMLighting.glLightf(GL11.GL_LIGHT0, GL11.GL_SPOT_CUTOFF, 180.0f);
            GLSMLighting.glLightModeli(GL11.GL_LIGHT_MODEL_TWO_SIDE, 0);
        }
    }

    private static IntBuffer ints(int... values) {
        IntBuffer buffer = BufferUtils.createIntBuffer(values.length);
        buffer.put(values).flip();
        return buffer;
    }

    private static FloatBuffer floats(float... values) {
        FloatBuffer buffer = BufferUtils.createFloatBuffer(values.length);
        buffer.put(values).flip();
        return buffer;
    }
}
