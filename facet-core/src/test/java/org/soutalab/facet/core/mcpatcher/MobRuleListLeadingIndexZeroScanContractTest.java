package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 143 under #1822: {@code leadingIndex} stripped leading
 * zeroes with {@code replaceFirst("^0+(?!$)")}, compiling that regex
 * and allocating both substrings for every garbled mob key at pack
 * load. The scan now walks the zero run in place, keeping one zero
 * for an all-zero run and the same ten-digit cap on the stripped
 * run, so which entry a garbled key names (or refuses beside) is
 * unchanged.
 */
class MobRuleListLeadingIndexZeroScanContractTest {

    private static List<Integer> indices(String props) {
        return MobRuleList.parse(McPatcherProperties.parse(props))
                .entries().stream().map(MobRuleList.Entry::index).toList();
    }

    @Test
    void garbledKeysNameTheSameEntryAfterTheZeroScan() {
        // Leading zeroes, an all-zero run, and signed forms.
        assertEquals(List.of(1), indices("skins.0001a=2\n"));
        assertEquals(List.of(0), indices("skins.000a=2\n"));
        assertEquals(List.of(2), indices("skins.-0002a=2\n"));
        assertEquals(List.of(3), indices("skins.+0003a=2\n"));
        // A zero run longer than the cap still names its entry: the
        // cap counts the stripped run, not the spelling.
        assertEquals(List.of(1), indices("skins.00000000000001a=2\n"));
        // The named entry still refuses whole, named as written.
        MobRuleList rules = MobRuleList.parse(
                McPatcherProperties.parse("skins.0001a=2\n"));
        assertTrue(rules.entries().get(0).neverMatches());
        assertTrue(rules.diagnostics().stream().anyMatch(d ->
                        d.contains("garbled key 'skins.0001a'")),
                () -> "diagnostics: " + rules.diagnostics());
    }

    @Test
    void oversizedAndNumberlessGarbledKeysStayUnnumbered() {
        // Eleven stripped digits, with or without leading zeroes, and
        // a ten-digit run past Integer.MAX_VALUE name no entry: the
        // key is retained beside the never-matching sentinel.
        for (String key : List.of("skins.10000000000a", "skins.00010000000000a",
                "skins.2147483648a", "skins.abc")) {
            MobRuleList rules = MobRuleList.parse(
                    McPatcherProperties.parse(key + "=2\n"));
            assertEquals(List.of(Integer.MAX_VALUE),
                    rules.entries().stream()
                            .map(MobRuleList.Entry::index).toList(), key);
            assertTrue(rules.entries().get(0).neverMatches(), key);
            assertTrue(rules.diagnostics().stream().anyMatch(d ->
                            d.contains("garbled key '" + key + "'")),
                    () -> key + " diagnostics: " + rules.diagnostics());
        }
    }

    @Test
    void plainAndLeadingZeroEntriesAreUnchanged() {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.01=2 3\nbiomes.01=plains\nskins.2=4\n"));
        assertEquals(List.of(1, 2),
                rules.entries().stream().map(MobRuleList.Entry::index).toList());
        assertEquals(List.of(2, 3), rules.entries().get(0).skins());
        assertTrue(rules.entries().get(0).matches("plains", 64));
        assertTrue(rules.diagnostics().isEmpty(),
                () -> "diagnostics: " + rules.diagnostics());
    }
}
