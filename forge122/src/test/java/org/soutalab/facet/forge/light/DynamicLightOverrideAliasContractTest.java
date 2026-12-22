package org.soutalab.facet.forge.light;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Held/block-light override entries accepted non-canonical integer
 * spellings through Integer.parseInt: {@code minecraft:torch=+5},
 * {@code =05}, a fullwidth-digit level and {@code @01}/{@code @+1} metas
 * all landed as the canonical entry and overwrote it by list order. A
 * garbled entry must be ignored like any other malformed one; only the
 * plain decimal spelling (minus allowed, levels clamp) lands.
 */
class DynamicLightOverrideAliasContractTest {

    private static DynamicLightPolicy items(String... entries) {
        return DynamicLightPolicy.of(true, true, true, true, true,
                List.of(entries), List.of());
    }

    @Test
    void nonCanonicalLevelsAreIgnored() {
        DynamicLightPolicy policy = items(
                "minecraft:torch=+5",
                "minecraft:lantern=05",
                "minecraft:glowstone=\uFF15",
                "minecraft:beacon=-0",
                "minecraft:sea_lantern=7");
        assertEquals(-1, policy.itemOverride("minecraft:torch", 0));
        assertEquals(-1, policy.itemOverride("minecraft:lantern", 0));
        assertEquals(-1, policy.itemOverride("minecraft:glowstone", 0));
        assertEquals(-1, policy.itemOverride("minecraft:beacon", 0));
        assertEquals(7, policy.itemOverride("minecraft:sea_lantern", 0),
                "the canonical neighbour still lands");
    }

    @Test
    void nonCanonicalMetasDoNotAliasTheCanonicalMeta() {
        DynamicLightPolicy policy = items(
                "examplemod:gem@1=12",
                "examplemod:gem@01=3",
                "examplemod:gem@+1=4",
                "examplemod:gem@\uFF11=5",
                "examplemod:gem@-0=6");
        assertEquals(12, policy.itemOverride("examplemod:gem", 1),
                "alias metas must not overwrite the canonical @1 entry");
        assertEquals(-1, policy.itemOverride("examplemod:gem", 0));
    }

    @Test
    void canonicalFormsStillLandAndClamp() {
        DynamicLightPolicy policy = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:torch=0", "examplemod:gem@3=99",
                        "examplemod:hot=-3"),
                List.of("minecraft:blaze=14", "examplemod:wisp=+9"));
        assertEquals(0, policy.itemOverride("minecraft:torch", 0));
        assertEquals(15, policy.itemOverride("examplemod:gem", 3));
        assertEquals(0, policy.itemOverride("examplemod:hot", 0),
                "a canonical negative level still clamps to 0");
        assertEquals(14, policy.entityOverride("minecraft:blaze"));
        assertEquals(-1, policy.entityOverride("examplemod:wisp"),
                "entity levels follow the same canonical rule");
    }
}
