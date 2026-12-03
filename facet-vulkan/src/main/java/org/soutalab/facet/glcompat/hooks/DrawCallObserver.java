package org.soutalab.facet.glcompat.hooks;

/** Callback for inspecting the vertex format selected for a draw. */
@FunctionalInterface
public interface DrawCallObserver {
    /** Receives the enabled vertex input bits before the draw is issued. */
    void beforeDraw(int vertexFlags);
}
