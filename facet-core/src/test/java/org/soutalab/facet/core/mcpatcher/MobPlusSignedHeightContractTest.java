package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

/**
 * Height values in {@code heights.N=}/{@code minHeight.N=}/
 * {@code maxHeight.N=} are plain digits (a negative end only as
 * {@code -N} or {@code (-N)}); a plus-signed or signed-zero value
 * is garbled and refuses the entry like any other unparseable
 * height, instead of landing as the plain form through
 * {@code Integer.parseInt}.
 */
class MobPlusSignedHeightContractTest {

    private static MobRuleList.Entry entry(String heights) throws IOException {
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1\nheights.1=" + heights + "\n"));
        return rules.entries().get(0);
    }

    @Test
    void plusSignedAndSignedZeroSinglesRefuse() throws IOException {
        assertTrue(entry("+64").neverMatches());
        assertTrue(entry("-0").neverMatches());
        assertTrue(entry("(-0)").neverMatches());
        assertFalse(entry("+64").matches(null, 64),
                "garbled heights.1= must not land as the plain 64 form");
    }

    @Test
    void plusSignedAndSignedZeroRangeEndsRefuse() throws IOException {
        assertTrue(entry("+64-+128").neverMatches());
        assertTrue(entry("0-+64").neverMatches());
        assertTrue(entry("-00-5").neverMatches());
        assertTrue(entry("0-16 +32-48").neverMatches(),
                "one garbled token refuses the whole entry");
    }

    @Test
    void plusSignedLegacyBoundsRefuse() throws IOException {
        MobRuleList plusMin = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1\nminHeight.1=+0\nmaxHeight.1=64\n"));
        assertTrue(plusMin.entries().get(0).neverMatches());
        MobRuleList signedZeroMax = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1\nminHeight.1=-64\nmaxHeight.1=-0\n"));
        assertTrue(signedZeroMax.entries().get(0).neverMatches());
    }

    @Test
    void plainNegativeAndLegacyFormsUnchanged() throws IOException {
        assertTrue(entry("64").matches(null, 64));
        assertTrue(entry("0-64").matches(null, 64));
        assertTrue(entry("(-64)-(-1)").matches(null, -64));
        assertTrue(entry("-64-0").matches(null, 0));
        assertFalse(entry("(-64)-(-1)").matches(null, 0));
        MobRuleList rules = MobRuleList.parse(McPatcherProperties.parse(
                "skins.1=1\nminHeight.1=-64\nmaxHeight.1=64\n"));
        assertTrue(rules.entries().get(0).matches(null, 64));
        assertFalse(rules.entries().get(0).neverMatches());
    }
}
