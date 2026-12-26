package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.ConstDirectiveParser.ConstDirective;

/**
 * {@code isWord} copied the whole const-directive key with
 * {@code toCharArray()} on every parse just to walk it once. The scan
 * now reads the key in place; the ruling is unchanged: a key mints a
 * directive exactly when it is non-empty and every character is an
 * ASCII letter, digit or underscore (digit-first keys included, as
 * before), and any other character anywhere in the key refuses it.
 */
class ConstDirectiveKeyWordScanContractTest {

    /** The old ruling, restated as the oracle. */
    private static boolean oldIsWord(String text) {
        if (text.isEmpty()) {
            return false;
        }
        for (char character : text.toCharArray()) {
            boolean asciiWord = character >= '0' && character <= '9'
                    || character >= 'a' && character <= 'z'
                    || character >= 'A' && character <= 'Z'
                    || character == '_';
            if (!asciiWord) {
                return false;
            }
        }
        return true;
    }

    private static List<String> keys(String source) {
        return ConstDirectiveParser.findDirectives(source).stream().map(ConstDirective::getKey).toList();
    }

    @Test
    void keySpellingsRuleExactlyAsTheCopyingScanDid() {
        String[] spellings = {
                "a", "Z", "_", "0", "9lives", "_QUALITY2", "shadowMapResolution",
                "a1_B2", "ALL_CAPS_123", "x".repeat(64),
                "a-b", "-a", "a-", "a.b", "a$b", "$a", "a b", "a+b", "a/b",
                "a\\b", "a:b", "a@b", "a#b", "a~b", "a!b", "a?b", "a*b",
                "éclair", "BLOOM２", "ＳＨＡＤＯＷ", "aé", "é",
                "a\uD83D\uDE00b", "\uD83D\uDE00", "a\u00A0b", "a\u2003b",
        };
        for (String key : spellings) {
            List<String> expected = oldIsWord(key) ? List.of(key) : List.of();
            assertEquals(expected, keys("const int " + key + " = 1;\n"),
                    "key spelling: " + key);
        }
    }

    @Test
    void refusedKeyDoesNotHideALaterDirective() {
        assertEquals(List.of("good"), keys("const int a-b = 1;\nconst int good = 2;\n"));
        assertEquals(List.of("good"), keys("const int é = 1; const int good = 2;\n"));
    }
}
