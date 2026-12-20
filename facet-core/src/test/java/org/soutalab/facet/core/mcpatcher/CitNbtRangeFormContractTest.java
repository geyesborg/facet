package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code range:} conditions (issue #2641): a
 * space-delimited list of plain integers and {@code X-Y} ranges.
 * Every case runs the production refusal check or matcher and judges
 * by what they return; the neighbours pin that plain matching is
 * unchanged, non-integral tags never match, malformed ranges refuse,
 * and the still-unimplemented forms stay refused.
 */
class CitNbtRangeFormContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    private static boolean matches(Object value, String condition) {
        return CitMatcher.nbtConditionMatches(Map.of("n", value), "n", condition);
    }

    @Test
    void plainIntegersAndRangesMatchInclusively() {
        assertTrue(matches(5, "range:5"));
        assertTrue(matches(0, "range:0-100"));
        assertTrue(matches(100, "range:0-100"));
        assertFalse(matches(101, "range:0-100"));
        assertFalse(matches(4, "range:5"));
        assertTrue(matches(12, "range:1 2 3 9-15 4"), "list items need not be in order");
        assertFalse(matches(8, "range:1 2 3 9-15 4"));
    }

    @Test
    void openUpperBoundMeans65535() {
        assertTrue(matches(5, "range:5-"));
        assertTrue(matches(65535, "range:5-"));
        assertFalse(matches(65536, "range:5-"));
        assertFalse(matches(4, "range:5-"));
    }

    @Test
    void negativeBoundsAreParenthesised() {
        assertTrue(matches(-7, "range:(-9)-(-5)"));
        assertTrue(matches(-9, "range:(-9)-(-5)"));
        assertTrue(matches(-5, "range:(-9)-(-5)"));
        assertFalse(matches(-4, "range:(-9)-(-5)"));
        assertTrue(matches(0, "range:(-9)-5"));
        assertTrue(matches(-5, "range:-5"), "a leading - alone is a plain negative");
        assertFalse(matches(5, "range:-5"));
    }

    @Test
    void longValuesMatchWithoutDoubleRounding() {
        assertTrue(matches(9007199254740993L, "range:9007199254740993"));
        assertFalse(matches(9007199254740993L, "range:9007199254740992"));
        assertTrue(matches((byte) 3, "range:1-5"));
        assertTrue(matches((short) 3, "range:1-5"));
    }

    @Test
    void listWildcardStillApplies() {
        Map<String, Object> nbt = Map.of("ench", List.of(Map.of("lvl", 2), Map.of("lvl", 5)));
        assertTrue(CitMatcher.nbtConditionMatches(nbt, "ench.*.lvl", "range:3-5"));
        assertFalse(CitMatcher.nbtConditionMatches(nbt, "ench.*.lvl", "range:6-9"));
    }

    @Test
    void negatedFormInverts() {
        assertFalse(matches(5, "!range:0-100"));
        assertTrue(matches(101, "!range:0-100"));
    }

    @Test
    void nonIntegralTagsNeverMatch() {
        assertFalse(matches(5.0f, "range:0-100"), "float tags are not truncated to int");
        assertFalse(matches(5.9d, "range:0-100"));
        assertFalse(matches("5", "range:0-100"), "string tags are not parsed as numbers");
    }

    @Test
    void rulesUsingTheFormAreAccepted() {
        assertNull(CitRule.refusal(props(ARMOR + "nbt.CustomModelData=range:0-100\n")));
        assertNull(CitRule.refusal(props(ARMOR + "nbt.n=!range:(-9)-(-5) 5-\n")));
    }

    @Test
    void malformedRangesAreRefused() {
        for (String form : new String[]{"range:", "range:-", "range:abc", "range:1-2-3",
                "range:5-3", "range:-9--5", "range:1.5-3", "range:99999999999999999999"}) {
            String reason = CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n"));
            assertTrue(reason != null && reason.contains("invalid range"),
                    form + " -> " + reason);
            assertFalse(matches(5, form));
            assertFalse(matches(5, "!" + form),
                    "a negated bad range must not turn into match-all: " + form);
        }
    }

    @Test
    void plainAndPatternFormsAreUnchanged() {
        assertTrue(matches(42, "42"));
        assertFalse(matches(42, "43"));
        assertTrue(CitMatcher.nbtConditionMatches(Map.of("n", "Excalibur"), "n", "pattern:*Excal*"));
    }

    @Test
    void stillUnimplementedFormsStayRefused() {
        for (String form : new String[]{"exists:true", "raw:x"}) {
            String reason = CitRule.refusal(props(ARMOR + "nbt.n=" + form + "\n"));
            assertTrue(reason != null && reason.contains("not supported"),
                    form + " -> " + reason);
        }
    }
}
