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
import org.soutalab.facet.glcompat.states.IntegerState;

public final class IntegerStateStack extends IntegerState implements CowStateStack<IntegerStateStack> {
    protected final IntegerState[] stack;
    private CowDepths cow = new CowDepths();
    private boolean restoreBitAssigned;

    public IntegerStateStack(int value, int id) {
        cow.id = id;
        setValue(value);
        stack = new IntegerState[GLStateManager.STATE_SLOTS];
        for (int i = 0; i < GLStateManager.STATE_SLOTS; i++) {
            stack[i] = new IntegerState();
            stack[i].setValue(value);
        }
    }

    public IntegerStateStack restoreBit(int bit) {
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

    public IntegerStateStack push(int value) {
        push().setValue(value);
        return this;
    }

    @Override
    public int stackId() {
        return cow.id;
    }
}
