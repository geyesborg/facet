package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The true/false switch spellings are fixed ASCII words recognised in any
 * ASCII case, but {@link DebugProps#parse} matched them with
 * {@code equalsIgnoreCase}, which also folds Unicode case. A long-s
 * {@code fal\\u017fe} therefore disarmed even a default-on switch instead of
 * resolving to the switch default like any other unrecognised value.
 */
class DebugPropsUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldSpellingsResolveToTheDefault() {
        assertTrue(DebugProps.parse("fal\u017fe", true),
                "long-s false is unrecognised, so a default-on switch stays on");
        assertFalse(DebugProps.parse("fal\u017fe", false),
                "long-s false is unrecognised, so a default-off switch stays off");
        assertTrue(DebugProps.parse("FAL\u017fE", true),
                "the fold is refused in any surrounding ASCII case");
        assertTrue(DebugProps.parse(" fal\u017fe ", true),
                "ASCII padding does not rescue the fold");
    }

    @Test
    void asciiSpellingsStillResolve() {
        assertTrue(DebugProps.parse("true", false));
        assertTrue(DebugProps.parse("TRUE", false));
        assertTrue(DebugProps.parse("True", false));
        assertTrue(DebugProps.parse("1", false));
        assertFalse(DebugProps.parse("false", true));
        assertFalse(DebugProps.parse("FALSE", true));
        assertFalse(DebugProps.parse("False", true));
        assertFalse(DebugProps.parse("0", true));
        assertFalse(DebugProps.parse(" false ", true));
    }

    @Test
    void unrecognisedSpellingsStayOnTheDefault() {
        assertTrue(DebugProps.parse(null, true));
        assertFalse(DebugProps.parse("", false));
        assertTrue(DebugProps.parse("yes", true));
        assertFalse(DebugProps.parse("off", false));
    }
}
