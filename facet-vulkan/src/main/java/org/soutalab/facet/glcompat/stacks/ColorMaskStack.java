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
import org.soutalab.facet.glcompat.states.ColorMask;

public final class ColorMaskStack extends ColorMask implements CowStateStack<ColorMaskStack> {
    protected final ColorMask[] stack;
    private final CowDepths cow = new CowDepths(StateSet.R_COLOR_MASK);

     private VanillaStateLayer<ColorMask> vanillaLayer;
    private boolean maskUnknown;

    public ColorMaskStack(int id) {
        cow.id = id;
        stack = new ColorMask[GLStateManager.STATE_SLOTS];
        for (int i = 0; i < GLStateManager.STATE_SLOTS; i++) {
            stack[i] = new ColorMask();
        }
    }

    @Override
    public CowDepths cowDepths() {
        return cow;
    }

    @Override
    public boolean slotChanged(int slot) {
        return VanillaStateLayer.isHeld(vanillaLayer) || !sameAs(stack[slot]);
    }

    @Override
    public void captureSlot(int slot) {
        VanillaStateLayer.capture(vanillaLayer, stack[slot].set(this));
    }

    @Override
    public void restoreSlot(int slot) {
        final ColorMask saved = stack[slot];
        if (!VanillaStateLayer.restore(vanillaLayer, saved)) {
            set(saved);
        }
    }

    /** Marks the cached mask stale after an indexed write beyond buffer 0, so the next
     * unindexed glColorMask reaches the executor and broadcasts over every draw buffer. */
    public void setMaskUnknownState() {
        maskUnknown = true;
    }

    public void clearMaskUnknownState() {
        maskUnknown = false;
    }

    public boolean isMaskUnknown() {
        return maskUnknown;
    }

    public ColorMask readEffective(ColorMask out) {
        out.set(this);
        VanillaStateLayer.capture(vanillaLayer, out);
        return out;
    }

    @Override
    public boolean topSlotChanged() {
        return !cow.isEmpty() && !sameAs(stack[cow.top()]);
    }

    @Override
    public int stackId() {
        return cow.id;
    }

    // -- explicit accessors (delomboked during the S4 native conversion) --
    public void setVanillaLayer(VanillaStateLayer<ColorMask> vanillaLayer) { this.vanillaLayer = vanillaLayer; }
}
