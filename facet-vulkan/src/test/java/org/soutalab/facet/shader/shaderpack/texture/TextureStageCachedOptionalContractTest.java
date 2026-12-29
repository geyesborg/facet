package org.soutalab.facet.shader.shaderpack.texture;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Every spelling of a stage returns that stage's one cached
 * Optional instead of allocating a fresh Optional.of(...) per
 * texture directive at pack load; unknown spellings still miss.
 */
class TextureStageCachedOptionalContractTest {

    @Test
    void everySpellingSharesTheStageOptional() {
        assertSame(TextureStage.parse("setup"), TextureStage.parse("SETUP"));
        assertSame(TextureStage.parse("setup"), TextureStage.parse(" SeTuP "));
        assertSame(TextureStage.parse("begin"), TextureStage.parse("BEGIN"));
        assertSame(TextureStage.parse("shadowcomp"),
                TextureStage.parse("ShadowComp"));
        assertSame(TextureStage.parse("prepare"), TextureStage.parse("PREPARE"));
        assertSame(TextureStage.parse("gbuffers"),
                TextureStage.parse(" Gbuffers "));
        assertSame(TextureStage.parse("deferred"), TextureStage.parse("DEFERRED"));
        assertSame(TextureStage.parse("composite"),
                TextureStage.parse(" Composite "));
    }

    @Test
    void stagesKeepDistinctOptionalsAndValues() {
        assertNotSame(TextureStage.parse("setup"), TextureStage.parse("begin"));
        assertEquals(Optional.of(TextureStage.SETUP), TextureStage.parse("setup"));
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL),
                TextureStage.parse("composite"));
        assertEquals(Optional.empty(), TextureStage.parse("final"));
        assertEquals(Optional.empty(), TextureStage.parse(""));
        assertEquals(Optional.empty(), TextureStage.parse(null));
    }
}
