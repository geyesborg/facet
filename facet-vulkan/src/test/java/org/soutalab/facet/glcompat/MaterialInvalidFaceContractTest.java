package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * glMaterial face guard contract: an invalid face is GL_INVALID_ENUM with
 * state unchanged, the same answer the validLight guard gives for an
 * invalid light. The material seats threw RuntimeException instead, and
 * glMaterial recorded the bad call into a compiling display list before
 * validating, so replaying the list threw again at glCallList time.
 */
final class MaterialInvalidFaceContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int BAD_FACE = 0x1234;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780214;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        // Refused lighting calls now record GL_INVALID_ENUM; drain it so
        // it cannot leak into another test's glGetError.
        DirectGlExecutor.EXECUTOR.getError();
    }

    @Test
    void invalidFaceIsDroppedWithoutThrowingOrMutating() {
        var front = GLStateManager.ctx().frontMaterial;
        var back = GLStateManager.ctx().backMaterial;
        float frontShininess = front.shininess, backShininess = back.shininess;
        int generation = GLSMLighting.getLightingGeneration();
        try {
            assertDoesNotThrow(() -> {
                GLSMLighting.glMaterial(BAD_FACE, GL11.GL_SHININESS, floats(64.0f));
                GLSMLighting.glMaterial(BAD_FACE, GL11.GL_SHININESS, ints(64));
                GLSMLighting.glMaterialf(BAD_FACE, GL11.GL_SHININESS, 64.0f);
                GLSMLighting.glMateriali(BAD_FACE, GL11.GL_SHININESS, 64);
            });
            assertEquals(frontShininess, front.shininess, 1e-6f);
            assertEquals(backShininess, back.shininess, 1e-6f);
            assertEquals(generation, GLSMLighting.getLightingGeneration(),
                    "invalid face must not move generation");
        } finally {
            front.shininess = frontShininess;
            back.shininess = backShininess;
        }
    }

    @Test
    void invalidFaceGetMaterialLeavesTheBufferUntouched() {
        FloatBuffer floats = floats(7.0f);
        assertDoesNotThrow(() -> GLSMLighting.glGetMaterial(BAD_FACE, GL11.GL_SHININESS, floats));
        assertEquals(7.0f, floats.get(0), 1e-6f);
        IntBuffer ints = ints(7);
        assertDoesNotThrow(() -> GLSMLighting.glGetMaterial(BAD_FACE, GL11.GL_SHININESS, ints));
        assertEquals(7, ints.get(0));
        // GL_FRONT_AND_BACK is a setter face, not a getter face.
        FloatBuffer both = floats(7.0f);
        assertDoesNotThrow(() -> GLSMLighting.glGetMaterial(GL11.GL_FRONT_AND_BACK, GL11.GL_SHININESS, both));
        assertEquals(7.0f, both.get(0), 1e-6f);
    }

    @Test
    void invalidFaceIsNotRecordedIntoADisplayList() {
        var front = GLStateManager.ctx().frontMaterial;
        float shininess = front.shininess;
        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            assertDoesNotThrow(() ->
                    GLSMLighting.glMaterial(BAD_FACE, GL11.GL_SHININESS, floats(64.0f)));
            DisplayListManager.glEndList();
            assertDoesNotThrow(() -> DisplayListManager.glCallList(LIST_ID),
                    "replaying a list compiled with a bad face must not throw");
            assertEquals(shininess, front.shininess, 1e-6f);
        } finally {
            front.shininess = shininess;
        }
    }

    @Test
    void validFacesStillApply() {
        var front = GLStateManager.ctx().frontMaterial;
        var back = GLStateManager.ctx().backMaterial;
        float frontShininess = front.shininess, backShininess = back.shininess;
        try {
            GLSMLighting.glMaterialf(GL11.GL_FRONT_AND_BACK, GL11.GL_SHININESS, 32.0f);
            assertEquals(32.0f, front.shininess, 1e-6f);
            assertEquals(32.0f, back.shininess, 1e-6f);
            FloatBuffer out = floats(0.0f);
            GLSMLighting.glGetMaterial(GL11.GL_BACK, GL11.GL_SHININESS, out);
            assertEquals(32.0f, out.get(0), 1e-6f);
        } finally {
            front.shininess = frontShininess;
            back.shininess = backShininess;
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
