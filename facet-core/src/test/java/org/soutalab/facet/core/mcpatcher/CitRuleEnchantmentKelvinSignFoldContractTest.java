package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Vanilla enchantment names lowercase ASCII only:
 * {@code String.toLowerCase} also folds the Kelvin sign (U+212A) to
 * {@code k}, so a kelvin-spelled {@code knockback} installed as the
 * vanilla id instead of refusing as a garbled name like other
 * Unicode spellings.
 */
class CitRuleEnchantmentKelvinSignFoldContractTest {

    private static final String BASE =
            "type=armor\nitems=minecraft:iron_helmet\ntexture=custom.png\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void kelvinSignVanillaNameRefusesAsGarbled() {
        assertNotNull(CitRule.refusal(props(BASE + "enchantments=\u212Anockback\n")));
        assertNotNull(CitRule.refusal(props(BASE + "enchantments=sil\u212A_touch\n")));
        assertNotNull(CitRule.refusal(
                props(BASE + "enchantmentIDs=minecraft:\u212Anockback\n")));
        assertEquals(List.of(), CitRule.parse(
                props(BASE + "enchantments=\u212Anockback\n"), "test.properties")
                .enchantmentIds());
    }

    @Test
    void plainVanillaSpellingsAreUnchanged() {
        assertNull(CitRule.refusal(props(BASE + "enchantments=knockback\n")));
        assertNull(CitRule.refusal(props(BASE + "enchantments=KNOCKBACK\n")));
        assertNull(CitRule.refusal(
                props(BASE + "enchantmentIDs=minecraft:silk_touch 19\n")));
        assertEquals(List.of(19, 33), CitRule.parse(
                props(BASE + "enchantments=knockback silk_touch\n"), "test.properties")
                .enchantmentIds());
        assertEquals(List.of(33), CitRule.parse(
                props(BASE + "enchantments=MINECRAFT:SILK_TOUCH\n"), "test.properties")
                .enchantmentIds());
    }
}
