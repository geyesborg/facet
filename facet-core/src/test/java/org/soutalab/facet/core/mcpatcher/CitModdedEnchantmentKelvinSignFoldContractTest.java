package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for kelvin-sign modded enchantment names: the
 * {@code namespace:path} token in {@code enchantments=} /
 * {@code enchantmentIDs=} is recognised in any ASCII case, but
 * {@code String.toLowerCase} also folds the Kelvin sign (U+212A) to
 * {@code k}, so a kelvin-spelled namespace or path
 * ({@code enchantments=dar\u212amod:blade}) installed and matched as
 * the plain registry name instead of refusing as a garbled name like
 * the vanilla kelvin seat. Modded-name lower-casing is ASCII-only;
 * plain/uppercase ASCII modded names and the bare-name /
 * {@code minecraft:} refusals are unchanged.
 */
class CitModdedEnchantmentKelvinSignFoldContractTest {

    private static final String BASE =
            "type=armor\nitems=minecraft:iron_helmet\ntexture=custom.png\n";

    private static String refusal(String text) {
        return CitRule.refusal(McPatcherProperties.parse(text));
    }

    @Test
    void kelvinModdedNameRefusesAsGarbled() {
        String reason = refusal(BASE + "enchantments=dar\u212amod:blade\n");
        assertNotNull(reason);
        assertTrue(reason.contains("dar\u212amod:blade"), reason);

        reason = refusal(BASE + "enchantments=examplemod:dar\u212a_blade\n");
        assertNotNull(reason);
        assertTrue(reason.contains("examplemod:dar\u212a_blade"), reason);

        assertNotNull(refusal(BASE + "enchantmentIDs=dar\u212amod:blade\n"));

        // A kelvin twin does not install alongside the plain name.
        assertNotNull(refusal(BASE
                + "enchantments=darkmod:blade dar\u212amod:blade\n"));
    }

    @Test
    void asciiModdedNamesInAnyCaseStillInstall() {
        String plain = BASE + "enchantments=darkmod:dark_blade\n"
                + "enchantmentLevels=2\n";
        assertNull(refusal(plain));
        assertEquals(Map.of("darkmod:dark_blade", 2),
                CitRule.parse(McPatcherProperties.parse(plain), "test.properties")
                        .enchantmentNameLevels());

        String upper = BASE + "enchantments=DARKMOD:Dark_Blade\n";
        assertNull(refusal(upper));
        assertEquals(Map.of("darkmod:dark_blade", 0),
                CitRule.parse(McPatcherProperties.parse(upper), "test.properties")
                        .enchantmentNameLevels());
    }

    @Test
    void neighbouringNameRefusalsUnchanged() {
        assertNotNull(refusal(BASE + "enchantments=dark_blade\n"));
        assertNotNull(refusal(BASE + "enchantments=minecraft:dark_blade\n"));
        assertNotNull(refusal(BASE + "enchantments=knockback\n".replace(
                "knockback", "\u212anockback")));
        assertNull(refusal(BASE + "enchantments=knockback\n"));
    }
}
