package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * GL_COLOR_INDEXES form agreement: the float seat flips the y/z components
 * only on NVIDIA, whose driver is known to swap them for glMaterial. The
 * integer seat flipped unconditionally, so on every other vendor the same
 * material set through glMaterialiv stored (x, z, y) where glMaterialfv
 * stored (x, y, z), and glGetMaterial reported the swapped indexes.
 */
final class MaterialColourIndexesIntFormContractTest {

    @Test
    void intAndFloatFormsStoreTheSameIndexes() {
        var material = GLStateManager.ctx().frontMaterial;
        float x = material.colorIndexes.x, y = material.colorIndexes.y, z = material.colorIndexes.z;
        try {
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_COLOR_INDEXES,
                    floats(2.0f, 3.0f, 4.0f));
            float fx = material.colorIndexes.x, fy = material.colorIndexes.y, fz = material.colorIndexes.z;
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_COLOR_INDEXES,
                    ints(2, 3, 4));
            assertEquals(fx, material.colorIndexes.x, 1e-6f);
            assertEquals(fy, material.colorIndexes.y, 1e-6f,
                    "integer form must apply the same vendor rule as the float form");
            assertEquals(fz, material.colorIndexes.z, 1e-6f);
        } finally {
            material.colorIndexes.set(x, y, z);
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
