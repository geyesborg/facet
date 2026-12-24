package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;

import org.junit.jupiter.api.Test;

/**
 * The indexed raster records ({@link GlsmIndexedRasterState#viewportIndexed},
 * {@link GlsmIndexedRasterState#scissorIndexed},
 * {@link GlsmIndexedRasterState#depthRangeIndexed} and
 * {@link GlsmIndexedRasterState#sampleMaski}, read back per index) are keyed by the
 * caller-supplied index, which the owner accepts at any non-negative value. The records
 * are held in primitive int maps, so a write or query past the Integer cache does not box
 * the index (or, for the sample mask, the mask word either); these tests execute the real
 * owner and check the record/query semantics, the GL defaults for unset indices, and the
 * clone isolation of the array answers.
 * <p>
 * The owner is a process-wide singleton with no removal seat, so the tests only use
 * synthetic indices far past any a production caller files, and restore the sample masks
 * they touch to the all-ones default answer.
 */
class GlsmIndexedRasterPrimitiveTablesContractTest {

    private static final int INDEX = 0x7B25_0001;
    private static final int OTHER = 0x7B25_0002;
    private static final int UNSET = 0x7B25_0003;

    @Test
    void theRecordTablesAreKeyedPrimitively() throws Exception {
        for (String name : new String[] {"viewports", "scissors", "depthRanges"}) {
            Field field = GlsmIndexedRasterState.class.getDeclaredField(name);
            assertEquals(it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap.class, field.getType(),
                    name + " must not box the index on every write or query");
        }
        Field masks = GlsmIndexedRasterState.class.getDeclaredField("sampleMasks");
        assertEquals(it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap.class, masks.getType(),
                "sampleMasks must not box the index or the mask word");
    }

    @Test
    void recordAndQueryAnswerExactlyPerIndex() {
        GlsmIndexedRasterState owner = GlsmIndexedRasterState.current();
        try {
            assertNull(owner.viewport(UNSET), "an unset index has no recorded viewport");
            assertNull(owner.scissor(UNSET), "an unset index has no recorded scissor box");
            assertArrayEquals(new double[] {0.0D, 1.0D}, owner.depthRange(UNSET),
                    "an unset index answers the GL depth-range default");
            assertEquals(~0, owner.sampleMask(UNSET),
                    "an unset index answers the all-ones sample mask");

            long version = owner.version();
            owner.viewportIndexed(INDEX, 10f, 20f, 100f, 50f);
            owner.scissorIndexed(INDEX, 1, 2, 3, 4);
            owner.depthRangeIndexed(INDEX, -0.5D, 1.5D);
            owner.sampleMaski(INDEX, 0);
            owner.viewportIndexed(OTHER, 1f, 2f, 3f, 4f);
            assertTrue(owner.version() > version, "a recorded write bumps the owner version");

            int sameValue = Integer.parseInt(Integer.toString(INDEX));
            assertArrayEquals(new float[] {10f, 20f, 100f, 50f}, owner.viewport(sameValue));
            assertArrayEquals(new int[] {1, 2, 3, 4}, owner.scissor(sameValue));
            assertArrayEquals(new double[] {0.0D, 1.0D}, owner.depthRange(sameValue),
                    "the depth range is clamped into [0, 1] as recorded");
            assertEquals(0, owner.sampleMask(sameValue),
                    "a stored zero mask is a record, distinct from the unset all-ones answer");
            assertArrayEquals(new float[] {1f, 2f, 3f, 4f}, owner.viewport(OTHER),
                    "each index answers its own record");

            float[] handedOut = owner.viewport(INDEX);
            handedOut[0] = 999f;
            assertArrayEquals(new float[] {10f, 20f, 100f, 50f}, owner.viewport(INDEX),
                    "a query hands back a clone, so mutating it cannot move the record");

            owner.viewportIndexed(INDEX, 5f, 6f, 7f, 8f);
            assertArrayEquals(new float[] {5f, 6f, 7f, 8f}, owner.viewport(INDEX),
                    "re-recording an index replaces its viewport");
            owner.sampleMaski(INDEX, ~0);
            assertEquals(~0, owner.sampleMask(INDEX),
                    "a stored all-ones mask answers the same as the unset default");

            owner.viewportIndexed(-1, 9f, 9f, 9f, 9f);
            owner.sampleMaski(-1, 0);
            assertNull(owner.viewport(-1), "a negative index records nothing");
            assertEquals(~0, owner.sampleMask(-1), "a negative index answers the default mask");
        } finally {
            owner.sampleMaski(INDEX, ~0);
            owner.sampleMaski(OTHER, ~0);
        }
    }
}
