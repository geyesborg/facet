package org.soutalab.facet.glcompat.stacks;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.vulkan.TestInstances;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code restoreBit} replaces the stack's {@link CowDepths} object, but
 * {@code GLContextState.init()} registers that exact object in
 * {@code depthsById} and copies the bit into {@code restoreBitById}.
 * Claims go through the live {@code cowDepths()} while attribute pops go
 * through {@code depthsById}, so a late or second {@code restoreBit}
 * splits the two tables and saved state is never restored. It is a
 * construction-time, set-once call; every other route must refuse with
 * the registered object, bit, id, and claimed slots unmoved.
 */
class RestoreBitConstructionOnlyContractTest {

    @Test
    void constructionTimeRestoreBitSetsBitAndKeepsId() {
        Color4Stack color = new Color4Stack(7).restoreBit(1 << 5);
        assertEquals(7, color.stackId());
        assertEquals(1 << 5, color.restoreBit());
        assertEquals(-1, color.restoreUnit());

        IntegerStateStack integer = new IntegerStateStack(42, 9).restoreBit(1 << 6);
        assertEquals(9, integer.stackId());
        assertEquals(1 << 6, integer.restoreBit());
        assertEquals(42, integer.getValue());
    }

    @Test
    void secondRestoreBitIsRefusedAndMovesNothing() {
        Color4Stack color = new Color4Stack(7).restoreBit(1 << 5);
        CowDepths registered = color.cowDepths();
        assertThrows(IllegalStateException.class, () -> color.restoreBit(1 << 6));
        assertSame(registered, color.cowDepths());
        assertEquals(1 << 5, color.restoreBit());
        assertEquals(7, color.stackId());

        IntegerStateStack integer = new IntegerStateStack(42, 9).restoreBit(1 << 6);
        CowDepths registeredInteger = integer.cowDepths();
        assertThrows(IllegalStateException.class, () -> integer.restoreBit(0));
        assertSame(registeredInteger, integer.cowDepths());
        assertEquals(1 << 6, integer.restoreBit());
        assertEquals(9, integer.stackId());
    }

    @Test
    void restoreBitAfterRegistrationIsRefusedAndMovesNothing() throws Exception {
        GLContextState owner = TestInstances.allocate(GLContextState.class);

        Color4Stack color = new Color4Stack(7);
        CowDepths registered = color.cowDepths();
        registered.owner = owner;
        assertThrows(IllegalStateException.class, () -> color.restoreBit(1 << 5));
        assertSame(registered, color.cowDepths());
        assertSame(owner, color.cowDepths().owner);
        assertEquals(0, color.restoreBit());

        IntegerStateStack integer = new IntegerStateStack(42, 9);
        CowDepths registeredInteger = integer.cowDepths();
        registeredInteger.owner = owner;
        assertThrows(IllegalStateException.class, () -> integer.restoreBit(1 << 6));
        assertSame(registeredInteger, integer.cowDepths());
        assertSame(owner, integer.cowDepths().owner);
        assertEquals(0, integer.restoreBit());
    }

    @Test
    void restoreBitWithClaimedSlotIsRefusedAndPopStillRestores() {
        Color4Stack color = new Color4Stack(7);
        color.setRed(0.25F);
        color.push();
        CowDepths claimed = color.cowDepths();
        assertThrows(IllegalStateException.class, () -> color.restoreBit(1 << 5));
        assertSame(claimed, color.cowDepths());
        color.setRed(0.75F);
        color.pop();
        assertEquals(0.25F, color.getRed());

        IntegerStateStack integer = new IntegerStateStack(42, 9);
        integer.push();
        CowDepths claimedInteger = integer.cowDepths();
        assertThrows(IllegalStateException.class, () -> integer.restoreBit(1 << 6));
        assertSame(claimedInteger, integer.cowDepths());
        integer.setValue(100);
        integer.pop();
        assertEquals(42, integer.getValue());
    }
}
