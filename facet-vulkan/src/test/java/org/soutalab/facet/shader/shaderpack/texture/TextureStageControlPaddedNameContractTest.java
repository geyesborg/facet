package org.soutalab.facet.shader.shaderpack.texture;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Properties whitespace is ASCII: a control-padded
 * {@code texture.<stage>.<name>} stage misses like an em-space pad
 * already does, instead of landing as the canonical stage because
 * {@code String.trim} removed the pad.
 */
class TextureStageControlPaddedNameContractTest {

    @Test
    void controlPaddedNamesMiss() {
        assertEquals(Optional.empty(), TextureStage.parse("\u001ccomposite"));
        assertEquals(Optional.empty(), TextureStage.parse("composite\u001d"));
        assertEquals(Optional.empty(), TextureStage.parse("\u0001deferred"));
        assertEquals(Optional.empty(), TextureStage.parse("\u007fsetup"));
    }

    @Test
    void unicodePaddedNamesStillMiss() {
        assertEquals(Optional.empty(), TextureStage.parse("\u2003composite"));
        assertEquals(Optional.empty(), TextureStage.parse("composite\u2003"));
    }

    @Test
    void canonicalAnyCaseAndAsciiPaddedAreUnchanged() {
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL),
                TextureStage.parse("composite"));
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL),
                TextureStage.parse("COMPOSITE"));
        assertEquals(Optional.of(TextureStage.DEFERRED),
                TextureStage.parse(" deferred "));
        assertEquals(Optional.of(TextureStage.SETUP),
                TextureStage.parse("\tsetup\n"));
        assertEquals(Optional.empty(), TextureStage.parse("compositer"));
        assertEquals(Optional.empty(), TextureStage.parse(""));
        assertEquals(Optional.empty(), TextureStage.parse(null));
    }
}
