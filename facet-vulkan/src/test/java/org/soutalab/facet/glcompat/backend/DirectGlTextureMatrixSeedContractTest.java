package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLSMMatrices;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/**
 * The texture-matrix half of the excursion seed (item 29(b): Flan's gun stayed
 * day-bright at night).
 * <p>
 * Vanilla {@code enableLightmap} writes unit 1's texture matrix through raw
 * GL11 every frame (scale 1/256, translate 8), and that write lands only in
 * the household's per-unit stacks. The GLSM units' matrices are written by
 * GLSM-face calls alone, and {@code syncFromRegister} seeded the modelview
 * and projection across the bridge but not the texture matrices - so an FFP
 * draw inside the excursion shaded under an identity lightmap matrix, the
 * hand pin's pair (0,240) read as a raw UV outside the 16x16 lightmap, and
 * the gun texel never moved between night and day. These pins hold the
 * entrance bridge to seeding units 0 and 1 from the household, and the exit
 * bridge to writing a guest-moved matrix back.
 */
class DirectGlTextureMatrixSeedContractTest {

    /** Vanilla enableLightmap's matrix: scale 1/256 then translate 8, column-major. */
    private static final float[] LIGHTMAP_MATRIX = {
            1f / 256f, 0f, 0f, 0f,
            0f, 1f / 256f, 0f, 0f,
            0f, 0f, 1f / 256f, 0f,
            8f / 256f, 8f / 256f, 8f / 256f, 1f,
    };

    private final float[][] savedHousehold = new float[2][16];
    private final float[][] savedGlsm = new float[2][16];

    @BeforeEach
    void saveAndNormalize() {
        for (int unit = 0; unit < 2; unit++) {
            System.arraycopy(household().peekTextureMatrix(unit), 0, savedHousehold[unit], 0, 16);
            glsmMatrix(unit).get(savedGlsm[unit]);
            household().setTextureMatrix(unit, identity());
            GLSMMatrices.setTextureMatrix(unit, new Matrix4f());
        }
    }

    @AfterEach
    void restore() {
        for (int unit = 0; unit < 2; unit++) {
            household().setTextureMatrix(unit, savedHousehold[unit]);
            GLSMMatrices.setTextureMatrix(unit, new Matrix4f().set(savedGlsm[unit]));
        }
    }

    @Test
    void bridgeSeedsTheLightmapMatrixFromTheHousehold() {
        // The game's truth: enableLightmap's raw-GL11 write sits in the
        // household's unit-1 stack; the GLSM unit still holds identity.
        household().setTextureMatrix(1, LIGHTMAP_MATRIX.clone());
        assertEquals(1f, glsmMatrix(1).m00(), "the GLSM unit starts at identity");

        runBridgeIn();

        assertEquals(1f / 256f, glsmMatrix(1).m00(),
                "the bridge carries the household's unit-1 scale into the GLSM matrix");
        assertEquals(1f / 256f, glsmMatrix(1).m11());
        assertEquals(8f / 256f, glsmMatrix(1).m30(),
                "and its translation, so the pin pair (0,240) lands on the 16x16");
        assertEquals(8f / 256f, glsmMatrix(1).m31());
        assertEquals(1f, glsmMatrix(0).m00(), "unit 0 stays the identity the household holds");
    }

    @Test
    void bridgeWritesAGuestMovedMatrixBackToTheHousehold() {
        runBridgeIn();
        // The guest moves unit 1's matrix through the GLSM face mid-excursion.
        GLSMMatrices.setTextureMatrix(1, new Matrix4f().set(LIGHTMAP_MATRIX));

        runBridgeOut();

        float[] householdMatrix = household().textureMatrix(1);
        assertEquals(1f / 256f, householdMatrix[0],
                "the exit bridge leaves the guest's outcome in the household stack");
        assertEquals(8f / 256f, householdMatrix[12]);
    }

    // ------------------------------------------------------------- the bridge

    private static void runBridgeIn() {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(new DirectGlExecutorTest.FakeSink());
        executor.syncFromRegister(Lane2StateMirror.current().register());
    }

    private static void runBridgeOut() {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(new DirectGlExecutorTest.FakeSink());
        executor.syncToRegister(Lane2StateMirror.current().register());
    }

    // ------------------------------------------------------------ state access

    private static Lane2ImmediateState household() {
        return Lane2StateMirror.current().immediate();
    }

    private static Matrix4f glsmMatrix(int unit) {
        return GLStateManager.getTextures().getTextureUnitMatrix(unit);
    }

    private static float[] identity() {
        float[] identity = new float[16];
        identity[0] = identity[5] = identity[10] = identity[15] = 1f;
        return identity;
    }
}
