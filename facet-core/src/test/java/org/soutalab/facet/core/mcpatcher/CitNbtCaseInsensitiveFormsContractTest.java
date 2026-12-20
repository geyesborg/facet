package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CIT {@code nbt.*} {@code ipattern:}/{@code iregex:} conditions (issue #2635): the
 * case-insensitive counterparts of {@code pattern:}/{@code regex:}. Every case runs the
 * production refusal check or matcher and judges by what they return; the neighbours pin
 * that the plain forms stay case-sensitive and the still-unimplemented forms stay refused.
 */
class CitNbtCaseInsensitiveFormsContractTest {

    private static final String ARMOR =
            "type=armor\nitems=minecraft:diamond_chestplate\ntexture=diamond\n";

    private static McPatcherProperties props(String text) {
        return McPatcherProperties.parse(text);
    }

    private static boolean matches(String value, String condition) {
        return CitMatcher.nbtConditionMatches(Map.of("display", Map.of("Name", value)),
                "display.Name", condition);
    }

    @Test
    void ipatternMatchesCaseInsensitively() {
        assertTrue(matches("Excalibur", "ipattern:*excal*"));
        assertTrue(matches("EXCALIBUR", "ipattern:*Excal*"));
        assertTrue(matches("excalibur", "ipattern:EXCAL????"));
        assertFalse(matches("Excalibur", "ipattern:*durandal*"));
        assertFalse(matches("Excalibur", "ipattern:excal"),
                "ipattern is still a full match, not a substring search");
    }

    @Test
    void iregexMatchesCaseInsensitively() {
        assertTrue(matches("Excalibur", "iregex:excal.*"));
        assertTrue(matches("EXCALIBUR", "iregex:Excalibur"));
        assertFalse(matches("Excalibur", "iregex:durandal.*"));
        assertFalse(matches("Excalibur", "iregex:excal"),
                "iregex is still a full match, not a substring search");
    }

    @Test
    void negatedFormsInvert() {
        assertFalse(matches("Excalibur", "!ipattern:*excal*"));
        assertTrue(matches("Durandal", "!ipattern:*excal*"));
        assertFalse(matches("Excalibur", "!iregex:excal.*"));
        assertTrue(matches("Durandal", "!iregex:excal.*"));
    }

    @Test
    void plainFormsStayCaseSensitive() {
        assertFalse(matches("Excalibur", "pattern:*excal*"));
        assertTrue(matches("Excalibur", "pattern:*Excal*"));
        assertFalse(matches("Excalibur", "regex:excal.*"));
        assertTrue(matches("Excalibur", "regex:Excal.*"));
    }

    @Test
    void rulesUsingTheFormsAreAccepted() {
        assertNull(CitRule.refusal(props(ARMOR + "nbt.display.Name=ipattern:*excal*\n")));
        assertNull(CitRule.refusal(props(ARMOR + "nbt.display.Name=!iregex:excal.*\n")));
    }

    @Test
    void invalidIregexIsRefusedLikeInvalidRegex() {
        String reason = CitRule.refusal(props(ARMOR + "nbt.display.Name=iregex:[\n"));
        assertTrue(reason != null && reason.contains("invalid regex"), String.valueOf(reason));
        assertFalse(matches("x", "iregex:["));
        assertFalse(matches("x", "!iregex:["),
                "a negated bad pattern must not turn into match-all");
    }

    @Test
    void stillUnimplementedFormsStayRefused() {
        for (String form : new String[]{"range:1-5", "exists:true", "raw:x"}) {
            String reason = CitRule.refusal(props(ARMOR + "nbt.display.Name=" + form + "\n"));
            assertTrue(reason != null && reason.contains("not supported"),
                    form + " -> " + reason);
        }
    }
}
