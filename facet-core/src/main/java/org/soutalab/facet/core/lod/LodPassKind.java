package org.soutalab.facet.core.lod;

/**
 * The two draw passes Lane 4 emits (DESIGN-LANE4 §3.1, §3.3):
 * opaque distant terrain (including leaves as solid) and translucent distant water/ice.
 */
public enum LodPassKind {
    OPAQUE,
    TRANSLUCENT
}
