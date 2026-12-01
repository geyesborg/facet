/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

/**
 * The entity-id bracket stack behind the Lane 2 capture's {@code mc_Entity}
 * supply (hunt L-E D-5): the forge side pushes the resolved id of the entity
 * or block entity whose render call is running and pops it when the call
 * returns, and the capture reads the innermost open bracket. Brackets nest -
 * a TESR inside the entity pass, a layer inside its entity - so this is a
 * stack, not a slot. An empty stack reads -1, the vertex repack's "no entity"
 * value, which the ENTITY_INFO seat maps to the Iris none slot; an unbalanced
 * pop leaves that empty reading rather than failing, because a capture-side
 * bookkeeping slip must degrade to "no id", never to a broken frame.
 */
final class EntityIdStack {

    private int[] ids = new int[8];

    private int depth;

    /** Opens a bracket: draws captured until the matching pop carry {@code entityId}. */
    void push(int entityId) {
        if (this.depth == this.ids.length) {
            int[] grown = new int[this.ids.length * 2];
            System.arraycopy(this.ids, 0, grown, 0, this.ids.length);
            this.ids = grown;
        }
        this.ids[this.depth++] = entityId;
    }

    /** Closes the innermost bracket; popping an empty stack is a no-op. */
    void pop() {
        if (this.depth > 0) {
            this.depth--;
        }
    }

    /** The innermost open bracket's id, or -1 (none) when no bracket is open. */
    int current() {
        return this.depth > 0 ? this.ids[this.depth - 1] : -1;
    }

    /** How many brackets are open (the census/testing read). */
    int depth() {
        return this.depth;
    }
}
