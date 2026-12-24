package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for the modern cleric spelling in Random Mobs
 * profession names: the 1.12.2 priest profession (id 2) was renamed
 * cleric in 1.14, so a modern pack naming {@code professions.N=cleric}
 * refused the whole entry as an unparseable profession though it is
 * the same fixed id. The old spelling keeps working; the career
 * splits (toolsmith, fisherman, cartographer, ...) stay unmapped,
 * because they name one career of a 1.12.2 profession and mapping
 * them onto the profession id would widen the entry.
 */
class MobProfessionClericRenameContractTest {

    @Test
    void clericResolvesToThePriestProfessionId() {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nprofessions.1=cleric\n"));
        assertEquals(1, rules.entries().size());
        MobRuleList.Entry entry = rules.entries().get(0);
        assertFalse(entry.neverMatches(), () -> "diagnostics: " + rules.diagnostics());
        assertEquals(Set.of(2), entry.professions());
        assertTrue(entry.matchesProfession(2));
        assertFalse(entry.matchesProfession(1));
        assertTrue(rules.diagnostics().isEmpty(), () -> "diagnostics: " + rules.diagnostics());
    }

    @Test
    void clericInAnyCaseBesideOtherProfessions() {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nprofessions.1=CLERIC Farmer priest\n"));
        MobRuleList.Entry entry = rules.entries().get(0);
        assertFalse(entry.neverMatches(), () -> "diagnostics: " + rules.diagnostics());
        assertEquals(Set.of(2, 0), entry.professions());
    }

    @Test
    void careerSplitsAndTyposStillRefuse() {
        // Career-level modern names would widen onto the whole
        // profession id; they stay a maintainer call, not a rename.
        for (String name : new String[] {"toolsmith", "fisherman", "cartographer", "clerik"}) {
            MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                    "skins.1=2\nprofessions.1=" + name + "\n"));
            assertTrue(rules.entries().get(0).neverMatches(),
                    () -> name + " diagnostics: " + rules.diagnostics());
            assertTrue(rules.diagnostics().stream().anyMatch(d ->
                            d.contains("'professions.1' has an unparseable profession")),
                    () -> name + " diagnostics: " + rules.diagnostics());
        }
    }
}
