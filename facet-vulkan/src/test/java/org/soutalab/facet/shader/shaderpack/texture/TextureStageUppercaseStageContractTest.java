package org.soutalab.facet.shader.shaderpack.texture;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A {@code texture.<stage>.<name>} stage in shaders.properties written
 * in any case ({@code texture.COMPOSITE.<name>}) is that stage, not an
 * unknown stage that drops the custom texture.
 */
class TextureStageUppercaseStageContractTest {

    @Test
    void uppercaseNamesMeanTheStage() {
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL),
                TextureStage.parse("COMPOSITE"));
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL),
                TextureStage.parse("Composite"));
        assertEquals(Optional.of(TextureStage.GBUFFERS_AND_SHADOW),
                TextureStage.parse("GBUFFERS"));
        assertEquals(Optional.of(TextureStage.SHADOWCOMP),
                TextureStage.parse("ShadowComp"));
    }

    @Test
    void paddedNamesMeanTheStage() {
        assertEquals(Optional.of(TextureStage.DEFERRED),
                TextureStage.parse(" deferred "));
    }

    @Test
    void lowercaseAndGarbageAreUnchanged() {
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL),
                TextureStage.parse("composite"));
        assertEquals(Optional.of(TextureStage.SETUP),
                TextureStage.parse("setup"));
        assertEquals(Optional.empty(), TextureStage.parse("compositer"));
        assertEquals(Optional.empty(), TextureStage.parse(""));
        assertEquals(Optional.empty(), TextureStage.parse(null));
    }
}
