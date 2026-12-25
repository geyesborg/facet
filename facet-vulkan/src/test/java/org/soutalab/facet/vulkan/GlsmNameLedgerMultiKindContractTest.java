package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.GlsmNameLedger.NameKind;

/**
 * Shader/program names come from a different counter than textures, so one integer can be a
 * live texture and a live shader at once (the lease side already guards that overlap). The
 * kind tag is a single slot: registering the second family used to overwrite the first
 * family's tag, flipping its glIs* answer to false while its object was still live. A name
 * claimed by two families must carry no tag instead, so kindOf reads UNKNOWN and the glIs*
 * seats fall back to the flat existence answer for both, until the name is retired.
 */
class GlsmNameLedgerMultiKindContractTest {

    private final GlsmNameLedger ledger = GlsmNameLedger.current();

    @Test
    void aShaderClaimingALiveTexturesNumberDropsTheTagInsteadOfOverwritingIt() {
        int name = 971_101;
        try {
            ledger.addName(name, NameKind.TEXTURE);
            assertEquals(NameKind.TEXTURE, ledger.kindOf(name));
            ledger.addName(name, NameKind.SHADER);
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name),
                    "neither family may win the tag: glIsTexture and glIsShader both fall "
                            + "back to the flat existence answer");
            assertTrue(ledger.isLive(name), "existence stays the flat union answer");
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void aTextureClaimingALiveShadersNumberDropsTheTagToo() {
        int name = 971_102;
        try {
            ledger.addName(name, NameKind.SHADER);
            ledger.addName(name, NameKind.TEXTURE);
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name));
            assertTrue(ledger.isLive(name));
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void reRegisteringOneFamilyDoesNotReTagANameTwoFamiliesClaimed() {
        int name = 971_103;
        try {
            ledger.addName(name, NameKind.TEXTURE);
            ledger.addName(name, NameKind.PROGRAM);
            ledger.addName(name, NameKind.TEXTURE);
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name),
                    "the program may still hold the number, so the tag stays dropped "
                            + "until the name is retired");
        } finally {
            ledger.removeName(name);
        }
    }

    @Test
    void sameKindReRegistrationKeepsTheTagAndRetirementFreesTheName() {
        int name = 971_104;
        try {
            ledger.addName(name, NameKind.TEXTURE);
            ledger.addName(name, NameKind.TEXTURE);
            assertEquals(NameKind.TEXTURE, ledger.kindOf(name),
                    "the same family re-registering is not a conflict");
            ledger.addName(name, NameKind.BUFFER);
            assertEquals(NameKind.UNKNOWN, ledger.kindOf(name));
            ledger.removeName(name);
            ledger.addName(name, NameKind.BUFFER);
            assertEquals(NameKind.BUFFER, ledger.kindOf(name),
                    "once retired, the next lease tags normally again");
        } finally {
            ledger.removeName(name);
        }
    }
}
