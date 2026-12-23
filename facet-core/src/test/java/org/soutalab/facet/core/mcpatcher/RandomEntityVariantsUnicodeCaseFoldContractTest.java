package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Contract tests for Unicode case-fold Random Entities extension and
 * fallback-suffix spellings: the {@code .properties} extension and the
 * auxiliary suffixes ({@code _eyes}, {@code _shooting}, ...) are fixed
 * ASCII words recognised in any ASCII case, but
 * {@code regionMatches(ignoreCase)} also folds Unicode case, so a
 * dotless-i {@code zombie.propert\u0131es} or long-s
 * {@code zombie.propertie\u017f} resolved as the known extension
 * instead of staying dead like any other mistyped name. Matching is
 * ASCII-only; {@code .png} and the fallback suffixes have no Unicode
 * fold and move for parity (their fold spellings stay dead).
 */
class RandomEntityVariantsUnicodeCaseFoldContractTest {

    private static final String DIR = "assets/minecraft/optifine/random/entity/zombie/";

    @Test
    void unicodeFoldExtensionAndSuffixSpellingsStayDead() {
        assertNull(RandomEntityVariants.fallbackPropertiesPath(
                DIR + "zombie_eyes.propert\u0131es"), "dotless-i extension stays dead");
        assertNull(RandomEntityVariants.fallbackPropertiesPath(
                DIR + "zombie_eyes.propertie\u017f"), "long-s extension stays dead");
        assertNull(RandomEntityVariants.fallbackPropertiesPath(
                DIR + "zombie_eye\u017f.properties"), "long-s suffix stays dead");
        assertNull(RandomEntityVariants.fallbackPropertiesPath(
                DIR + "zombie_shoot\u0131ng.properties"), "dotless-i suffix stays dead");
        assertNull(RandomEntityVariants.resolvePropertiesPath(
                DIR + "zombie_eye\u017f.properties",
                Set.of(DIR + "zombie.properties")::contains),
                "fold suffix does not fall back to the parent rules");
        assertEquals(DIR + "zombie.propert\u0131es",
                RandomEntityVariants.canonicalPropertiesPath(DIR + "zombie.propert\u0131es"),
                "fold extension is not canonicalised");
    }

    @Test
    void asciiSpellingsInAnyCaseStillResolve() {
        assertEquals(DIR + "zombie.properties",
                RandomEntityVariants.fallbackPropertiesPath(DIR + "zombie_eyes.properties"));
        assertEquals(DIR + "zombie.PROPERTIES",
                RandomEntityVariants.fallbackPropertiesPath(DIR + "zombie_EYES.PROPERTIES"));
        assertEquals(DIR + "zombie.Properties",
                RandomEntityVariants.fallbackPropertiesPath(DIR + "zombie_Eyes.Properties"));
        assertEquals(DIR + "zombie.PROPERTIES",
                RandomEntityVariants.resolvePropertiesPath(DIR + "zombie.properties",
                        Set.of(DIR + "zombie.PROPERTIES")::contains));
        assertEquals(List.of(DIR + "zombie.png", DIR + "zombie2.PNG"),
                RandomEntityVariants.enumerate(DIR + "zombie.png",
                        Set.of(DIR + "zombie2.PNG")::contains));
    }
}
