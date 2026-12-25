package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for in-place {@code professions.N} token matching:
 * names and plain-digit ids are recognised on the token's trimmed
 * bounds without materialising trimmed/lowered copies, with the same
 * rulings as the copying form. Matching stays ASCII-only, so a
 * Kelvin-spelled {@code blac\u212asmith}, a long-s {@code prie\u017ft}
 * or a dotless-i {@code n\u0131tw\u0131t} refuses the entry instead of
 * folding onto the known name, and signed, out-of-range or overflowing
 * ids refuse it too. The {@code cleric} alias for priest (id 2) stays;
 * career splits such as {@code toolsmith} stay out.
 */
class MobRuleListProfessionScanContractTest {

    private static MobRuleList parseProfessions(String professions) {
        return MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=2\nprofessions.1=" + professions + "\n"));
    }

    private static void assertProfessions(String professions, Set<Integer> expected) {
        MobRuleList rules = parseProfessions(professions);
        assertEquals(1, rules.entries().size());
        MobRuleList.Entry entry = rules.entries().get(0);
        assertFalse(entry.neverMatches(), () -> "diagnostics: " + rules.diagnostics());
        assertEquals(expected, entry.professions(), professions);
        assertTrue(rules.diagnostics().isEmpty(), () -> "diagnostics: " + rules.diagnostics());
    }

    private static void assertRefused(String professions) {
        MobRuleList rules = parseProfessions(professions);
        assertEquals(1, rules.entries().size());
        assertTrue(rules.entries().get(0).neverMatches(),
                () -> professions + " diagnostics: " + rules.diagnostics());
        assertTrue(rules.diagnostics().stream().anyMatch(d ->
                        d.contains("has an unparseable profession")),
                () -> professions + " diagnostics: " + rules.diagnostics());
    }

    @Test
    void namesInAnyAsciiCaseAndClericAliasApply() {
        assertProfessions("farmer", Set.of(0));
        assertProfessions("LIBRARIAN", Set.of(1));
        assertProfessions("Priest", Set.of(2));
        assertProfessions("CLERIC", Set.of(2));
        assertProfessions("BlackSmith", Set.of(3));
        assertProfessions("butcher", Set.of(4));
        assertProfessions("NITWIT", Set.of(5));
        assertProfessions("farmer CLERIC 3", Set.of(0, 2, 3));
    }

    @Test
    void plainDigitIdsApplyIncludingLongZeroPadding() {
        assertProfessions("0", Set.of(0));
        assertProfessions("5", Set.of(5));
        assertProfessions("0005", Set.of(5));
        assertProfessions("00000000000000000000000005", Set.of(5));
        assertProfessions("0 1 2 3 4 5", Set.of(0, 1, 2, 3, 4, 5));
    }

    @Test
    void unicodeFoldSpellingsRefuseTheEntry() {
        assertRefused("blac\u212asmith");
        assertRefused("prie\u017ft");
        assertRefused("n\u0131tw\u0131t");
        assertRefused("farmer blac\u212asmith");
    }

    @Test
    void signedOutOfRangeOverflowingAndCareerTokensRefuseTheEntry() {
        assertRefused("6");
        assertRefused("0006");
        assertRefused("+1");
        assertRefused("-0");
        assertRefused("2147483648");
        assertRefused("99999999999999999999999999");
        assertRefused("toolsmith");
        assertRefused("farmerx");
        assertRefused("farme");
    }
}
