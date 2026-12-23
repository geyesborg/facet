package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Override names were lowercased with Unicode case folding, which also
 * folds the Kelvin sign (U+212A) to ASCII {@code k}: a kelvin-spelled
 * {@code minecraft:dar\u212A_oak} item entry landed as
 * {@code minecraft:dark_oak}, and a kelvin entity entry/lookup resolved
 * as the plain name, instead of staying a differing name like other
 * Unicode spellings. ASCII case-insensitivity is unchanged.
 */
class DynamicLightKelvinSignFoldContractTest {

    @Test
    void kelvinItemEntryStaysADifferingName() {
        DynamicLightPolicy policy = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:dar\u212A_oak=9",
                        "MINECRAFT:OAK_LOG=4"),
                List.of());
        assertEquals(-1, policy.itemOverride("minecraft:dark_oak", 0),
                "kelvin entry must not land as the plain name");
        assertEquals(9, policy.itemOverride("minecraft:dar\u212A_oak", 0),
                "the kelvin name itself still resolves");
        assertEquals(9, policy.itemOverride("MINECRAFT:DAR\u212A_OAK", 0),
                "ASCII case still folds around the kelvin name");
        assertEquals(4, policy.itemOverride("minecraft:oak_log", 0),
                "plain mixed-case neighbour still lands");
    }

    @Test
    void kelvinEntityEntryAndLookupStayDiffering() {
        DynamicLightPolicy policy = DynamicLightPolicy.of(true, true, true, true, true,
                List.of(),
                List.of("minecraft:s\u212Aeleton=12",
                        "minecraft:blaze=14"));
        assertEquals(-1, policy.entityOverride("minecraft:skeleton"),
                "kelvin entry must not land as the plain name");
        assertEquals(12, policy.entityOverride("minecraft:s\u212Aeleton"));
        assertEquals(12, policy.entityOverride("MINECRAFT:S\u212AELETON"),
                "ASCII case still folds around the kelvin name");
        assertEquals(14, policy.entityOverride("MINECRAFT:BLAZE"),
                "plain mixed-case neighbour still resolves");
    }

    @Test
    void kelvinLookupMissesPlainEntry() {
        DynamicLightPolicy policy = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:dark_oak@2=11"),
                List.of("minecraft:skeleton=12"));
        assertEquals(-1, policy.itemOverride("MINECRAFT:DAR\u212A_OAK", 2));
        assertEquals(11, policy.itemOverride("Minecraft:Dark_Oak", 2),
                "plain mixed-case meta neighbour still resolves");
        assertEquals(-1, policy.entityOverride("minecraft:s\u212Aeleton"));
        assertEquals(12, policy.entityOverride("Minecraft:Skeleton"));
    }
}
