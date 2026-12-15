package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import java.lang.reflect.Field;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.RenderStateKey;

/**
 * Boxedmap2 census seat (2026-12-15): the tracker's enable family probed by
 * stateKey()/pushExtendedState() on every direct-GL draw. The behaviour below is
 * executed against the production tracker; the field-type assertions are
 * structural by necessity, because the contract they pin is an allocation-shape
 * negative - a boxed HashSet probe allocates an Integer per lookup for the GL
 * capability constants (all outside the Integer cache), which no execution can
 * observe directly.
 */
final class DirectGlEnableSetPrimitiveContractTest {

    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_CULL_FACE = 0x0B44;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int GL_SCISSOR_TEST = 0x0C11;

    @Test
    void enableFamilyFieldsArePrimitiveCollections() throws Exception {
        assertEquals(IntOpenHashSet.class, field("enabledCaps").getType());
        assertEquals(IntOpenHashSet.class, field("indexedCapDefault").getType());
        assertEquals(Int2ObjectOpenHashMap.class, field("enabledCapsIndexed").getType());
        assertEquals(Int2ObjectOpenHashMap.class, field("disabledCapsIndexed").getType());
    }

    private static Field field(String name) throws Exception {
        Field f = DirectGlStateTracker.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    @Test
    void scalarEnableDisableDriveStateKeyAndBooleanAnswers() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        assertFalse(tracker.getBoolean(GL_BLEND));
        tracker.enable(GL_BLEND);
        tracker.enable(GL_DEPTH_TEST);
        assertTrue(tracker.getBoolean(GL_BLEND));
        RenderStateKey key = tracker.stateKey();
        assertEquals(1, key.value() & 1, "blend is bit 0 of the packed key");
        assertEquals(1, (key.value() >> 1) & 1, "depth test is bit 1 of the packed key");
        tracker.disable(GL_BLEND);
        assertFalse(tracker.getBoolean(GL_BLEND));
        assertEquals(0, tracker.stateKey().value() & 1);
    }

    @Test
    void indexedEnableSemanticsSurviveThePrimitiveSwap() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        // No broadcast yet: an indexed exception alone answers for its index only.
        tracker.enablei(GL_SCISSOR_TEST, 3);
        assertTrue(tracker.isEnabledIndexed(GL_SCISSOR_TEST, 3));
        assertFalse(tracker.isEnabledIndexed(GL_SCISSOR_TEST, 1));
        assertFalse(tracker.isEnabledIndexed(GL_SCISSOR_TEST, 0));
        // A scalar enable broadcasts the default and lands the index-0 seat.
        tracker.enable(GL_CULL_FACE);
        assertTrue(tracker.isEnabledIndexed(GL_CULL_FACE, 5));
        assertTrue(tracker.isEnabledIndexed(GL_CULL_FACE, 0));
        // An indexed disable is an exception above the broadcast default.
        tracker.disablei(GL_CULL_FACE, 5);
        assertFalse(tracker.isEnabledIndexed(GL_CULL_FACE, 5));
        assertTrue(tracker.isEnabledIndexed(GL_CULL_FACE, 4));
        // Index 0 follows the scalar seat both ways.
        tracker.disablei(GL_CULL_FACE, 0);
        assertFalse(tracker.isEnabledIndexed(GL_CULL_FACE, 0));
        assertFalse(tracker.getBoolean(GL_CULL_FACE));
        tracker.enablei(GL_CULL_FACE, 0);
        assertTrue(tracker.getBoolean(GL_CULL_FACE));
        // A scalar disable clears the broadcast and the recorded exceptions.
        tracker.disable(GL_CULL_FACE);
        assertFalse(tracker.isEnabledIndexed(GL_CULL_FACE, 4));
        assertFalse(tracker.isEnabledIndexed(GL_CULL_FACE, 5));
    }
}
