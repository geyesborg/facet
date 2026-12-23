package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for Unicode case-fold Random Mobs key prefixes: the
 * supported {@code skins.N}/{@code textures.N}/{@code weights.N}/
 * {@code biomes.N}/{@code heights.N}/{@code minHeight.N}/
 * {@code maxHeight.N}/{@code baby.N}/{@code professions.N} prefixes are
 * fixed ASCII words recognised in any ASCII case, but
 * {@code equalsIgnoreCase} also folds Unicode case, so a long-s
 * {@code ſkins.1} or dotless-i {@code skıns.1}/{@code bıomes.1} prefix
 * applied as the known key instead of refusing the entry as an
 * unsupported condition like any other mistyped key. Matching is
 * ASCII-only; prefixes with no Unicode fold move for parity.
 */
class MobRuleListUnicodeCaseFoldContractTest {

    @Test
    void unicodeFoldPrefixesRefuseTheEntry() {
        MobRuleList longS = MobRuleList.parse(McPatcherProperties.parse(
                "ſkins.1=2\n"));
        assertEquals(1, longS.entries().size());
        assertTrue(longS.entries().get(0).neverMatches(),
                () -> "diagnostics: " + longS.diagnostics());
        assertTrue(longS.diagnostics().stream().anyMatch(d ->
                        d.contains("unsupported condition key 'ſkins.1'")),
                () -> "diagnostics: " + longS.diagnostics());

        MobRuleList dotless = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nbıomes.1=plains\n"));
        assertEquals(1, dotless.entries().size());
        assertTrue(dotless.entries().get(0).neverMatches(),
                () -> "diagnostics: " + dotless.diagnostics());
        assertTrue(dotless.diagnostics().stream().anyMatch(d ->
                        d.contains("unsupported condition key 'bıomes.1'")),
                () -> "diagnostics: " + dotless.diagnostics());

        MobRuleList minHeight = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nmınHeight.1=10\n"));
        assertEquals(1, minHeight.entries().size());
        assertTrue(minHeight.entries().get(0).neverMatches(),
                () -> "diagnostics: " + minHeight.diagnostics());
    }

    @Test
    void asciiPrefixesInAnyCaseStillApply() {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "SKINS.1=2 3\nBIOMES.1=plains\nMinHeight.1=10\nMAXHEIGHT.1=20\n"));
        assertEquals(1, rules.entries().size());
        MobRuleList.Entry entry = rules.entries().get(0);
        assertFalse(entry.neverMatches(), () -> "diagnostics: " + rules.diagnostics());
        assertEquals(List.of(2, 3), entry.skins());
        assertEquals(Set.of("plains"), entry.biomes());
        assertEquals(List.of(new MobRuleList.HeightRange(10, 20)), entry.heights());
        assertTrue(rules.diagnostics().isEmpty(), () -> "diagnostics: " + rules.diagnostics());
    }
}
