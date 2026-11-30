package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.GlsmNameLedger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The GL-less hint's kind-aware glIs* answers (ds2 section C, design
 * ROVER-3-GLIS-TYPED-LEDGER, ruling 2026-11-30). The transformer rewrites a
 * classified glIs* query to {@code glIsObjectOfKind} with the kind constant of
 * the query it rewrote; these tests pin the hint side of that contract: the
 * constants are the ledger enum's ordinals, a tagged name answers by kind
 * alone, and an untagged name keeps the flat existence answer.
 */
class FacetGllessHintTypedQueryTest {

    @Test
    void kindConstantsAreTheLedgerOrdinals() {
        assertEquals(GlsmNameLedger.NameKind.TEXTURE.ordinal(), FacetGllessHint.KIND_TEXTURE);
        assertEquals(GlsmNameLedger.NameKind.BUFFER.ordinal(), FacetGllessHint.KIND_BUFFER);
        assertEquals(GlsmNameLedger.NameKind.FRAMEBUFFER.ordinal(), FacetGllessHint.KIND_FRAMEBUFFER);
        assertEquals(GlsmNameLedger.NameKind.RENDERBUFFER.ordinal(), FacetGllessHint.KIND_RENDERBUFFER);
        assertEquals(GlsmNameLedger.NameKind.VERTEX_ARRAY.ordinal(), FacetGllessHint.KIND_VERTEX_ARRAY);
        assertEquals(GlsmNameLedger.NameKind.SHADER.ordinal(), FacetGllessHint.KIND_SHADER);
        assertEquals(GlsmNameLedger.NameKind.PROGRAM.ordinal(), FacetGllessHint.KIND_PROGRAM);
        assertEquals(GlsmNameLedger.NameKind.QUERY.ordinal(), FacetGllessHint.KIND_QUERY);
        assertEquals(GlsmNameLedger.NameKind.SAMPLER.ordinal(), FacetGllessHint.KIND_SAMPLER);
        assertEquals(GlsmNameLedger.NameKind.PROGRAM_PIPELINE.ordinal(),
                FacetGllessHint.KIND_PROGRAM_PIPELINE);
        assertEquals(GlsmNameLedger.NameKind.TRANSFORM_FEEDBACK.ordinal(),
                FacetGllessHint.KIND_TRANSFORM_FEEDBACK);
    }

    @Test
    void taggedNamesAnswerByKindAlone() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int texture = 970_301;
        try {
            ledger.addName(texture, GlsmNameLedger.NameKind.TEXTURE);
            assertTrue(FacetGllessHint.glIsObjectOfKind(FacetGllessHint.KIND_TEXTURE, texture),
                    "a texture name answers its own kind true");
            assertFalse(FacetGllessHint.glIsObjectOfKind(FacetGllessHint.KIND_BUFFER, texture),
                    "a texture name no longer answers another kind true");
            assertFalse(FacetGllessHint.glIsObjectOfKind(FacetGllessHint.KIND_SHADER, texture),
                    "a texture name no longer answers another kind true");
        } finally {
            ledger.removeName(texture);
        }
        assertFalse(FacetGllessHint.glIsObjectOfKind(FacetGllessHint.KIND_TEXTURE, texture),
                "a retired name answers false again");
    }

    @Test
    void untaggedNamesKeepTheFlatAnswer() {
        GlsmNameLedger ledger = GlsmNameLedger.current();
        int untagged = 970_302;
        try {
            ledger.addName(untagged);
            assertTrue(FacetGllessHint.glIsObjectOfKind(FacetGllessHint.KIND_TEXTURE, untagged),
                    "an untagged live name keeps the flat answer: any kind is true");
            assertTrue(FacetGllessHint.glIsObjectOfKind(FacetGllessHint.KIND_PROGRAM, untagged),
                    "an untagged live name keeps the flat answer: any kind is true");
        } finally {
            ledger.removeName(untagged);
        }
        assertFalse(FacetGllessHint.glIsObjectOfKind(FacetGllessHint.KIND_TEXTURE, 0),
                "the null name is never an object");
    }
}
