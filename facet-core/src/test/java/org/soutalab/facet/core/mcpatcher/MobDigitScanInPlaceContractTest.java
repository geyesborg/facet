package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Entry indices, skin/weight tokens and height ends in
 * {@code MobRuleList} are plain ASCII digits (a negative height end
 * only as {@code -N}), validated by an in-place scan instead of a
 * {@code chars().allMatch} stream per token at pack load. The scan
 * keeps the stream check's verdicts exactly: plus-signed, signed-zero,
 * Unicode-digit and overflowing tokens still refuse, plain and
 * negative forms still land.
 */
class MobDigitScanInPlaceContractTest {

    private static MobRuleList.Entry entry(String props) throws IOException {
        return MobRuleList.parse(McPatcherProperties.parse(props)).entries().get(0);
    }

    @Test
    void plainIndexSkinWeightAndHeightFormsUnchanged() throws IOException {
        MobRuleList.Entry e = entry(
                "skins.1=1 2-3\nweights.1=3 4 0\nheights.1=-10-20\n");
        assertFalse(e.neverMatches());
        assertEquals(List.of(1, 2, 3), e.skins());
        assertEquals(List.of(3, 4, 0), e.weights());
        assertTrue(e.matchesHeight(-10));
        assertTrue(e.matchesHeight(20));
        assertFalse(e.matchesHeight(21));
    }

    @Test
    void garbledDigitTokensStillRefuse() throws IOException {
        assertTrue(entry("skins.1=1\nweights.1=+3\n").neverMatches());
        assertTrue(entry("skins.1=1\nweights.1=\u0663\n").neverMatches(),
                "an Arabic-Indic digit is not an ASCII digit");
        assertTrue(entry("skins.1=1\nheights.1=+64\n").neverMatches());
        assertTrue(entry("skins.1=1\nheights.1=-00\n").neverMatches());
        assertTrue(entry("skins.1=1\nheights.1=-\n").neverMatches());
        assertTrue(entry("skins.+1=1\n").neverMatches());
    }

    @Test
    void overflowAndLegacyBoundsUnchanged() throws IOException {
        assertTrue(entry("skins.1=2147483648\n").neverMatches());
        MobRuleList.Entry e = entry(
                "skins.1=1\nminHeight.1=-64\nmaxHeight.1=64\n");
        assertFalse(e.neverMatches());
        assertTrue(e.matchesHeight(-64));
        assertFalse(e.matchesHeight(65));
    }
}
