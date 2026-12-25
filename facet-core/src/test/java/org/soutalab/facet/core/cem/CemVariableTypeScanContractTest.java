package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * Contract tests for the in-place variable-name scan: the model
 * parser resolves every animation target through
 * {@link CemVariableType#parse}, which used to lower-case the name
 * into a copy before switching on it. The keys are fixed ASCII
 * pairs recognised in any ASCII case; no Unicode fold ever landed
 * on one (a long-s spelling stays a long s under
 * {@code toLowerCase}, the Kelvin sign folds to k, which no key
 * contains), so lookalikes stay unknown exactly as before.
 */
class CemVariableTypeScanContractTest {

    @Test
    void everyKeyResolvesInAnyAsciiCase() {
        for (CemVariableType type : CemVariableType.values()) {
            String key = type.key();
            assertEquals(type, CemVariableType.parse(key), key);
            assertEquals(type, CemVariableType.parse(key.toUpperCase(
                    java.util.Locale.ROOT)), key);
            assertEquals(type, CemVariableType.parse(
                    Character.toUpperCase(key.charAt(0)) + key.substring(1)), key);
            assertEquals(type, CemVariableType.parse(
                    key.charAt(0) + key.substring(1).toUpperCase(
                            java.util.Locale.ROOT)), key);
        }
    }

    @Test
    void unknownPairsStayUnknown() {
        assertNull(CemVariableType.parse("zz"));
        assertNull(CemVariableType.parse("tq"));
        assertNull(CemVariableType.parse("aa"));
        assertNull(CemVariableType.parse("visible"),
                "visible stays absent in the G5 profile");
    }

    @Test
    void wrongLengthsAndNullStayUnknown() {
        assertNull(CemVariableType.parse(null));
        assertNull(CemVariableType.parse(""));
        assertNull(CemVariableType.parse("t"));
        assertNull(CemVariableType.parse("txx"));
        assertNull(CemVariableType.parse(" tx"));
        assertNull(CemVariableType.parse("tx "));
    }

    @Test
    void unicodeLookalikesStayUnknown() {
        // Long s never lower-cased to s, dotted/dotless i never to a
        // key letter, fullwidth letters fold only to fullwidth.
        assertNull(CemVariableType.parse("ſx"));
        assertNull(CemVariableType.parse("sſ"));
        assertNull(CemVariableType.parse("İx"));
        assertNull(CemVariableType.parse("ıx"));
        assertNull(CemVariableType.parse("ｔｘ"));
        assertNull(CemVariableType.parse("ṫx"));
    }

    @Test
    void controlAndSpacePadsStayUnknown() {
        assertNull(CemVariableType.parse("t\u0000"));
        assertNull(CemVariableType.parse("\u0000x"));
        assertNull(CemVariableType.parse("t\u00a0"));
        assertNull(CemVariableType.parse("\u2003x"));
    }
}
