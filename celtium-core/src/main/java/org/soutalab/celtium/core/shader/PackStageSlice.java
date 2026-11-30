package org.soutalab.celtium.core.shader;

/**
 * The stage view of one frame's pack uniform block (diagnosis T0-4b): the fixed-function
 * matrix aliases a pack program reads through the transformer's expansions
 * ({@code iris_ModelViewMatrix} / {@code iris_ProjectionMatrix} / {@code iris_NormalMatrix} /
 * {@code cameraUp} - the lowered forms of {@code gl_ModelViewMatrix}, {@code ftransform()}
 * and friends) are stage-relative, exactly as the host GL state they lower from is: a shadow
 * program's model view is the shadow camera's, a fullscreen program's is the identity /
 * {@code ortho(0,1,0,1)} pair the host draws its quad under, and a gbuffer program's is the
 * world camera's. The explicitly named uniforms ({@code gbufferModelView},
 * {@code shadowProjection}, ...) keep their global meaning in every slice; only the aliases
 * change. The executor therefore writes the block once per slice per frame and binds each
 * stage the slice written for it.
 */
public enum PackStageSlice {
    /** The world pass: terrain, entities and every other gbuffer program. */
    GBUFFER,
    /** The shadow pass: terrain casters and the shadow programs. */
    SHADOW,
    /** The fullscreen passes: prepare / deferred / composite / final and their computes. */
    FULLSCREEN
}
