package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code B:use_custom} follows the tree's boolean grammar: {@code 1}/
 * {@code true} on, {@code 0}/{@code false} off, and an unrecognised value
 * keeps the previous setting instead of {@code Boolean.parseBoolean}
 * reading {@code 1} and every typo as off.
 */
class ClsSettingsUseCustomGrammarContractTest {

    @Test
    void oneAndTrueSpellingsEnable() {
        assertTrue(ClsSettings.parse("B:use_custom=1").enabled());
        assertTrue(ClsSettings.parse("B:use_custom=true").enabled());
        assertTrue(ClsSettings.parse("B:use_custom=TRUE").enabled());
        assertTrue(ClsSettings.parse(" B:use_custom = 1 ").enabled());
    }

    @Test
    void zeroAndFalseSpellingsDisable() {
        assertFalse(ClsSettings.parse("B:use_custom=0").enabled());
        assertFalse(ClsSettings.parse("B:use_custom=false").enabled());
        assertFalse(ClsSettings.parse("B:use_custom=False").enabled());
        assertFalse(ClsSettings.parse("\tB:use_custom =\tfalse ").enabled());
    }

    @Test
    void unrecognisedValuesKeepThePreviousSetting() {
        assertTrue(ClsSettings.parse("B:use_custom=yes").enabled());
        assertTrue(ClsSettings.parse("B:use_custom=ture").enabled());
        assertTrue(ClsSettings.parse("B:use_custom=").enabled());
        assertTrue(ClsSettings.parse("B:use_custom=2").enabled());
        assertFalse(ClsSettings.parse("B:use_custom=false\nB:use_custom=garbage").enabled());
        assertTrue(ClsSettings.parse("B:use_custom=0\nB:use_custom=1").enabled());
    }

    @Test
    void unicodePaddedValuesMissLikePaddedKeys() {
        assertTrue(ClsSettings.parse("B:use_custom=\u2003false").enabled());
        assertTrue(ClsSettings.parse("B:use_custom=false\u001c").enabled());
    }
}
