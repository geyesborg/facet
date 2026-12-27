package org.soutalab.facet.core.cem;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contract tests for plain CEM JSON strings: a string with no escape
 * and no raw control character (every object key and most values in a
 * .jem/.jpm file) is cut out in one substring instead of being built
 * char by char in a StringBuilder. Escaped strings still decode
 * through the original loop, and raw control characters, invalid
 * escapes, and unterminated strings still refuse exactly as before.
 */
class CemJsonPlainStringContractTest {

    private static String parseString(String json) {
        return ((CemJson.Str) CemJson.parse(json)).value();
    }

    @Test
    void plainStringsUnchanged() {
        assertEquals("", parseString("\"\""));
        assertEquals("model", parseString("\"model\""));
        assertEquals("textures/entity/cow/cow.png",
                parseString("\"textures/entity/cow/cow.png\""));
        // Raw Unicode content is plain: no escape, no control.
        assertEquals("cow\u0662\uff12\u00e9", parseString("\"cow\u0662\uff12\u00e9\""));
        // Keys and values in an object take the same path.
        CemJson.Obj obj = CemJson.parseObject("{\"id\":\"head\",\"texture\":\"cow\"}");
        assertEquals("head", ((CemJson.Str) obj.get("id")).value());
        assertEquals("cow", ((CemJson.Str) obj.get("texture")).value());
    }

    @Test
    void escapedStringsStillDecode() {
        assertEquals("a\nb\"c\\d", parseString("\"a\\nb\\\"c\\\\d\""));
        assertEquals("A\u00e9", parseString("\"\\u0041\\u00e9\""));
        assertEquals("plain prefix\n", parseString("\"plain prefix\\n\""));
    }

    @Test
    void refusalsUnchanged() {
        // Raw control character inside the string.
        assertThrows(CemParseException.class, () -> CemJson.parse("\"a\u0001b\""));
        assertThrows(CemParseException.class, () -> CemJson.parse("\"a\nb\""));
        // Invalid escape and incomplete unicode escape.
        assertThrows(CemParseException.class, () -> CemJson.parse("\"a\\qb\""));
        assertThrows(CemParseException.class, () -> CemJson.parse("\"\\u00g1\""));
        // Unterminated string and unterminated escape.
        assertThrows(CemParseException.class, () -> CemJson.parse("\"abc"));
        assertThrows(CemParseException.class, () -> CemJson.parse("\"abc\\"));
    }
}
