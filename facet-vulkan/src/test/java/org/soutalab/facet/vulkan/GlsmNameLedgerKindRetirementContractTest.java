package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.GlsmNameLedger.NameKind;

/**
 * Two families can hold one number at once (a shader drawing a live texture's number):
 * the kind tag already drops to UNKNOWN then, so both glIs* answers fall back to flat
 * existence. Retirement was still kind-blind, though: glDeleteTextures retired the whole
 * name, flipping glIsShader to false while the shader object was still live (and
 * glDeleteShader did the same to the texture). A kind-specific delete must drop only its
 * own family's claim; the name retires when the last claim goes, and the surviving
 * family tags it again.
 */
class GlsmNameLedgerKindRetirementContractTest {

    private final GlsmNameLedger ledger = GlsmNameLedger.current();

    @Test
    void deletingTheTextureHalfKeepsTheShaderHalfLiveAndTagged() {
        int name = 971_201;
        try {
            ledger.addName(name, NameKind.TEXTURE);
            ledger.addName(name, NameKind.SHADER);
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name));

            assertTrue(ledger.removeName(name, NameKind.TEXTURE));
            assertTrue(ledger.isLive(name), "the shader still holds this number");
            assertEquals(NameKind.SHADER, ledger.kindOf(name),
                    "the surviving family tags the name again");

            assertTrue(ledger.removeName(name, NameKind.SHADER));
            assertFalse(ledger.isLive(name), "the last claim retired the name");
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name));
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void deletingTheShaderHalfKeepsTheTextureHalfLiveAndTagged() {
        int name = 971_202;
        try {
            ledger.addName(name, NameKind.SHADER);
            ledger.addName(name, NameKind.TEXTURE);
            ledger.markNullAllocated(name);

            assertTrue(ledger.removeName(name, NameKind.SHADER));
            assertTrue(ledger.isLive(name));
            assertEquals(NameKind.TEXTURE, ledger.kindOf(name));
            assertTrue(ledger.isNullAllocated(name),
                    "the texture half's classification survives the shader's delete");
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void aSoleClaimRetiresOutrightHoweverItWasClassified() {
        int classified = 971_203;
        int unclassified = 971_204;
        int untagged = 971_205;
        try {
            ledger.addName(classified, NameKind.BUFFER);
            assertTrue(ledger.removeName(classified, NameKind.BUFFER));
            assertFalse(ledger.isLive(classified));

            // An unclassified generation seat's claim is the only one: its delete
            // seat retires the one object that number held.
            ledger.addName(unclassified, null);
            assertTrue(ledger.removeName(unclassified, NameKind.TEXTURE));
            assertFalse(ledger.isLive(unclassified));

            // No claim at all (plain existence registration): same outright retire.
            ledger.addName(untagged);
            assertTrue(ledger.removeName(untagged, NameKind.TEXTURE));
            assertFalse(ledger.isLive(untagged));
        } finally {
            ledger.removeName(classified);
            ledger.removeName(unclassified);
            ledger.removeName(untagged);
        }
    }

    @Test
    void anUnclassifiedClaimSharesTheNumberUntilItsOwnDelete() {
        int name = 971_206;
        try {
            ledger.addName(name, NameKind.TEXTURE);
            ledger.addName(name, null);
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name),
                    "two claimants, one unclassified: no tag, flat existence for both");

            assertTrue(ledger.removeName(name, NameKind.TEXTURE));
            assertTrue(ledger.isLive(name), "the unclassified object still holds it");
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name));

            assertTrue(ledger.removeName(name, NameKind.BUFFER));
            assertFalse(ledger.isLive(name));
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void deleteNamesMapToTheFamilyTheirGenerationSeatFiled() {
        assertEquals(NameKind.TEXTURE, GlsmNameLedger.kindForDeleteName("glDeleteTextures"));
        assertEquals(NameKind.SHADER, GlsmNameLedger.kindForDeleteName("glDeleteShader"));
        assertEquals(NameKind.PROGRAM, GlsmNameLedger.kindForDeleteName("glDeleteProgram"));
        assertEquals(NameKind.BUFFER, GlsmNameLedger.kindForDeleteName("glDeleteBuffersARB"));
        assertNull(GlsmNameLedger.kindForDeleteName("glDeleteLists"),
                "list names retire with their allocator range, not a ledger claim");
        assertNull(GlsmNameLedger.kindForDeleteName("glDeleteSync"));
        assertNull(GlsmNameLedger.kindForDeleteName(null));
    }
}
