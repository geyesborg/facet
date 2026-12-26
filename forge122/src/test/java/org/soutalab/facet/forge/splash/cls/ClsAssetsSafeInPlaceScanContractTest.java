package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Splash asset path checks scan the {@code /}-separated segments in
 * place instead of splitting the path into an array of substrings and
 * opening a char stream per segment. The rulings are unchanged: empty
 * or ASCII-blank segments, {@code .} and {@code ..}, backslashes,
 * colons, ISO control characters and over-long paths reject, while
 * Unicode whitespace stays a literal segment.
 */
class ClsAssetsSafeInPlaceScanContractTest {

    private static final Pattern PATH_SEPARATOR = Pattern.compile("/");

    /** The previous split-and-stream implementation, as an oracle. */
    private static boolean oracle(String path) {
        if (path.length() > 512 || path.indexOf('\\') >= 0 || path.indexOf(':') >= 0) return false;
        for (String part : PATH_SEPARATOR.split(path, -1)) {
            if (asciiBlank(part) || part.equals(".") || part.equals("..")
                    || part.chars().anyMatch(Character::isISOControl)) {
                return false;
            }
        }
        return true;
    }

    private static boolean asciiBlank(String part) {
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c != ' ' && c != '\t' && c != '\n' && c != '\u000b' && c != '\f' && c != '\r') return false;
        }
        return true;
    }

    @Test
    void canonicalAndInvalidPathsAreUnchanged() {
        for (String path : List.of(
                "textures/font/ascii.png", "a/b.png", "a-b_c.d/e.png",
                "\u2003", "a/\u2003/b.png", "a/\u3000/b.png", ".../a.png", ".a/b.png")) {
            assertTrue(ClsAssets.safe(path), path);
        }
        for (String path : List.of(
                "", "/a.png", "a.png/", "a//b.png", "a/./b.png", "a/../b.png",
                ".", "..", "a/ /b.png", "a/\t/b.png", "a\\b.png", "a:b.png",
                "a/\u001c/b.png", "a/\u007f/b.png")) {
            assertFalse(ClsAssets.safe(path), path);
        }
        assertTrue(ClsAssets.safe("a".repeat(512)));
        assertFalse(ClsAssets.safe("a".repeat(513)));
    }

    @Test
    void matchesSplitOracleOnShortPaths() {
        char[] alphabet = {'a', '/', '.', ' ', '\\', ':', '\t', '\u001c', '\u2003'};
        StringBuilder path = new StringBuilder();
        check(path, alphabet, 4);
    }

    private static void check(StringBuilder path, char[] alphabet, int depth) {
        String value = path.toString();
        assertEquals(oracle(value), ClsAssets.safe(value), value);
        if (depth == 0) return;
        for (char c : alphabet) {
            path.append(c);
            check(path, alphabet, depth - 1);
            path.setLength(path.length() - 1);
        }
    }
}
