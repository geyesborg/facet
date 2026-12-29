package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for the Random Entities {@code colors.N} /
 * {@code collarColors.N} condition (#5862 slice 1b): dye-colour
 * names evaluated against the entity's live fleece/collar colour id
 * ({@code EnumDyeColor} metadata). On the original code every
 * {@code colors.N} entry was retained never-matching with an
 * unsupported-key diagnostic, so the applied-condition assertions
 * below fail there.
 */
class MobColorConditionContractTest {

    // EnumDyeColor metadata ids, written as literals independent of
    // the parser table they check.
    private static final int WHITE = 0;
    private static final int LIGHT_BLUE = 3;
    private static final int PINK = 6;
    private static final int LIGHT_GRAY = 8;
    private static final int RED = 14;
    private static final int BLACK = 15;

    private static MobRuleList parse(String props) {
        return MobRuleList.parse(McPatcherProperties.parse(props));
    }

    private static String resolve(MobRuleList rules, Integer color) {
        return RandomEntityResolver.resolveWithSeed(
                0, "base.png", List.of("base.png", "v2.png", "v3.png"), rules,
                0, 64, 0, "minecraft:plains", false, null, null, color);
    }

    @Test
    void colorGatesTheEntry() {
        MobRuleList rules = parse("skins.1=2\ncolors.1=pink magenta purple\nskins.2=3\n");
        assertFalse(rules.entries().get(0).neverMatches());
        assertTrue(rules.diagnostics().isEmpty(), () -> "diagnostics: " + rules.diagnostics());
        assertEquals(Set.of(PINK, 2, 10), rules.entries().get(0).colors());
        assertEquals("v2.png", resolve(rules, PINK));
        assertEquals("v3.png", resolve(rules, RED), "a different colour falls through");
        assertEquals("v3.png", resolve(rules, null), "a colourless mob never matches");
    }

    @Test
    void allSixteenDyeNamesAndBothRenamedSpellings() {
        MobRuleList doc = parse("skins.1=2\ncolors.1=white orange magenta light_blue yellow lime"
                + " pink gray light_gray cyan purple blue brown green red black\nskins.2=3\n");
        assertEquals(Set.of(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15),
                doc.entries().get(0).colors());
        MobRuleList era = parse("skins.1=2\ncolors.1=lightBlue silver\nskins.2=3\n");
        assertEquals(Set.of(LIGHT_BLUE, LIGHT_GRAY), era.entries().get(0).colors());
        assertEquals("v2.png", resolve(era, LIGHT_GRAY));
        assertEquals("v2.png", resolve(parse("skins.1=2\nCOLORS.1=PINK\nskins.2=3\n"), PINK),
                "ASCII case folds on prefix and token");
        assertEquals(WHITE, parse("skins.1=2\ncolors.1=white\n").entries().get(0)
                .colors().iterator().next());
        assertEquals(BLACK, parse("skins.1=2\ncolors.1=black\n").entries().get(0)
                .colors().iterator().next());
    }

    @Test
    void legacyCollarColorsIsTheSameSeat() {
        MobRuleList rules = parse("skins.1=2\ncollarColors.1=red\nskins.2=3\n");
        assertFalse(rules.entries().get(0).neverMatches());
        assertEquals("v2.png", resolve(rules, RED));
        assertEquals("v3.png", resolve(rules, PINK));
        // Both spellings on one entry are ambiguous in either order:
        // neither unions nor silently wins.
        for (String props : List.of(
                "skins.1=2\ncolors.1=red\ncollarColors.1=pink\nskins.2=3\n",
                "skins.1=2\ncollarColors.1=pink\ncolors.1=red\nskins.2=3\n",
                "skins.1=2\nCOLORS.1=red\ncollarColors.01=pink\nskins.2=3\n")) {
            MobRuleList dup = parse(props);
            assertTrue(dup.entries().get(0).neverMatches(), props);
            assertEquals("v3.png", resolve(dup, RED), props);
            assertEquals("v3.png", resolve(dup, PINK), props);
        }
    }

    @Test
    void badTokensRefuseWholeEntryByName() {
        for (String value : List.of("", "chartreuse", "pink chartreuse", "14", "!red",
                "lightbluex", "grey", "p\u0131nk")) {
            String props = "skins.1=2\ncolors.1=" + value + "\nskins.2=3\n";
            MobRuleList rules = parse(props);
            assertTrue(rules.entries().get(0).neverMatches(), props);
            assertEquals(1, rules.diagnostics().size(), props);
            assertTrue(rules.diagnostics().get(0).startsWith("entry .1 never matches: 'colors.1' "),
                    () -> props + " -> " + rules.diagnostics());
            assertEquals("v3.png", resolve(rules, PINK), props);
        }
        MobRuleList legacy = parse("skins.1=2\ncollarColors.1=chartreuse\nskins.2=3\n");
        assertTrue(legacy.diagnostics().get(0).contains("'collarColors.1'"),
                () -> "diagnostics: " + legacy.diagnostics());
    }

    @Test
    void caseVariantAndLeadingZeroSpellings() {
        assertEquals("v2.png", resolve(parse("skins.1=2\ncolors.01=pink\nskins.2=3\n"), PINK));
        for (String props : List.of(
                "skins.1=2\ncolors.1=pink\ncolors.01=red\nskins.2=3\n",
                "skins.1=2\ncolors.01=red\ncolors.1=pink\nskins.2=3\n")) {
            MobRuleList dup = parse(props);
            assertTrue(dup.entries().get(0).neverMatches(), props);
            assertEquals("v3.png", resolve(dup, PINK), props);
        }
    }

    @Test
    void shorthandRoutesNeverMatchColorEntries() {
        MobRuleList rules = parse("skins.1=2\ncolors.1=pink\nskins.2=3\n");
        // Colour-unknown is not colourless: every legacy overload
        // skips the colour entry instead of matching it.
        assertEquals("v3.png", RandomEntityResolver.resolveWithSeed(
                0, "base.png", List.of("base.png", "v2.png", "v3.png"), rules,
                0, 64, 0, "minecraft:plains", false, null, null));
        assertEquals("v3.png", RandomEntityResolver.resolveWithSeed(
                0, "base.png", List.of("base.png", "v2.png", "v3.png"), rules,
                0, 64, 0, "minecraft:plains", false, null));
        assertEquals("v3.png", RandomEntityResolver.resolve(
                0L, "base.png", List.of("base.png", "v2.png", "v3.png"), rules,
                0, 64, 0, "minecraft:plains", false, null, null));
        assertFalse(rules.entries().get(0).matches("minecraft:plains", 64, false, null, null));
        assertFalse(rules.entries().get(0).matches("minecraft:plains", 64, false, null));
        assertTrue(rules.entries().get(0).matches("minecraft:plains", 64, false, null, null, PINK));
        assertFalse(rules.entries().get(0).matches("minecraft:plains", 64, false, null, null, null));
    }

    @Test
    void colorCombinesWithOtherConditions() {
        MobRuleList rules = parse(
                "skins.1=2\ncolors.1=pink\nname.1=Bob\nbiomes.1=desert\nbaby.1=true\nskins.2=3\n");
        assertTrue(rules.entries().get(0).matches("minecraft:desert", 64, true, null, "Bob", PINK));
        assertFalse(rules.entries().get(0).matches("minecraft:desert", 64, true, null, "Bob", RED));
        assertFalse(rules.entries().get(0).matches("minecraft:plains", 64, true, null, "Bob", PINK));
    }

    @Test
    void neighbouringKeysStillFailClosed() {
        for (String condition : List.of(
                "health.1=50", "moonPhase.1=0", "dayTime.1=1000", "weather.1=rain",
                "nbt.1.display.Name=Bob")) {
            MobRuleList rules = parse("skins.1=2\ncolors.1=pink\n" + condition + "\nskins.2=3\n");
            assertTrue(rules.entries().get(0).neverMatches(), condition);
            assertEquals("v3.png", resolve(rules, PINK), condition);
        }
    }
}
