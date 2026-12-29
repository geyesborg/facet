package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A string answer the US_ASCII intern encoding cannot hand back as written
 * is refused by name at intern time: a non-ASCII character used to be
 * silently rewritten to '?' in the shared buffer, so the game read a
 * different vendor/renderer/extensions string than the one produced, with
 * nothing recording the loss. The getString/getStringi dispatch answers
 * only ASCII constants ("" for an unknown pname), so a non-ASCII answer is
 * never a legal one. The refusal leaves the previous answer and the buffer
 * capacity untouched, like the null and embedded-NUL refusals.
 */
class GlsmStringStateNonAsciiContractTest {

    @Test
    void aNonAsciiAnswerIsRefusedByNameAndLeavesThePreviousAnswerIntact() {
        GlsmStringState state = GlsmStringState.current();
        long address = state.intern("Facet");
        int capacity = state.capacity();
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> state.intern("Facet\u2122 Vulkan"));
        assertTrue(refused.getMessage().contains("non-ASCII"), refused.getMessage());
        assertEquals("Facet", MemoryUtil.memUTF8(address));
        assertEquals(capacity, state.capacity());
    }

    @Test
    void aNonAsciiAnswerAtTheStartAndASurrogatePairAreRefusedToo() {
        GlsmStringState state = GlsmStringState.current();
        long address = state.intern("Facet");
        assertThrows(IllegalArgumentException.class, () -> state.intern("\u00e9"));
        assertThrows(IllegalArgumentException.class,
                () -> state.intern("Facet \uD83D\uDE00"));
        assertEquals("Facet", MemoryUtil.memUTF8(address));
    }

    @Test
    void theAsciiBoundaryAnswersStillIntern() {
        GlsmStringState state = GlsmStringState.current();
        // '~' (0x7E) and DEL (0x7F) are the top of ASCII: the encoding hands
        // both back byte for byte, so neither is refused.
        assertEquals("Facet ~", MemoryUtil.memUTF8(state.intern("Facet ~")));
        long address = state.intern("Facet\u007F");
        assertEquals("Facet\u007F", MemoryUtil.memUTF8(address));
        assertEquals("", MemoryUtil.memUTF8(state.intern("")));
    }
}
