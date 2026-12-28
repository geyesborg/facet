package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * {@code ClsAssets.asciiLower} copied every splash namespace
 * through a {@code StringBuilder}, even the already-lowercase
 * {@code minecraft}/{@code customloadingscreen} spellings that
 * reach it on every asset lookup. It now scans first and returns
 * a name with no ASCII capital as-is; only a name carrying one is
 * copied, into a single char array. Rulings are unchanged:
 * ASCII capitals fold, every other character (Kelvin sign,
 * accented letters, dotted capital I) stays exactly itself.
 */
class ClsAssetsAsciiLowerInPlaceContractTest {

    private static String asciiLower(String text) throws Exception {
        Method method = ClsAssets.class.getDeclaredMethod("asciiLower", String.class);
        method.setAccessible(true);
        return (String) method.invoke(null, text);
    }

    @Test
    void alreadyLowercaseIsReturnedAsIs() throws Exception {
        String minecraft = new String("minecraft");
        String custom = new String("customloadingscreen");
        String empty = new String("");
        assertSame(minecraft, asciiLower(minecraft));
        assertSame(custom, asciiLower(custom));
        assertSame(empty, asciiLower(empty));
        assertEquals("abc-123_x.y", asciiLower("abc-123_x.y"));
    }

    @Test
    void asciiCapitalsFoldWhereverTheySit() throws Exception {
        assertEquals("minecraft", asciiLower("MINECRAFT"));
        assertEquals("customloadingscreen", asciiLower("CustomLoadingScreen"));
        assertEquals("a", asciiLower("A"));
        assertEquals("za", asciiLower("Za"));
        assertEquals("az", asciiLower("aZ"));
        assertEquals("abc-def_123.x", asciiLower("abc-DEF_123.x"));
        String mixed = new String("CustomLoadingScreen");
        assertNotSame(mixed, asciiLower(mixed));
    }

    @Test
    void nonAsciiKeepsItsExactRuling() throws Exception {
        // The Kelvin sign must not fold to k (rejected downstream),
        // and no other Unicode case folding sneaks in.
        assertEquals("minecraf\u212a", asciiLower("minecraf\u212a"));
        assertEquals("minecraf\u212a", asciiLower("MINECRAF\u212a"));
        assertEquals("min\u00e9craft", asciiLower("min\u00e9craft"));
        assertEquals("\u0130", asciiLower("\u0130"));
        assertEquals("\u00df", asciiLower("\u00df"));
        assertEquals("\u017f", asciiLower("\u017f"));
    }
}
