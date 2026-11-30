package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockDesc;

/**
 * The block descriptor plan's contract: a program without blocks keeps the shared
 * layout (empty signature), a servable table yields its bindings sorted with a stable
 * signature, and the shapes the two-set converter layout cannot serve - a block seated
 * outside set 0, a duplicate binding, a table past the cap - are unsupported with the
 * reason named, never silently trimmed. Which seat a block carries is the translator's
 * own assignment, so the plan judges only the table's shape, never a seat's value.
 */
class DirectGlBlockPlanTest {

    private static BlockDesc uniform(String name, int binding) {
        return new BlockDesc(name, false, 0, binding);
    }

    private static BlockDesc storage(String name, int binding) {
        return new BlockDesc(name, true, 0, binding);
    }

    @Test
    void noBlocksKeepTheSharedLayout() {
        DirectGlBlockPlan.Plan empty = DirectGlBlockPlan.plan(new BlockDesc[0]);
        assertTrue(empty.supported());
        assertFalse(empty.hasBlocks());
        assertEquals("", empty.signature());
        assertEquals(empty, DirectGlBlockPlan.plan(null), "a null table is the same no-block plan");
    }

    @Test
    void bindingsAreSortedAndSignedByShape() {
        DirectGlBlockPlan.Plan plan = DirectGlBlockPlan.plan(new BlockDesc[] {
                uniform("lightBuffer1", 2), storage("weights", 5), uniform("lightBuffer0", 1)});
        assertTrue(plan.supported());
        assertTrue(plan.hasBlocks());
        assertEquals("1U,2U,5S", plan.signature());
        assertEquals(1, plan.bindings().get(0).binding());
        assertFalse(plan.bindings().get(0).storage());
        assertEquals(5, plan.bindings().get(2).binding());
        assertTrue(plan.bindings().get(2).storage());
        DirectGlBlockPlan.Plan sameShape = DirectGlBlockPlan.plan(new BlockDesc[] {
                uniform("other0", 1), uniform("other1", 2), storage("other2", 5)});
        assertEquals(plan.signature(), sameShape.signature(),
                "the signature is the layout shape, not the block names: equal shapes share one layout");
    }

    @Test
    void aBlockOutsideSetZeroIsUnsupported() {
        DirectGlBlockPlan.Plan plan = DirectGlBlockPlan.plan(new BlockDesc[] {
                new BlockDesc("far", false, 2, 0)});
        assertFalse(plan.supported());
        assertTrue(plan.unsupportedReason().contains("far"),
                "the reason names the block: " + plan.unsupportedReason());
    }

    @Test
    void aTableCarryingBindingZeroIsPlannedByShape() {
        DirectGlBlockPlan.Plan plan = DirectGlBlockPlan.plan(new BlockDesc[] {
                uniform("first", 0), storage("second", 2)});
        assertTrue(plan.supported(),
                "no seat value is refused: the translator owns seat assignment and the plan "
                        + "checks only set, duplicates and the cap");
        assertEquals("0U,2S", plan.signature());
    }

    @Test
    void duplicateBindingsAreUnsupported() {
        DirectGlBlockPlan.Plan plan = DirectGlBlockPlan.plan(new BlockDesc[] {
                uniform("a", 3), storage("b", 3)});
        assertFalse(plan.supported());
        assertTrue(plan.unsupportedReason().contains("duplicates binding 3"),
                "the reason names the collision: " + plan.unsupportedReason());
    }

    @Test
    void aTablePastTheCapIsUnsupported() {
        BlockDesc[] blocks = new BlockDesc[DirectGlBlockPlan.MAX_BLOCKS + 1];
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = uniform("b" + i, i + 1);
        }
        assertFalse(DirectGlBlockPlan.plan(blocks).supported());
    }
}
