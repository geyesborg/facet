package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

/**
 * Display-list recording of the integer lighting forms: glMaterialiv,
 * glLightiv and glLightModeliv record through the float command stream, so
 * the recorded values must be the values the direct seat applied. The
 * recording conversion ran every integer through the colour mapping, so a
 * recorded shininess of 64, colour indexes, light position, attenuation or
 * local-viewer flag replayed as roughly 0.5 instead of the value compiled
 * into the list. Only colour components are normalized; every other
 * parameter is recorded as its plain float value.
 */
final class LightingIntRecordingContractTest {

    private static final int GL_COMPILE = 0x1300;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 780213;

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
    }

    @Test
    void recordedMaterialShininessAndColourIndexesReplayAsCompiled() {
        var material = GLStateManager.ctx().frontMaterial;
        float shininess = material.shininess;
        float x = material.colorIndexes.x, y = material.colorIndexes.y, z = material.colorIndexes.z;
        try {
            material.shininess = 0.0f;
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_SHININESS, ints(64));
            GLSMLighting.glMaterial(GL11.GL_FRONT, GL11.GL_COLOR_INDEXES, ints(2, 3, 4));
            DisplayListManager.glEndList();
            assertEquals(0.0f, material.shininess, 1e-6f, "compile must not execute");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(64.0f, material.shininess, 1e-6f, "recorded shininess must replay as 64");
            // Colour indexes replay through the float seat, whose vendor rule
            // decides the y/z order; either way no component may be ~0.5.
            assertEquals(2.0f, material.colorIndexes.x, 1e-6f);
            float lo = Math.min(material.colorIndexes.y, material.colorIndexes.z);
            float hi = Math.max(material.colorIndexes.y, material.colorIndexes.z);
            assertEquals(3.0f, lo, 1e-6f);
            assertEquals(4.0f, hi, 1e-6f);
        } finally {
            material.shininess = shininess;
            material.colorIndexes.set(x, y, z);
        }
    }

    @Test
    void recordedLightScalarsReplayAsCompiled() {
        var light = GLStateManager.ctx().lightDataStates[5];
        float exponent = light.spotExponent, cutoff = light.spotCutoff, cos = light.spotCosCutoff;
        float constant = light.constantAttenuation;
        try {
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMLighting.glLight(GL11.GL_LIGHT5, GL11.GL_SPOT_EXPONENT, ints(32));
            GLSMLighting.glLight(GL11.GL_LIGHT5, GL11.GL_SPOT_CUTOFF, ints(45));
            GLSMLighting.glLight(GL11.GL_LIGHT5, GL11.GL_CONSTANT_ATTENUATION, ints(2));
            DisplayListManager.glEndList();
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(32.0f, light.spotExponent, 1e-6f);
            assertEquals(45.0f, light.spotCutoff, 1e-6f);
            assertEquals(2.0f, light.constantAttenuation, 1e-6f);
        } finally {
            light.spotExponent = exponent;
            light.spotCutoff = cutoff;
            light.spotCosCutoff = cos;
            light.constantAttenuation = constant;
        }
    }

    @Test
    void recordedLightModelFlagsReplayAsCompiled() {
        var model = GLStateManager.ctx().lightModel;
        float localViewer = model.localViewer, twoSide = model.twoSide;
        int colorControl = model.colorControl;
        try {
            model.localViewer = 0.0f;
            model.twoSide = 0.0f;
            DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
            GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_LOCAL_VIEWER, ints(1));
            GLSMLighting.glLightModel(GL11.GL_LIGHT_MODEL_TWO_SIDE, ints(1));
            GLSMLighting.glLightModel(GL12.GL_LIGHT_MODEL_COLOR_CONTROL,
                    ints(GL12.GL_SEPARATE_SPECULAR_COLOR));
            DisplayListManager.glEndList();
            assertEquals(0.0f, model.localViewer, 1e-6f, "compile must not execute");
            DisplayListManager.glCallList(LIST_ID);
            assertEquals(1.0f, model.localViewer, 1e-6f);
            assertEquals(1.0f, model.twoSide, 1e-6f);
            assertEquals(GL12.GL_SEPARATE_SPECULAR_COLOR, model.colorControl);
        } finally {
            model.localViewer = localViewer;
            model.twoSide = twoSide;
            model.colorControl = colorControl;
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
