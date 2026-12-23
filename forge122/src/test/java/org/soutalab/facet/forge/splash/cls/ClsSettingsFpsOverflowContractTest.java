package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code I:fps_limit} clamps to 2..300, so {@code 1000} lands 300; an ASCII
 * integer literal past {@code int} range used to throw in
 * {@code Integer.parseInt} and silently fall back to the default 75 instead
 * of clamping. Such a literal now clamps by sign, while a malformed value
 * still keeps the previous setting.
 */
class ClsSettingsFpsOverflowContractTest {

    @Test
    void overflowingLiteralsClampBySign() {
        assertEquals(300, ClsSettings.parse("I:fps_limit=9999999999").fps());
        assertEquals(300, ClsSettings.parse("I:fps_limit=+9999999999").fps());
        assertEquals(300, ClsSettings.parse("I:fps_limit=2147483648").fps());
        assertEquals(300, ClsSettings.parse(
                "I:fps_limit=9999999999999999999999999999999999999999").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=-9999999999").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=-2147483649").fps());
        assertEquals(2, ClsSettings.parse(
                "I:fps_limit=-9999999999999999999999999999999999999999").fps());
    }

    @Test
    void canonicalAndInRangeClampAreUnchanged() {
        assertEquals(75, ClsSettings.parse("").fps());
        assertEquals(120, ClsSettings.parse("I:fps_limit=120").fps());
        assertEquals(120, ClsSettings.parse("I:fps_limit=+120").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=1").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=-5").fps());
        assertEquals(300, ClsSettings.parse("I:fps_limit=301").fps());
        assertEquals(300, ClsSettings.parse("I:fps_limit=1000").fps());
        assertEquals(300, ClsSettings.parse("I:fps_limit=2147483647").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=-2147483648").fps());
        assertEquals(120, ClsSettings.parse(
                "I:fps_limit=000000000000000000000120").fps());
    }

    @Test
    void malformedValuesKeepThePreviousSetting() {
        assertEquals(75, ClsSettings.parse("I:fps_limit=abc").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=12a").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=9999999999a").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=1_000").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=+").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=-").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=++9999999999").fps());
        assertEquals(120, ClsSettings.parse(
                "I:fps_limit=120\nI:fps_limit=abc").fps());
        assertEquals(300, ClsSettings.parse(
                "I:fps_limit=120\nI:fps_limit=9999999999").fps());
    }
}
