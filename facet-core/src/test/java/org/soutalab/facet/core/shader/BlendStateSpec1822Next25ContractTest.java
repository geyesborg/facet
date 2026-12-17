package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * #1822 next25: the {@link BlendStateSpec#covering(int)} widening contract.
 *
 * <p>The per-frame target optimizers in PackFrameExecutor call
 * {@code covering(scopeColourCount)} for every fullscreen and final pass.
 * When a program's declared spec is narrower than the scope, the old
 * implementation rebuilt the widened spec on every call (an ArrayList copy,
 * the record constructor's {@code List.copyOf}, and a new record). The
 * widened value is a pure function of the (immutable) source spec and the
 * count, so the production path now shares the last widening through a
 * single-entry memo. These tests execute the production method and pin:
 * widened content and order, padding semantics, same-instance return on a
 * repeated widening (the no-reallocation check), correct results after the
 * memo is evicted by another spec, immutability, and the unchanged
 * already-wide and negative-count behaviour.
 */
class BlendStateSpec1822Next25ContractTest {

    @Test
    void wideningKeepsDeclaredEntriesAndPadsWithNoWrite() {
        BlendStateSpec declared = new BlendStateSpec(List.of(
                AttachmentBlendSpec.opaque(), AttachmentBlendSpec.alphaBlend()));
        BlendStateSpec widened = declared.covering(4);
        assertEquals(4, widened.attachmentCount());
        assertEquals(AttachmentBlendSpec.opaque(), widened.forAttachment(0));
        assertEquals(AttachmentBlendSpec.alphaBlend(), widened.forAttachment(1));
        assertEquals(AttachmentBlendSpec.noWrite(), widened.forAttachment(2));
        assertEquals(AttachmentBlendSpec.noWrite(), widened.forAttachment(3));
        assertEquals(2, declared.attachmentCount(), "the source spec is not mutated");
    }

    @Test
    void repeatedWideningReturnsTheSameInstance() {
        BlendStateSpec declared = BlendStateSpec.opaque(1);
        BlendStateSpec first = declared.covering(3);
        assertSame(first, declared.covering(3),
                "a repeated widening of the same spec to the same count is shared, not rebuilt");
        assertSame(first, declared.covering(3));
    }

    @Test
    void wideningToAnotherCountIsCorrectAndDistinct() {
        BlendStateSpec declared = BlendStateSpec.opaque(1);
        BlendStateSpec three = declared.covering(3);
        BlendStateSpec five = declared.covering(5);
        assertNotSame(three, five);
        assertEquals(3, three.attachmentCount());
        assertEquals(5, five.attachmentCount());
        assertEquals(AttachmentBlendSpec.opaque(), five.forAttachment(0));
        assertEquals(AttachmentBlendSpec.noWrite(), five.forAttachment(4));
    }

    @Test
    void memoEvictionByAnotherSpecKeepsResultsCorrect() {
        BlendStateSpec a = BlendStateSpec.opaque(1);
        BlendStateSpec b = new BlendStateSpec(List.of(AttachmentBlendSpec.alphaBlend()));
        BlendStateSpec aFirst = a.covering(2);
        BlendStateSpec bWidened = b.covering(2);
        assertEquals(AttachmentBlendSpec.alphaBlend(), bWidened.forAttachment(0));
        assertEquals(AttachmentBlendSpec.noWrite(), bWidened.forAttachment(1));
        BlendStateSpec aAgain = a.covering(2);
        assertEquals(aFirst, aAgain, "an evicted memo recomputes an equal spec");
        assertEquals(AttachmentBlendSpec.opaque(), aAgain.forAttachment(0));
        assertSame(aAgain, a.covering(2), "the recomputed widening is memoized again");
    }

    @Test
    void widenedListIsImmutableAndSurvivesFailedMutation() {
        BlendStateSpec widened = BlendStateSpec.opaque(1).covering(3);
        assertThrows(UnsupportedOperationException.class,
                () -> widened.attachments().add(AttachmentBlendSpec.noWrite()));
        assertThrows(UnsupportedOperationException.class,
                () -> widened.attachments().remove(0));
        assertEquals(3, widened.attachmentCount());
        assertEquals(AttachmentBlendSpec.opaque(), widened.forAttachment(0));
    }

    @Test
    void alreadyWideAndNegativeCountsAreUnchanged() {
        BlendStateSpec declared = BlendStateSpec.opaque(2);
        assertSame(declared, declared.covering(2));
        assertSame(declared, declared.covering(1));
        assertSame(declared, declared.covering(0));
        assertThrows(IllegalArgumentException.class, () -> declared.covering(-1));
    }

    @Test
    void widenedSpecEqualsAFreshlyBuiltSpec() {
        BlendStateSpec declared = BlendStateSpec.opaque(1);
        BlendStateSpec expected = new BlendStateSpec(List.of(
                AttachmentBlendSpec.opaque(),
                AttachmentBlendSpec.noWrite(),
                AttachmentBlendSpec.noWrite()));
        assertEquals(expected, declared.covering(3));
        assertEquals(expected.hashCode(), declared.covering(3).hashCode());
    }
}
