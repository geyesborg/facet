package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * A plus-signed Random Mobs skin, profession or entry index used to
 * land as the plain form through {@code Integer.parseInt}, so
 * {@code skins.1=+5}, {@code professions.1=+1}, {@code skins.+1=5}
 * and {@code professions.1=-0} were genuine values even though the
 * grammar writes plain digits and garbled tokens/indices already
 * refuse the entry. They must now refuse the same way; canonical,
 * leading-zero, range, wildcard and named-profession forms are
 * unchanged.
 */
class MobPlusSignedSkinProfessionContractTest {

    private static MobRuleList.Entry onlyEntry(String text) {
        MobRuleList list = MobRuleList.parse(McPatcherProperties.parse(text));
        assertEquals(1, list.entries().size(), text);
        return list.entries().get(0);
    }

    @Test
    void plusSignedSkinTokenAndRangeEndRefuseTheEntry() {
        assertTrue(onlyEntry("skins.1=+5\n").neverMatches());
        assertTrue(onlyEntry("skins.1=+1-+3\n").neverMatches());
        assertTrue(onlyEntry("skins.1=1-+3\n").neverMatches());
        assertTrue(onlyEntry("skins.1=5 +6\n").neverMatches());
    }

    @Test
    void plusSignedAndSignedZeroProfessionRefuseTheEntry() {
        assertTrue(onlyEntry("skins.1=5\nprofessions.1=+1\n").neverMatches());
        assertTrue(onlyEntry("skins.1=5\nprofessions.1=-0\n").neverMatches());
    }

    @Test
    void plusSignedEntryIndexRefusesTheEntryItNames() {
        MobRuleList.Entry entry = onlyEntry("skins.+1=5\n");
        assertEquals(1, entry.index());
        assertTrue(entry.neverMatches());
        assertTrue(onlyEntry("skins.-0=5\n").neverMatches());
    }

    @Test
    void validNeighbourFormsAreUnchanged() {
        MobRuleList.Entry plain = onlyEntry("skins.1=5\nprofessions.1=1\n");
        assertFalse(plain.neverMatches());
        assertEquals(List.of(5), plain.skins());
        assertEquals(Set.of(1), plain.professions());

        MobRuleList.Entry leadingZero = onlyEntry("skins.01=05\nprofessions.01=01\n");
        assertFalse(leadingZero.neverMatches());
        assertEquals(1, leadingZero.index());
        assertEquals(List.of(5), leadingZero.skins());
        assertEquals(Set.of(1), leadingZero.professions());

        MobRuleList.Entry range = onlyEntry("skins.1=1-3\nprofessions.1=farmer\n");
        assertFalse(range.neverMatches());
        assertEquals(List.of(1, 2, 3), range.skins());
        assertEquals(Set.of(0), range.professions());

        MobRuleList.Entry zeroProfession = onlyEntry("skins.1=5\nprofessions.1=0\n");
        assertFalse(zeroProfession.neverMatches());
        assertEquals(Set.of(0), zeroProfession.professions());
    }
}
