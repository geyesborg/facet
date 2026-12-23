package org.soutalab.facet.vulkan.lane2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/**
 * A translation followed by its opposite must give back the matrix it started from, bit for bit.
 *
 * <p>Vanilla {@code ModelRenderer.render} moves an unrotated part out and back with two translations instead of a
 * push and a pop, and a render layer (spider eyes, enchantment glint) replays the model right after its body did.
 * When the moves leave a rounding error behind, the layer lands at another depth than the body and loses pixels.
 */
class ModelviewTranslateRoundTripContractTest {

    private static final float PART = 1.0f / 16.0f;
    private static final int POSES = 400;

    @Test
    void spiderPartsReturnToTheMatrixTheBodyStartedFrom() {
        // ModelSpider's head, neck and body, in render order: none of them is rotated in this pose.
        float[][] parts = {{0.0f, 15.0f, -3.0f}, {0.0f, 15.0f, 0.0f}, {0.0f, 15.0f, 9.0f}};
        int moved = 0;
        for (float[] start : poses()) {
            RenderStateTable table = tableAt(start);
            for (float[] part : parts) {
                table.translate(part[0] * PART, part[1] * PART, part[2] * PART);
                table.translate(-part[0] * PART, -part[1] * PART, -part[2] * PART);
            }
            if (!java.util.Arrays.equals(start, current(table))) {
                moved++;
            }
        }
        assertEquals(0, moved, "poses whose matrix changed after the parts moved out and back, of " + POSES);
    }

    @Test
    void nestedMovesUnwindExactly() {
        for (float[] start : poses()) {
            RenderStateTable table = tableAt(start);
            table.translate(0.1f, 0.2f, 0.3f);
            float[] parent = current(table);
            table.translate(0.0f, 0.9375f, -0.1875f);
            table.pushMatrix();
            table.rotate(30.0f, 0.0f, 1.0f, 0.0f);
            table.translate(5.0f, 6.0f, 7.0f);
            table.popMatrix();
            table.translate(0.0f, -0.9375f, 0.1875f);
            assertArrayEquals(parent, current(table), "the child's moves cancel");
            table.translate(-0.1f, -0.2f, -0.3f);
            assertArrayEquals(start, current(table), "the parent's moves cancel");
        }
    }

    @Test
    void aReplacedMatrixIsTheOneTheNextTranslationStartsFrom() {
        for (float[] start : poses()) {
            RenderStateTable table = tableAt(new Matrix4f().translation(3.0f, 4.0f, 5.0f).get(new float[16]));
            table.translate(1.0f, 2.0f, 3.0f);
            table.setModelviewMatrix(start);
            table.translate(0.25f, -0.5f, 0.75f);
            float[] expected = new Matrix4f().set(start).translate(0.25f, -0.5f, 0.75f).get(new float[16]);
            assertArrayEquals(expected, current(table), 2.0e-6f);

            table.loadIdentity();
            table.translate(1.0f, 2.0f, 3.0f);
            assertArrayEquals(new Matrix4f().translation(1.0f, 2.0f, 3.0f).get(new float[16]), current(table));
        }
    }

    private static RenderStateTable tableAt(float[] modelView) {
        RenderStateTable table = new RenderStateTable();
        table.setMatrixMode(0x1700);
        table.setCurrentMatrix(modelView);
        return table;
    }

    private static float[] current(RenderStateTable table) {
        float[] out = new float[RenderStateTable.MATRIX_FLOATS];
        table.currentMatrix(out);
        return out;
    }

    /** Camera and body transforms of a walking mob, as {@code RenderLivingBase} builds them. */
    private static float[][] poses() {
        Random random = new Random(7);
        float[][] poses = new float[POSES][];
        for (int i = 0; i < POSES; i++) {
            poses[i] = new Matrix4f()
                    .rotateX((float) Math.toRadians(random.nextFloat() * 40.0f - 10.0f))
                    .rotateY(random.nextFloat() * 0.6f - 0.3f)
                    .translate(random.nextFloat() * 4.0f - 2.0f, random.nextFloat() * 1.5f - 1.6f,
                            -2.0f - random.nextFloat() * 10.0f)
                    .rotateY(random.nextFloat() * 6.28f)
                    .scale(-1.0f, -1.0f, 1.0f)
                    .translate(0.0f, -1.501f, 0.0f)
                    .get(new float[16]);
        }
        return poses;
    }
}
