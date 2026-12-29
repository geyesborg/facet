package org.soutalab.facet.glcompat.stacks;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.states.Color4;

public final class Color4Stack extends Color4 implements CowStateStack<Color4Stack> {
    protected final Color4[] stack;
    private CowDepths cow = new CowDepths();
    private boolean restoreBitAssigned;

    public Color4Stack(int id) {
        cow.id = id;
        stack = new Color4[GLStateManager.STATE_SLOTS];
        for (int i = 0; i < GLStateManager.STATE_SLOTS; i++) {
            stack[i] = new Color4();
        }
    }

    public Color4Stack(int id, Color4 color4) {
        this(id);
        set(color4);
    }

    public Color4Stack restoreBit(int bit) {
        // Construction-time only: this replaces the CowDepths object, but
        // GLContextState.init() registers that exact object in depthsById
        // (and copies restoreBit into restoreBitById). Replacing it after
        // registration, after a slot is claimed, or a second time would
        // split claims (live cowDepths()) from pops (depthsById) and lose
        // the owner, so saved state would never be restored. Refuse
        // instead of silently desyncing the tables.
        if (restoreBitAssigned || cow.owner != null || !cow.isEmpty()) {
            throw new IllegalStateException(
                    "restoreBit is construction-time only and must be set once before registration");
        }
        final int id = cow.id;
        cow = new CowDepths(bit);
        cow.id = id;
        restoreBitAssigned = true;
        return this;
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public boolean slotChanged(int slot) {
        return !sameAs(stack[slot]);
    }

    @Override
    public void captureSlot(int slot) {
        stack[slot].set(this);
    }

    @Override
    public void restoreSlot(int slot) {
        set(stack[slot]);
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && !sameAs(stack[cow.top()]);
    }

    @Override
    public int stackId() {
        return cow.id;
    }
}
