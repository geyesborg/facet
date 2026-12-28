package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The CIT type and boolean values are fixed ASCII spellings recognised
 * in any ASCII case after ASCII padding, matched in place instead of
 * through a trimmed, ROOT-lower-cased copy. No spelling contains
 * {@code k}, so the Kelvin fold cannot reach them, and a long-s,
 * dotless-i or dotted-capital-I spelling still misses like any other
 * mistyped value; control padding still misses because only ASCII
 * whitespace trims.
 */
class CitRuleTypeBooleanScanContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:iron_helmet\ntexture=iron\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    @Test
    void typeNamesLandInAnyAsciiCaseWithAsciiPadding() {
        assertEquals(CitRule.Type.ITEM, CitRule.Type.parse(null));
        assertEquals(CitRule.Type.ITEM, CitRule.Type.parse("item"));
        assertEquals(CitRule.Type.ITEM, CitRule.Type.parse(" \tItEm\f"));
        assertEquals(CitRule.Type.ARMOR, CitRule.Type.parse("ARMOR"));
        assertEquals(CitRule.Type.ARMOR, CitRule.Type.parse("\u000Barmor\r"));
        assertEquals(CitRule.Type.ENCHANTMENT,
                CitRule.Type.parse("EnChAnTmEnT"));
        assertEquals(CitRule.Type.ELYTRA, CitRule.Type.parse(" elytra "));
    }

    @Test
    void typeLookalikesAndControlPaddingStillMiss() {
        // Dotless-i and dotted-capital-I are not the ASCII i of item.
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse("\u0131tem"));
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse("\u0130TEM"));
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse("armour"));
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse(""));
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse("  "));
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse("\u0001armor"));
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse("armor\u0001"));
        assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse("\u2003armor"));
    }

    @Test
    void booleanSpellingsLandInAnyAsciiCase() {
        for (String yes : new String[] {"true", "TRUE", "on", "On", "yes", " YeS "}) {
            assertTrue(CitRule.parse(props(ARMOR + "damagePercentage=" + yes + "\n"),
                    "test").damagePercent(), yes);
            assertNull(CitRule.refusal(props(ARMOR + "damagePercentage=" + yes + "\n")),
                    yes);
        }
        for (String no : new String[] {"false", "FALSE", "off", "Off", "no", " No "}) {
            assertFalse(CitRule.parse(props(ARMOR + "damagePercentage=" + no + "\n"),
                    "test").damagePercent(), no);
            assertNull(CitRule.refusal(props(ARMOR + "damagePercentage=" + no + "\n")),
                    no);
        }
    }

    @Test
    void booleanLookalikesStillRefuseAndFallBack() {
        // Long-s is not the ASCII s of yes/false.
        for (String garbled : new String[] {"ye\u017f", "fal\u017fe", "ture", "1", ""}) {
            assertFalse(CitRule.parse(props(ARMOR + "damagePercentage=" + garbled + "\n"),
                    "test").damagePercent(), garbled);
            assertNotNull(CitRule.refusal(
                    props(ARMOR + "damagePercentage=" + garbled + "\n")), garbled);
        }
        assertNotNull(CitRule.refusal(props(ARMOR + "damagePercentage=\\u001ctrue\n")));
    }

    @Test
    void sameLengthNearMissesStillMiss() {
        // Length dispatch must not accept a wrong word of the
        // dispatched length, for type or boolean spellings.
        for (String type : new String[] {"iten", "armox", "elytrb", "enchantmenx"}) {
            assertEquals(CitRule.Type.UNKNOWN, CitRule.Type.parse(type), type);
        }
        for (String garbled : new String[] {"ox", "yex", "trux", "falze", "ofx", "nx"}) {
            assertNotNull(CitRule.refusal(
                    props(ARMOR + "damagePercentage=" + garbled + "\n")), garbled);
        }
    }

}
