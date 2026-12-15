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
import org.soutalab.facet.glcompat.StateSet;
import org.soutalab.facet.glcompat.hooks.VanillaStateLayer;
import org.soutalab.facet.glcompat.states.BlendState;

public final class BlendStateStack extends BlendState implements CowStateStack<BlendStateStack> {
    protected final BlendState[] stack;
    private final CowDepths cow = new CowDepths(StateSet.R_BLEND);
    /** Attrib depth at which the cached blend factors went stale, or -1 while they hold for every buffer. */
    private int funcUnknownDepth = -1;
    /** Attrib depth at which the cached equations went stale, or -1 while they hold for every buffer. */
    private int equationUnknownDepth = -1;

     private VanillaStateLayer<BlendState> vanillaLayer;

    public BlendStateStack(int id) {
        cow.id = id;
        stack = new BlendState[GLStateManager.STATE_SLOTS];
        for (int i = 0; i < GLStateManager.STATE_SLOTS; i++) {
            stack[i] = new BlendState();
        }
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public boolean slotChanged(int slot) {
        return isFuncUnknown() || VanillaStateLayer.isHeld(vanillaLayer) || !sameAs(stack[slot]);
    }

    @Override
    public void captureSlot(int slot) {
        VanillaStateLayer.capture(vanillaLayer, stack[slot].set(this));
    }

    @Override
    public void restoreSlot(int slot) {
        final BlendState saved = stack[slot];
        if (VanillaStateLayer.restore(vanillaLayer, saved)) {
            setExceptFunc(saved);
        } else {
            set(saved);
        }
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && !sameAs(stack[cow.top()]);
    }

    /** Marks the cached blend factors stale after an indexed write the cache does not hold,
     * so the next unindexed glBlendFunc(Separate) reaches the executor and broadcasts.
     * {@code attribDepth} is the attrib depth of the write; an already-stale cache keeps the
     * outer depth it went stale at. */
    public void setFuncUnknownState(int attribDepth) {
        if (funcUnknownDepth < 0) funcUnknownDepth = attribDepth;
    }

    public void clearFuncUnknownState() {
        funcUnknownDepth = -1;
    }

    public boolean isFuncUnknown() {
        return funcUnknownDepth >= 0;
    }

    /** Whether the blend factors went stale inside a level deeper than {@code attribDepth}: a pop
     * back to it must broadcast the restored factors, since GL's pop resets every buffer to
     * the push-time value and the cache was uniform at that push. */
    public boolean isFuncUnknownAbove(int attribDepth) {
        return funcUnknownDepth > attribDepth;
    }

    /** After a pop to {@code attribDepth}: a staleness that survived it now belongs to that level. */
    public void clampFuncUnknownDepth(int attribDepth) {
        if (funcUnknownDepth > attribDepth) funcUnknownDepth = attribDepth;
    }

    /** Marks the cached equations stale after an indexed write the cache does not hold,
     * so the next unindexed glBlendEquation(Separate) reaches the executor and broadcasts.
     * {@code attribDepth} is the attrib depth of the write; an already-stale cache keeps the
     * outer depth it went stale at. */
    public void setEquationUnknownState(int attribDepth) {
        if (equationUnknownDepth < 0) equationUnknownDepth = attribDepth;
    }

    public void clearEquationUnknownState() {
        equationUnknownDepth = -1;
    }

    public boolean isEquationUnknown() {
        return equationUnknownDepth >= 0;
    }

    /** Whether the equations went stale inside a level deeper than {@code attribDepth}: a pop
     * back to it must broadcast the restored equations, since GL's pop resets every buffer to
     * the push-time value and the cache was uniform at that push. */
    public boolean isEquationUnknownAbove(int attribDepth) {
        return equationUnknownDepth > attribDepth;
    }

    /** After a pop to {@code attribDepth}: a staleness that survived it now belongs to that level. */
    public void clampEquationUnknownDepth(int attribDepth) {
        if (equationUnknownDepth > attribDepth) equationUnknownDepth = attribDepth;
    }

    public BlendState readEffective(BlendState out) {
        out.set(this);
        VanillaStateLayer.capture(vanillaLayer, out);
        return out;
    }

    public boolean isEnabled() {
        return GLStateManager.getBlendMode().isEnabled();
    }

    @Override
    public int stackId() {
        return cow.id;
    }

    // -- explicit accessors (delomboked during the S4 native conversion) --
    public void setVanillaLayer(VanillaStateLayer<BlendState> vanillaLayer) { this.vanillaLayer = vanillaLayer; }
}
