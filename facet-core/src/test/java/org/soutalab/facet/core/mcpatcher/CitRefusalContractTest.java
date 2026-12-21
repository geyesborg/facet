package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A CIT rule Facet cannot honor exactly is refused whole instead of matching more than its
 * file says or silently doing nothing. Every case runs the production parser, the scanner
 * or the matcher and judges by what they return.
 */
class CitRefusalContractTest {

    private static final String ARMOR = "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    private static CitItemView chest(int damage, int maxDamage) {
        return new CitItemView("minecraft:diamond_chestplate", damage, maxDamage, 1, Map.of(), Map.of());
    }

    private static McPatcherPackScanner.Result scan(String name, String text) throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/cit/" + name + ".properties", text.getBytes(StandardCharsets.UTF_8));
        return McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
    }

    private static void assertRefused(String text, String reasonPart) throws IOException {
        String reason = CitRule.refusal(props(text));
        assertNotNull(reason, "must be refused: " + text);
        assertTrue(reason.contains(reasonPart), reason);
        McPatcherPackScanner.Result result = scan("rule", text);
        assertTrue(result.index().citRules().isEmpty(), "a refused rule is not installed: " + text);
        assertEquals(1, result.skipped().size());
        assertEquals(reason, result.refusals().get(result.skipped().get(0)));
    }

    // 1. damage

    @Test
    void damagePercentRangeIsParsedNotWidened() {
        CitRule rule = CitRule.parse(props(ARMOR + "damage=0-50%\n"), "r");
        assertNull(CitRule.refusal(props(ARMOR + "damage=0-50%\n")));
        assertTrue(rule.damagePercent());
        assertTrue(CitMatcher.matches(rule, chest(100, 400)), "25% matches 0-50%");
        assertFalse(CitMatcher.matches(rule, chest(300, 400)), "75% must not match 0-50%");
    }

    @Test
    void damageGarbageIsRefused() throws IOException {
        // damage=/stackSize= lists are era grammar and install
        // (CitDamageStackListContractTest); garbage still refuses whole.
        assertRefused(ARMOR + "damage=abc\n", "damage=");
        assertRefused(ARMOR + "damage=1 abc 5-7\n", "damage=");
        assertRefused(ARMOR + "stackSize=1 two 4\n", "stackSize=");
        assertRefused(ARMOR + "damage=10-20 50%\n", "damage=");
        assertRefused(ARMOR + "stackSize=two\n", "stackSize=");
        assertRefused(ARMOR + "damageMask=0xZZ\n", "damageMask=");
    }

    @Test
    void plainDamageRangesStillWork() throws IOException {
        assertNull(CitRule.refusal(props(ARMOR + "damage=10-20\nstackSize=2-\ndamageMask=0x0F\n")));
        assertEquals(1, scan("ok", ARMOR + "damage=100-\n").index().citRules().size());
        assertTrue(scan("ok", ARMOR + "damage=100-\n").refusals().isEmpty());
    }

    // 2. items

    @Test
    void missingItemsIsRefusedNotMatchAll() throws IOException {
        assertRefused("type=armor\ntexture=diamond\n", "items=");
        // What the old parser did with it: a rule that matched every item.
        CitRule old = CitRule.parse(props("type=armor\ntexture=diamond\n"), "r");
        assertTrue(CitMatcher.matches(old, chest(0, 400)), "the broadening this refusal prevents");
    }

    // 3. enchantments

    @Test
    void anOverwideEnchantmentRangeInstallsAsAnIntervalNotMatchAll() throws IOException {
        // Overspan ranges are stored as intervals and matched by membership
        // (CitOverspanEnchantmentRangeContractTest), not refused or dropped.
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentIDs=0-100000\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentLevels=1-70000\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentLevels=70000-1\n")));
        // the cap itself, a narrow range and the open-ended levels form still load
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentIDs=0-65536\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentLevels=1-5\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentLevels=2-\n")));
    }

    @Test
    void impossibleNumericConditionsAreRefusedWithAReason() throws IOException {
        assertRefused(ARMOR + "damage=-1\n", "damage=-1 is below 0");
        assertRefused(ARMOR + "damage=-3-5\n", "below 0");
        assertRefused(ARMOR + "damage=101%\n", "outside 0-100");
        assertRefused(ARMOR + "damage=50-150%\n", "outside 0-100");
        assertRefused(ARMOR + "damage=200\ndamagePercentage=true\n", "outside 0-100");
        assertRefused(ARMOR + "stackSize=0\n", "stackSize=0 is below 1");
        assertRefused(ARMOR + "stackSize=-2-4\n", "below 1");
        assertRefused(ARMOR + "enchantmentIDs=-1\n", "enchantmentIDs token -1 is below 0");
        assertRefused(ARMOR + "enchantmentIDs=16 -3\n", "enchantmentIDs token -3");
        assertRefused(ARMOR + "enchantmentLevels=0\n", "enchantmentLevels token 0 is below 1");
        assertRefused(ARMOR + "enchantmentLevels=0-3\n", "below 1");
    }

    @Test
    void theBoundaryValuesOfThoseConditionsStillInstall() {
        assertNull(CitRule.refusal(props(ARMOR + "damage=0\n")));
        assertNull(CitRule.refusal(props(ARMOR + "damage=0-100%\n")));
        assertNull(CitRule.refusal(props(ARMOR + "damage=100%\n")));
        assertNull(CitRule.refusal(props(ARMOR + "damage=500\n")), "a plain damage past 100 is a raw value");
        assertNull(CitRule.refusal(props(ARMOR + "damage=10-\n")));
        assertNull(CitRule.refusal(props(ARMOR + "stackSize=1\n")));
        assertNull(CitRule.refusal(props(ARMOR + "stackSize=1-64\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentIDs=0\n")), "id 0 (protection) is valid");
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentIDs=0-16\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentLevels=1\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentLevels=1-5\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentLevels=2-\n")));
    }

    @Test
    void enchantmentNamesInstallAndUnknownNamesAreRefusedNotDropped() throws IOException {
        // enchantments= is the primary era name list and enchantmentIDs its
        // legacy alias (names allowed there too); both map onto the id
        // matcher (CitEnchantmentNamesContractTest).
        assertNull(CitRule.refusal(props(ARMOR + "enchantments=minecraft:protection\n")));
        assertNull(CitRule.refusal(props(ARMOR + "enchantmentIDs=protection\n")));
        assertRefused(ARMOR + "enchantments=minecraft:warding\n", "minecraft:warding");
        assertRefused(ARMOR + "enchantments=\n", "enchantments=");
        assertRefused(ARMOR + "enchantments=protection\nenchantmentIDs=0\n", "aliases");
    }

    @Test
    void enchantmentIdsStillMatch() throws IOException {
        String text = ARMOR + "enchantmentIDs=0\nenchantmentLevels=2\n";
        assertNull(CitRule.refusal(props(text)));
        CitRule rule = scan("e", text).index().citRules().get(0);
        assertFalse(CitMatcher.matches(rule, chest(0, 400)));
        assertTrue(CitMatcher.matches(rule, new CitItemView("minecraft:diamond_chestplate", 0, 400, 1,
                Map.of(0, 3), Map.of())));
    }

    @Test
    void handConditionIsRefusedNotDropped() throws IOException {
        assertRefused(ARMOR + "hand=off\n", "hand=");
        assertRefused(ARMOR + "hand=main\n", "hand=");
        assertRefused(ARMOR + "hand=garbage\n", "hand=");
        assertRefused(ARMOR + "hand=\n", "hand=");
        CitRule old = CitRule.parse(props(ARMOR + "hand=off\n"), "r");
        assertTrue(CitMatcher.matches(old, chest(0, 400)), "the widening this refusal prevents");
    }

    // 4. nbt

    @Test
    void badNbtRegexIsRefusedAtParseAndCannotThrowAtMatch() throws IOException {
        assertRefused(ARMOR + "nbt.display.Name=regex:[\n", "invalid regex");
        assertRefused(ARMOR + "nbt.display.Name=!regex:(\n", "invalid regex");
        // A rule built by hand with the same pattern, as a caller of the matcher could.
        CitItemView named = new CitItemView("minecraft:diamond_chestplate", 0, 400, 1, Map.of(),
                Map.of("display", Map.of("Name", "x")));
        assertFalse(CitMatcher.nbtConditionMatches(named.nbt(), "display.Name", "regex:["));
        assertFalse(CitMatcher.nbtConditionMatches(named.nbt(), "display.Name", "!regex:["),
                "a negated bad pattern must not turn into match-all");
    }

    @Test
    void unimplementedNbtFormsAreRefused() throws IOException {
        // Scalar raw: is implemented (CitNbtRawFormContractTest);
        // Compound/list bodies are implemented (CitNbtRawCompoundListContractTest);
        // malformed typed-array bodies and raw:range:/exists: combos
        // stay refused (valid typed arrays are F62).
        for (String form : List.of("raw:[B;999]", "!raw:[I;1b]", "raw:range:1-5",
                "raw:exists:true")) {
            assertRefused(ARMOR + "nbt.display.Name=" + form + "\n", "raw");
        }
        assertRefused(ARMOR + "components.custom_name=x\n", "components.custom_name");
    }

    @Test
    void supportedNbtFormsStayAccepted() {
        assertNull(CitRule.refusal(props(ARMOR + "nbt.display.Name=pattern:*Excal*\n"
                + "nbt.a.b=regex:^[0-9]+$\nnbt.c=!plain\n")));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "42"), "n", "regex:^[0-9]+$"));
    }

    // 5. types

    @Test
    void typesOtherThanArmorAreRefusedWithAReason() throws IOException {
        assertRefused("type=item\nitems=minecraft:stick\ntexture=x\n", "type=item");
        assertRefused("items=minecraft:stick\ntexture=x\n", "type=item");
        assertRefused("type=enchantment\ntexture=x\n", "type=enchantment");
        assertRefused("type=elytra\nitems=minecraft:elytra\ntexture=x\n", "type=elytra");
        assertRefused("type=banana\nitems=minecraft:stick\ntexture=x\n", "type=banana");
    }

    @Test
    void armorWithOnlyNamedLayerSheetsInstalls() throws IOException {
        String text = "type=armor\nitems=minecraft:diamond_chestplate\ntexture.diamond_layer_1=a\n";
        assertNull(CitRule.refusal(props(text)));
        assertEquals(1, scan("named", text).index().citRules().size());
        assertRefused("type=armor\nitems=minecraft:diamond_chestplate\n", "texture=");
    }

    @Test
    void oneRefusedRuleDoesNotDropItsNeighbours() throws IOException {
        Map<String, byte[]> pack = new HashMap<>();
        pack.put("assets/minecraft/optifine/cit/a_bad.properties",
                "type=item\nitems=minecraft:stick\n".getBytes(StandardCharsets.UTF_8));
        pack.put("assets/minecraft/optifine/cit/b_good.properties",
                ARMOR.getBytes(StandardCharsets.UTF_8));
        McPatcherPackScanner.Result r = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack));
        assertEquals(1, r.index().citRules().size());
        assertEquals("assets/minecraft/optifine/cit/b_good.properties", r.index().citRules().get(0).sourceName());
        assertEquals(List.of("assets/minecraft/optifine/cit/a_bad.properties"), r.skipped());
    }

    // 6. unknown keys

    @Test
    void unknownConditionKeysAreRefusedNamingTheKey() throws IOException {
        // The singular typo used to install and match unenchanted chestplates.
        assertRefused(ARMOR + "enchantmentID=16\n", "enchantmentID=");
        assertRefused(ARMOR + "damagePercent=50\n", "damagePercent=");
        assertRefused(ARMOR + "nbt=display.Name\n", "nbt=");
        assertRefused(ARMOR + "texture.diamond=a\n", "texture.diamond=");
        CitRule old = CitRule.parse(props(ARMOR + "enchantmentID=16\n"), "r");
        assertTrue(CitMatcher.matches(old, chest(0, 400)), "the widening this refusal prevents");
    }

    @Test
    void everyHonouredKeyStillInstalls() throws IOException {
        // model= is not honoured yet: it refuses by name (#2770,
        // CitModelRefusalContractTest) until the type=item seat lands.
        String text = ARMOR
                + "damage=10-20\ndamagePercentage=true\ndamageMask=0x0F\nstackSize=1-2\n"
                + "enchantmentIDs=0 16\nenchantmentLevels=1-3\nweight=7\n"
                + "nbt.display.Name=pattern:*Excal*\n";
        assertNull(CitRule.refusal(props(text)));
        assertEquals(1, scan("ok", text).index().citRules().size());
    }
}
