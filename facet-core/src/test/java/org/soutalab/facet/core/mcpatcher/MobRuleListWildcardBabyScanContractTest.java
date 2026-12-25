package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for in-place {@code skins.N} wildcard and
 * {@code baby.N} value matching: the fixed spellings are recognised
 * without materialising a lower-cased (and, for baby, trimmed) copy
 * of every token/value, with the same rulings as the copying form.
 * Matching stays ASCII-only, so a fullwidth {@code ａｌｌ}, a
 * Greek-alpha {@code αny}, a long-s {@code falſe} or a fullwidth
 * {@code ｔｒｕｅ} refuses the entry instead of folding onto the
 * known spelling, a wildcard beside another token still refuses
 * whole, and a control or em-space baby pad still refuses whole
 * while ASCII padding still lands.
 */
class MobRuleListWildcardBabyScanContractTest {

    private static MobRuleList parse(String text) {
        return MobRuleList.parse(McPatcherProperties.parse(text));
    }

    private static MobRuleList.Entry soleEntry(String text) {
        MobRuleList rules = parse(text);
        assertEquals(1, rules.entries().size(), text);
        return rules.entries().get(0);
    }

    @Test
    void wildcardSpellingsInAnyAsciiCaseApply() {
        for (String token : new String[] {"*", "all", "ALL", "AlL", "any", "ANY", "aNy"}) {
            MobRuleList.Entry entry = soleEntry("skins.1=" + token + "\n");
            assertTrue(entry.allSkins(), token);
            assertFalse(entry.neverMatches(), token);
        }
        MobRuleList.Entry textures = soleEntry("textures.1=ALL\n");
        assertTrue(textures.allSkins());
        assertFalse(textures.neverMatches());
    }

    @Test
    void wildcardBesideAnotherTokenStillRefusesWhole() {
        for (String skins : new String[] {"all 2", "2 ALL", "* 2", "any any"}) {
            MobRuleList.Entry entry = soleEntry("skins.1=" + skins + "\n");
            assertFalse(entry.allSkins(), skins);
            assertTrue(entry.neverMatches(), skins);
        }
    }

    @Test
    void unicodeWildcardLookalikesRefuseTheEntry() {
        for (String token : new String[] {
                "ａｌｌ", "αny", "ａny", "＊", "allx", "al", "anyy", "an"}) {
            MobRuleList.Entry entry = soleEntry("skins.1=" + token + "\n");
            assertFalse(entry.allSkins(), token);
            assertTrue(entry.neverMatches(), token);
        }
    }

    @Test
    void babySpellingsInAnyAsciiCaseAndAsciiPaddingApply() {
        for (String value : new String[] {"true", "TRUE", "True", "tRuE"}) {
            MobRuleList.Entry entry = soleEntry("skins.1=2\nbaby.1=" + value + "\n");
            assertEquals(Boolean.TRUE, entry.baby(), value);
            assertFalse(entry.neverMatches(), value);
        }
        for (String value : new String[] {"false", "FALSE", "False", "fAlSe"}) {
            MobRuleList.Entry entry = soleEntry("skins.1=2\nbaby.1=" + value + "\n");
            assertEquals(Boolean.FALSE, entry.baby(), value);
            assertFalse(entry.neverMatches(), value);
        }
        // ASCII pads that survive the properties layer as escapes are
        // still trimmed before matching, as the copying form did.
        MobRuleList.Entry padded = soleEntry("skins.1=2\nbaby.1=\\u0009TRUE\\u0020\n");
        assertEquals(Boolean.TRUE, padded.baby());
        assertFalse(padded.neverMatches());
        MobRuleList.Entry vtPadded = soleEntry("skins.1=2\nbaby.1=\\u000bfalse\\u000c\n");
        assertEquals(Boolean.FALSE, vtPadded.baby());
        assertFalse(vtPadded.neverMatches());
    }

    @Test
    void unicodeAndGarbledBabyValuesRefuseTheEntry() {
        for (String value : new String[] {
                "falſe", "ｔｒｕｅ", "yes", "1", "truex", "tru", "falsey", "fals"}) {
            MobRuleList.Entry entry = soleEntry("skins.1=2\nbaby.1=" + value + "\n");
            assertTrue(entry.neverMatches(), value);
        }
        // Control and em-space pads are not ASCII padding: they stay
        // in the value and refuse whole, as before.
        for (String value : new String[] {"\\u001ctrue", "\\u2003true", "true\\u001c"}) {
            MobRuleList.Entry entry = soleEntry("skins.1=2\nbaby.1=" + value + "\n");
            assertTrue(entry.neverMatches(), value);
        }
    }
}
