package org.soutalab.facet.shader.shaderpack.texture;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Exact canonical stage spellings, lower or upper as packs write them
 * ({@code texture.COMPOSITE.<name>}), resolve to that stage; every
 * other spelling keeps the trimmed, case-folded result.
 */
class TextureStageExactSpellingContractTest {

    @Test
    void exactLowercaseNamesMeanTheStage() {
        assertEquals(Optional.of(TextureStage.SETUP), TextureStage.parse("setup"));
        assertEquals(Optional.of(TextureStage.BEGIN), TextureStage.parse("begin"));
        assertEquals(Optional.of(TextureStage.SHADOWCOMP), TextureStage.parse("shadowcomp"));
        assertEquals(Optional.of(TextureStage.PREPARE), TextureStage.parse("prepare"));
        assertEquals(Optional.of(TextureStage.GBUFFERS_AND_SHADOW), TextureStage.parse("gbuffers"));
        assertEquals(Optional.of(TextureStage.DEFERRED), TextureStage.parse("deferred"));
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL), TextureStage.parse("composite"));
    }

    @Test
    void exactUppercaseNamesMeanTheStage() {
        assertEquals(Optional.of(TextureStage.SETUP), TextureStage.parse("SETUP"));
        assertEquals(Optional.of(TextureStage.BEGIN), TextureStage.parse("BEGIN"));
        assertEquals(Optional.of(TextureStage.SHADOWCOMP), TextureStage.parse("SHADOWCOMP"));
        assertEquals(Optional.of(TextureStage.PREPARE), TextureStage.parse("PREPARE"));
        assertEquals(Optional.of(TextureStage.GBUFFERS_AND_SHADOW), TextureStage.parse("GBUFFERS"));
        assertEquals(Optional.of(TextureStage.DEFERRED), TextureStage.parse("DEFERRED"));
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL), TextureStage.parse("COMPOSITE"));
    }

    @Test
    void mixedCaseNamesStillMeanTheStage() {
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL), TextureStage.parse("Composite"));
        assertEquals(Optional.of(TextureStage.SHADOWCOMP), TextureStage.parse("ShadowComp"));
        assertEquals(Optional.of(TextureStage.GBUFFERS_AND_SHADOW), TextureStage.parse("gBuFfErS"));
        assertEquals(Optional.of(TextureStage.SETUP), TextureStage.parse("sEtUp"));
    }

    @Test
    void asciiPaddedNamesStillMeanTheStage() {
        assertEquals(Optional.of(TextureStage.COMPOSITE_AND_FINAL), TextureStage.parse(" composite "));
        assertEquals(Optional.of(TextureStage.SETUP), TextureStage.parse("\tSETUP\n"));
        assertEquals(Optional.of(TextureStage.DEFERRED), TextureStage.parse(" Deferred "));
    }

    @Test
    void unknownAndEnumNamesStillMiss() {
        assertEquals(Optional.empty(), TextureStage.parse("compositer"));
        assertEquals(Optional.empty(), TextureStage.parse("gbuffers_and_shadow"));
        assertEquals(Optional.empty(), TextureStage.parse("COMPOSITE_AND_FINAL"));
        assertEquals(Optional.empty(), TextureStage.parse(""));
        assertEquals(Optional.empty(), TextureStage.parse(null));
    }

    @Test
    void unicodeLookalikesAndPadsStillMiss() {
        assertEquals(Optional.empty(), TextureStage.parse("\u017fetup"));
        assertEquals(Optional.empty(), TextureStage.parse("compo\u017fite"));
        assertEquals(Optional.empty(), TextureStage.parse("beg\u0130n"));
        assertEquals(Optional.empty(), TextureStage.parse("\u2003composite"));
        assertEquals(Optional.empty(), TextureStage.parse("composite\u00a0"));
        assertEquals(Optional.empty(), TextureStage.parse("\u001ccomposite"));
    }
}
