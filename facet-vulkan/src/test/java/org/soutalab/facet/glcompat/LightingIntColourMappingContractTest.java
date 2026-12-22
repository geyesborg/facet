package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/**
 * Integer lighting colour contract: glLightiv/glMaterialiv/glLightModeliv
 * colour components map linearly with the most positive representable value
 * at 1.0 and the most negative at -1.0 (0 stays 0). The seat used the
 * shifted vertex-colour rule ((v - MIN) / MAX_UNSIGNED), so integer 0 landed
 * at 0.5 and Integer.MIN_VALUE at 0, and the integer getter
 * (value * Integer.MAX_VALUE) could not round-trip what the setter stored.
 */
final class LightingIntColourMappingContractTest {

    private static final int[] COLOUR = {Integer.MAX_VALUE, 0, Integer.MIN_VALUE, Integer.MAX_VALUE};

    @Test
    void lightIntAmbientMapsSignedRange() {
        var light = GLStateManager.ctx().lightDataStates[3];
        float r = light.ambient.x, g = light.ambient.y, b = light.ambient.z, a = light.ambient.w;
        try {
            GLSMLighting.glLight(GL11.GL_LIGHT3, GL11.GL_AMBIENT, ints(COLOUR));
            FloatBuffer out = BufferUtils.createFloatBuffer(4);
            GLSMLighting.glGetLight(GL11.GL_LIGHT3, GL11.GL_AMBIENT, out);
            assertEquals(1.0f, out.get(0), 1e-6f);
            assertEquals(0.0f, out.get(1), 1e-6f, "integer 0 must stay 0, not shift to 0.5");
            assertEquals(-1.0f, out.get(2), 1e-6f, "most negative integer must map to -1");
            assertEquals(1.0f, out.get(3), 1e-6f);
            IntBuffer ints = BufferUtils.createIntBuffer(4);
            GLSMLighting.glGetLight(GL11.GL_LIGHT3, GL11.GL_AMBIENT, ints);
            assertEquals(Integer.MAX_VALUE, ints.get(0));
            assertEquals(0, ints.get(1), "integer form must round-trip");
        } finally {
            light.ambient.set(r, g, b, a);
        }
    }

    @Test
    void materialIntEmissionMapsSignedRange() {
        var material = GLStateManager.ctx().frontMaterial;
        float r = material.emission.x, g = material.emission.y, b = material.emission.z, a = material.emission.w;
        try {
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_EMISSION, ints(COLOUR));
            FloatBuffer out = BufferUtils.createFloatBuffer(4);
            GLSMLighting.glGetMaterial(GL11.GL_FRONT, GL11.GL_EMISSION, out);
            assertEquals(1.0f, out.get(0), 1e-6f);
            assertEquals(0.0f, out.get(1), 1e-6f);
            assertEquals(-1.0f, out.get(2), 1e-6f);
            assertEquals(1.0f, out.get(3), 1e-6f);
        } finally {
            material.emission.set(r, g, b, a);
        }
    }

    @Test
    void lightModelIntAmbientMapsSignedRange() {
        var model = GLStateManager.ctx().lightModel;
        float r = model.ambient.x, g = model.ambient.y, b = model.ambient.z, a = model.ambient.w;
        try {
            GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_AMBIENT, ints(COLOUR));
            assertEquals(1.0f, model.ambient.x, 1e-6f);
            assertEquals(0.0f, model.ambient.y, 1e-6f);
            assertEquals(-1.0f, model.ambient.z, 1e-6f);
            assertEquals(1.0f, model.ambient.w, 1e-6f);
        } finally {
            model.ambient.set(r, g, b, a);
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
