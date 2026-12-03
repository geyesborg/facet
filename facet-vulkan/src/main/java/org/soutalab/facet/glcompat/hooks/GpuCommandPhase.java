package org.soutalab.facet.glcompat.hooks;

/** Position of an event relative to the submission it describes. */
public enum GpuCommandPhase {
    /** Standalone event emitted before submission. */
    ISSUED,
    /** Entry side of a paired submission event. */
    BEGIN,
    /** Return side of a paired submission event. */
    END
}
