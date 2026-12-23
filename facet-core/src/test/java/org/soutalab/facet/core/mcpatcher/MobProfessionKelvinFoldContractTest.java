package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for the Kelvin-sign fold in Random Mobs profession
 * names: {@code professions.N} names are fixed ASCII words recognised
 * in any ASCII case, but {@code String.toLowerCase} also folds the
 * Kelvin sign (U+212A) to k, so a kelvin-spelled {@code blacKsmith}
 * installed as profession 3 instead of refusing the entry as an
 * unparseable profession like any other mistyped name, while the
 * {@code professions.N} key prefix beside it is already ASCII-only.
 * Lowering is ASCII-only in that seat.
 */
class MobProfessionKelvinFoldContractTest {

    @Test
    void kelvinSpelledProfessionRefusesTheEntry() {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nprofessions.1=blacKsmith\n"));
        assertEquals(1, rules.entries().size());
        assertTrue(rules.entries().get(0).neverMatches(),
                () -> "diagnostics: " + rules.diagnostics());
        assertTrue(rules.diagnostics().stream().anyMatch(d ->
                        d.contains("'professions.1' has an unparseable profession")),
                () -> "diagnostics: " + rules.diagnostics());
    }

    @Test
    void asciiProfessionNamesInAnyCaseStillApply() {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nprofessions.1=BLACKSMITH Farmer\n"));
        assertEquals(1, rules.entries().size());
        MobRuleList.Entry entry = rules.entries().get(0);
        assertFalse(entry.neverMatches(), () -> "diagnostics: " + rules.diagnostics());
        assertEquals(Set.of(3, 0), entry.professions());
        assertTrue(rules.diagnostics().isEmpty(), () -> "diagnostics: " + rules.diagnostics());
    }

    @Test
    void numericAndTypoProfessionsUnchanged() {
        MobRuleList numeric = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nprofessions.1=3\n"));
        assertEquals(Set.of(3), numeric.entries().get(0).professions());
        assertFalse(numeric.entries().get(0).neverMatches(),
                () -> "diagnostics: " + numeric.diagnostics());

        MobRuleList typo = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nprofessions.1=blacksmoth\n"));
        assertTrue(typo.entries().get(0).neverMatches(),
                () -> "diagnostics: " + typo.diagnostics());
    }
}
