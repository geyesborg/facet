package org.soutalab.facet.vulkan;

import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The state model that replaces the GlStateManager calls a mod makes. Two properties matter for the API swap: the
 * matrix stack has to behave like the one mods already use (push/pop, multiplication order), and the pipeline key has
 * to change exactly when the pipeline would have to.
 */
class Lane2ImmediateStateTest {
    @Test
    void initialDepthFuncIsGlLess() {
        // R-136: the funnel starts at GL's own initial depth function (GL_LESS, 513), so a frame in
        // which the game never calls depthFunc draws the way GL would. It used to start at 515
        // (GL_LEQUAL), which the selection-box discriminator leg measured on all 48 live batches.
        Lane2ImmediateState state = new Lane2ImmediateState();
        assertEquals(513, state.depthFunc());
        state.depthFunc(515);
        assertEquals(515, state.depthFunc());
    }

    @Test
    void repeatedRangeTextureBindsCannotKeepDiagnosticsOpenOrSuppressBinding() throws Exception {
        // Replay the real failure: every observed bind was in 40..60, so the ordinary budget never advanced.
        var ordinaryBudget = Lane2ImmediateState.class.getDeclaredField("unitLogs");
        var rangeBudget = Lane2ImmediateState.class.getDeclaredField("unitRangeLogs");
        ordinaryBudget.setAccessible(true);
        rangeBudget.setAccessible(true);
        int ordinaryBefore = ordinaryBudget.getInt(null);
        int rangeBefore = rangeBudget.getInt(null);
        var previousOut = System.out;
        var bytes = new java.io.ByteArrayOutputStream();
        try (var output = new java.io.PrintStream(bytes)) {
            System.setOut(output);
            ordinaryBudget.setInt(null, 0);
            rangeBudget.setInt(null, 0);
            var raster = new NativeRasterState();
            var state = new Lane2ImmediateState(raster, new NativeTextureBindings(raster));
            for (int i = 0; i < 4096; i++) state.bindTexture(40 + i % 21);
            assertEquals(40 + 4095 % 21, state.boundTextureName(), "the log cap must not cap the actual binds");
            long lines = bytes.toString().lines().filter(line -> line.contains("FACET_UNIT_BIND")).count();
            assertTrue(lines > 0 && lines <= 100, "diagnostics must be exercised and bounded, got " + lines);
        } finally {
            System.setOut(previousOut);
            ordinaryBudget.setInt(null, ordinaryBefore);
            rangeBudget.setInt(null, rangeBefore);
        }
    }

    @Test
    void pushAndPopRestoreTheActiveMatrix() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        float[] identity = state.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
        state.pushMatrix();
        state.loadMatrix(translation(2.0f, 3.0f, 4.0f));
        assertArrayEquals(translation(2.0f, 3.0f, 4.0f), state.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW));
        state.popMatrix();
        assertArrayEquals(identity, state.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW));
    }

    @Test
    void projectionAndModelViewStacksAreIndependent() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.matrixMode(Lane2ImmediateState.MATRIX_MODE_PROJECTION);
        state.pushMatrix();
        state.loadMatrix(translation(1.0f, 0.0f, 0.0f));
        assertArrayEquals(translation(1.0f, 0.0f, 0.0f), state.matrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION));
        assertArrayEquals(identity(), state.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW));
        state.matrixMode(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
        state.popMatrix();
        assertArrayEquals(identity(), state.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW));
    }

    @Test
    void multiplicationFollowsTheColumnMajorOrderMinecraftUses() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.loadMatrix(translation(1.0f, 2.0f, 3.0f));
        state.multiplyMatrix(scale(2.0f, 2.0f, 2.0f));
        float[] product = state.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
        // translate(1,2,3) * scale(2) keeps the translation and doubles the basis, column-major.
        assertEquals(2.0f, product[0], 1e-5f);
        assertEquals(2.0f, product[5], 1e-5f);
        assertEquals(1.0f, product[12], 1e-5f);
        assertEquals(2.0f, product[13], 1e-5f);
    }

    @Test
    void thePipelineKeyTracksPipelineStateAndIgnoresPushConstantState() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        long base = state.pipelineKey(42);
        state.color(0.5f, 0.5f, 0.5f, 0.5f);
        assertEquals(base, state.pipelineKey(42), "colour is a push constant, not pipeline state");
        state.blendEnabled(true);
        assertNotEquals(base, state.pipelineKey(42), "enabling blend needs another pipeline");
        long blended = state.pipelineKey(42);
        state.blendFunc(Lane2ImmediateState.BLEND_SRC_ALPHA, Lane2ImmediateState.BLEND_ONE_MINUS_SRC_ALPHA,
                Lane2ImmediateState.BLEND_ONE, Lane2ImmediateState.BLEND_ZERO);
        assertNotEquals(blended, state.pipelineKey(42), "a different blend function needs another pipeline");
        state.blendEnabled(false);
        assertEquals(base, state.pipelineKey(42), "disabling blend returns to the earlier pipeline");
    }

    @Test
    void thePipelineKeyTracksTheCulledFaceAndTheWinding() {
        // The face and the winding bake into the rasteriser state, so two draws that differ only in them cannot share
        // a pipeline. The fixture's front-culled arm is the picture that measures it.
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.cullEnabled(true);
        long back = state.pipelineKey(42);
        state.cullFace(VulkanCullState.GL_FRONT);
        assertNotEquals(back, state.pipelineKey(42), "GL_FRONT needs its own pipeline");
        long front = state.pipelineKey(42);
        state.frontFace(VulkanCullState.GL_CW);
        assertNotEquals(front, state.pipelineKey(42), "the winding needs its own pipeline");
        state.cullEnabled(false);
        long off = state.pipelineKey(42);
        state.cullFace(VulkanCullState.GL_BACK);
        state.frontFace(VulkanCullState.GL_CCW);
        assertEquals(off, state.pipelineKey(42), "with culling off neither the face nor the winding is read");
        state.cullEnabled(true);
        assertEquals(VulkanCullState.BACK, state.cullState(), "and the mirror answers GL's own default pair");
    }

    @Test
    void theKeyDependsOnTheVertexFormat() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        assertNotEquals(state.pipelineKey(1), state.pipelineKey(2));
        assertTrue(state.describe().contains("depthTest"));
    }

    /**
     * A {@code glPopAttrib(GL_LIGHTING_BIT)} puts the eye-space payload back <em>without</em> the modelview multiply.
     *
     * <p>The distinction is the whole point of the restore path. {@code setLightPosition} folds the modelview in force
     * at the call into the stored value, which is what the driver does when a caller sets a light; a restore is the
     * opposite operation, because the snapshot already holds eye-space values and the modelview at pop time is the
     * pushed block's. A restore that went through the setter would rotate the saved direction by the block's transform
     * - the one thing a pop must not do - and the test below would see the rotated value instead of the saved one.
     */
    @Test
    void theLightingPayloadComesBackWithoutTheModelviewMultiply() {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.setLightPosition(0, 0.2f, 1.0f, -0.7f);
        state.setLightDiffuse(0, 0.6f, 0.6f, 0.6f);
        state.setLightAmbient(0.4f, 0.4f, 0.4f);
        float[] directions = state.lightDirections().clone();
        float[] diffuse = state.lightDiffuse().clone();
        float[] ambient = state.lightAmbient().clone();
        int shade = state.shadeModel();
        long generation = state.lightGeneration();

        // The pushed block: a different modelview, the same world-space direction, a different diffuse and shade model.
        state.pushMatrix();
        state.loadMatrix(scale(2.0f, 3.0f, 4.0f));
        state.setLightPosition(0, 0.2f, 1.0f, -0.7f);
        state.setLightDiffuse(0, 0.1f, 0.2f, 0.3f);
        state.shadeModel(Lane2ImmediateState.SHADE_FLAT);
        assertNotEquals(directions[0], state.lightDirections()[0],
                "the block's modelview moved the stored eye-space direction, which is what the pop has to undo");
        assertNotEquals(diffuse[1], state.lightDiffuse()[1]);

        assertTrue(state.restoreLightState(directions, diffuse, ambient, shade),
                "the restore reports that it moved a value");
        assertArrayEquals(directions, state.lightDirections(),
                "the saved eye-space direction, not the block's transform applied to it again");
        assertArrayEquals(diffuse, state.lightDiffuse());
        assertArrayEquals(ambient, state.lightAmbient());
        assertEquals(shade, state.shadeModel());
        assertTrue(state.lightGeneration() > generation,
                "the generation moves, so an immediate group opened before the pop cannot be reused after it");
        state.popMatrix();

        assertFalse(state.restoreLightState(directions, diffuse, ambient, shade),
                "a pop that restores the values already in force reports no change, so the group is not split for"
                        + " nothing - vanilla re-sets the same two lights on every enableStandardItemLighting");
    }

    private static float[] identity() {
        float[] matrix = new float[16];
        matrix[0] = 1.0f;
        matrix[5] = 1.0f;
        matrix[10] = 1.0f;
        matrix[15] = 1.0f;
        return matrix;
    }

    private static float[] translation(float x, float y, float z) {
        float[] matrix = identity();
        matrix[12] = x;
        matrix[13] = y;
        matrix[14] = z;
        return matrix;
    }

    private static float[] scale(float x, float y, float z) {
        float[] matrix = identity();
        matrix[0] = x;
        matrix[5] = y;
        matrix[10] = z;
        return matrix;
    }
}
