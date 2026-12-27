package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A string answer that cannot be handed back as written is refused by name
 * at intern time: a null answer used to concatenate into the literal text
 * "null" the game then read as its vendor/version/extensions string, and an
 * embedded NUL silently truncated the answer at the guest's read. The
 * getString/getStringi dispatch always answers a real string ("" for an
 * unknown pname), so neither shape is a legal answer.
 */
class GlsmStringStateInternGuardContractTest {

    @Test
    void aNullAnswerIsRefusedByNameAndLeavesThePreviousAnswerIntact() {
        GlsmStringState state = GlsmStringState.current();
        long address = state.intern("Facet");
        NullPointerException refused =
                assertThrows(NullPointerException.class, () -> state.intern(null));
        assertTrue(refused.getMessage().contains("not null"), refused.getMessage());
        assertEquals("Facet", MemoryUtil.memUTF8(address));
    }

    @Test
    void anAnswerWithAnEmbeddedNulIsRefusedByName() {
        GlsmStringState state = GlsmStringState.current();
        long address = state.intern("Facet");
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> state.intern("Facet\0Vulkan"));
        assertTrue(refused.getMessage().contains("NUL"), refused.getMessage());
        assertEquals("Facet", MemoryUtil.memUTF8(address));
    }

    @Test
    void ordinaryAndEmptyAnswersStillIntern() {
        GlsmStringState state = GlsmStringState.current();
        assertEquals("Facet Vulkan", MemoryUtil.memUTF8(state.intern("Facet Vulkan")));
        assertEquals("", MemoryUtil.memUTF8(state.intern("")));
    }
}
