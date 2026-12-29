package org.soutalab.facet.glcompat.stacks;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.gtnh.client.renderer.stacks.IStateStack;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLStateManager;

public interface CowStateStack<T> extends IStateStack<T> {
    CowDepths cowDepths();

    void captureSlot(int slot);

    void restoreSlot(int slot);

    boolean slotChanged(int slot);

    default int stackId() {
        return cowDepths().id;
    }

    /**
     * Construction-time, set-once id assignment for stacks built without
     * an id (the boolean stacks {@code GLContextState.track} and
     * {@code TextureUnitArray.track} register). {@code init()} keys
     * {@code stackById}/{@code depthsById}/{@code restoreBitById} by this
     * id and attribute pops resolve modified ids through those tables,
     * while {@code beforeModify} registers modifications under the live
     * {@code stackId()}. Reassigning after registration, after a slot is
     * claimed, or over a constructor-assigned id would split the tables:
     * modifications would be recorded under an id whose table entry is a
     * different stack (or none), and the saved slot would never restore.
     * A negative id is the allocator's no-context sentinel, not an id;
     * storing it would only surface later as an unnamed array-index
     * error at registration. Refuse all of these before anything moves.
     */
    default void setStackId(int id) {
        final CowDepths depths = cowDepths();
        if (id < 0) {
            throw new IllegalArgumentException("stack id must not be negative: " + id);
        }
        if (depths.id != -1) {
            throw new IllegalStateException("stack id already assigned: " + depths.id);
        }
        if (depths.owner != null) {
            throw new IllegalStateException("stack id assigned after registration");
        }
        if (!depths.isEmpty()) {
            throw new IllegalStateException("stack id assigned after a slot was claimed");
        }
        depths.id = id;
    }

    default int restoreBit() {
        return cowDepths().restoreBit;
    }

    default int restoreUnit() {
        return cowDepths().restoreUnit;
    }

    default boolean topSlotChanged() {
        return false;
    }

    @Override
    default int pushDepth() {
        return GLStateManager.getAttribDepth();
    }

    @Override
    default void beforeModify() {
        final CowDepths depths = cowDepths();
        final GLContextState glCtx = GLStateManager.ctx();
        final int depth = glCtx.attribDepth;
        if (depth == 0 || depths.claimedAt(depth) || !glCtx.savesState(stackId())) return;
        captureSlot(depths.claim(depth));
        GLStateManager.registerModifiedState(stackId());
    }

    @Override
    default boolean isEmpty() {
        return cowDepths().isEmpty();
    }

    default void drain() {
        int slot;
        while ((slot = cowDepths().pop()) >= 0) restoreSlot(slot);
    }

    @SuppressWarnings("unchecked")
    @Override
    default T push() {
        captureSlot(cowDepths().claimUnconditional());
        return (T) this;
    }

    @SuppressWarnings("unchecked")
    @Override
    default T pop() {
        final int slot = cowDepths().pop();
        if (slot < 0) {
            throw new IllegalStateException("Stack underflow");
        }
        restoreSlot(slot);
        return (T) this;
    }
}
