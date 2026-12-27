package org.soutalab.facet.glcompat.states;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A BooleanState's frozen identity is its cap, its ffp-only flag, the
 * enable bit and whether that bit is confirmed. copy()/set()/sameAs()
 * must carry all of it: dropping the ffp-only flag made a copy forward
 * to the backend, and comparing only the enable bit read a different
 * cap (or an unconfirmed value) as unchanged.
 */
class BooleanStateCopyIdentityContractTest {

    @Test
    void copyKeepsTheFfpOnlyFlagSoItStillDoesNotForward() {
        BooleanState ffpOnly = new BooleanState(GL11.GL_TEXTURE_2D, true);
        BooleanState copy = ffpOnly.copy();
        assertTrue(copy.ffpStateOnly);
        assertFalse(copy.forwardsToBackend());
    }

    @Test
    void copyKeepsCapEnableBitAndUnknownMark() {
        BooleanState state = new BooleanState(GL11.GL_BLEND, true);
        state.enabled = true;
        state.setUnknownState();
        BooleanState copy = state.copy();
        assertEquals(GL11.GL_BLEND, copy.glCap);
        assertTrue(copy.isEnabled());
        assertTrue(copy.stateUnknown);
        assertTrue(state.sameAs(copy));
        assertTrue(copy.sameAs(state));
    }

    @Test
    void setCarriesTheUnknownMarkWithTheEnableBit() {
        BooleanState source = new BooleanState(GL11.GL_DEPTH_TEST);
        source.enabled = true;
        source.setUnknownState();
        BooleanState dest = new BooleanState(GL11.GL_DEPTH_TEST);
        dest.set(source);
        assertTrue(dest.isEnabled());
        assertTrue(dest.stateUnknown);
    }

    @Test
    void sameAsDistinguishesCapFfpOnlyAndUnknownMark() {
        BooleanState base = new BooleanState(GL11.GL_BLEND);
        assertFalse(base.sameAs(new BooleanState(GL11.GL_DEPTH_TEST)));
        assertFalse(base.sameAs(new BooleanState(GL11.GL_BLEND, true)));
        BooleanState unknown = new BooleanState(GL11.GL_BLEND);
        unknown.setUnknownState();
        assertFalse(base.sameAs(unknown));
        assertFalse(unknown.sameAs(base));
    }

    @Test
    void sameAsStillMatchesAnIdenticalState() {
        BooleanState a = new BooleanState(GL11.GL_BLEND, true);
        BooleanState b = new BooleanState(GL11.GL_BLEND, true);
        a.enabled = true;
        b.enabled = true;
        assertTrue(a.sameAs(b));
        assertTrue(a.sameAs(a));
        assertFalse(a.sameAs(null));
        assertFalse(a.sameAs("blend"));
    }

    @Test
    void plainCopyStillForwards() {
        BooleanState plain = new BooleanState(GL11.GL_BLEND);
        assertFalse(plain.copy().ffpStateOnly);
        assertTrue(plain.copy().forwardsToBackend());
    }
}
