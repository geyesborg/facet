package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A Unicode-whitespace-only path segment is a literal segment that
 * misses, instead of {@code String.isBlank} treating it as blank so
 * the whole splash asset path is rejected as invalid.
 */
class ClsAssetsUnicodeBlankSegmentContractTest {

    @Test
    void unicodeWhitespaceOnlySegmentsAreLiteral() {
        for (String path : List.of(
                "\u2003", "a/\u2003/b.png", "a/\u3000/b.png",
                "\u2003.png", "a\u2003/b.png")) {
            assertTrue(ClsAssets.safe(path), path);
        }
    }

    @Test
    void canonicalAndInvalidPathsAreUnchanged() {
        assertTrue(ClsAssets.safe("textures/font/ascii.png"));
        assertTrue(ClsAssets.safe("a/b.png"));
        assertFalse(ClsAssets.safe(""));
        assertFalse(ClsAssets.safe("a//b.png"));
        assertFalse(ClsAssets.safe("a/ /b.png"));
        assertFalse(ClsAssets.safe("a/\t/b.png"));
        assertFalse(ClsAssets.safe("a/./b.png"));
        assertFalse(ClsAssets.safe("a/../b.png"));
        assertFalse(ClsAssets.safe("a\\b.png"));
        assertFalse(ClsAssets.safe("a:b.png"));
        assertFalse(ClsAssets.safe("a/\u001c/b.png"));
    }
}
