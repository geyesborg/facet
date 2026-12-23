/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core.shader;

/**
 * The depth comparison a program's draws are tested with, carried on the program
 * specs so a pipeline is built with the comparison the draw's own semantics
 * require instead of a factory-wide constant. The value mirrors the GL depth
 * function one to one ({@code GL_NEVER} .. {@code GL_ALWAYS}); the Vulkan
 * mapping lives in the pipeline factory beside the blend factor mapping.
 *
 * <p>{@link #LESS} is the comparison every program carried before the value
 * became spec-carried - the GL default and the pack pipeline factory's former
 * hardcoded constant - so it is the default everywhere a spec does not resolve
 * another value. The built-in exceptions are the armor glint, whose vanilla
 * renderer tests {@link #EQUAL} against the armor's own depth
 * ({@code LayerArmorBase.renderGlint} calls {@code depthFunc(514)}), and the
 * eyes layers, drawn at the body's own depth under {@link #LESS_OR_EQUAL}.
 */
public enum DepthCompareOp {
    NEVER,
    LESS,
    EQUAL,
    LESS_OR_EQUAL,
    GREATER,
    NOT_EQUAL,
    GREATER_OR_EQUAL,
    ALWAYS;

    /** The comparison assumed wherever a spec does not carry another value. */
    public static final DepthCompareOp DEFAULT = LESS;
}
