package org.soutalab.facet.forge.mixin.core;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The {@code facet.droppedItemRangeBlocks} / {@code facet.droppedItemRangeSoftCap}
 * probe knobs on {@link EntityItemRangeMixin}: plain ASCII decimal/digits above
 * zero, else the documented 32-block / 256-item defaults. They were parsed bare
 * ({@code Double.parseDouble} / {@code Integer.parseInt}) in static
 * initialisers, so a garbled knob threw during class load - even with the kill
 * switch off - and {@code NaN}, {@code Infinity}, negative, zero, hex-float,
 * suffixed, plus-signed, Unicode-digit and control-padded spellings landed as
 * ranges/caps instead of falling back. Drives the pure helpers the static
 * initialisers read through, by reflection because a mixin's {@code @Unique}
 * members must be private (the mixin visibility contract).
 */
class EntityItemRangeNumericContractTest {

    private static double blocks(String value) throws Exception {
        Method method = EntityItemRangeMixin.class
                .getDeclaredMethod("facet$droppedItemRangeBlocks", String.class);
        method.setAccessible(true);
        return (Double) method.invoke(null, value);
    }

    private static int softCap(String value) throws Exception {
        Method method = EntityItemRangeMixin.class
                .getDeclaredMethod("facet$droppedItemRangeSoftCap", String.class);
        method.setAccessible(true);
        return (Integer) method.invoke(null, value);
    }

    @Test
    void canonicalBlockSpellingsKeepTheirRange() throws Exception {
        assertEquals(32.0, blocks(null), 0.0);
        assertEquals(32.0, blocks("32"), 0.0);
        assertEquals(32.0, blocks(" 32 "), 0.0);
        assertEquals(16.5, blocks("\t16.5\n"), 0.0);
        assertEquals(0.5, blocks(".5"), 0.0);
        assertEquals(32.0, blocks("32."), 0.0);
        assertEquals(32.0, blocks("032"), 0.0);
        assertEquals(100.0, blocks("1e2"), 0.0);
        assertEquals(0.1, blocks("1E-1"), 1e-9);
    }

    @Test
    void garbledBlockSpellingsFallBackToTheDefaultRange() throws Exception {
        for (String value : new String[]{"", "  ", "abc", "32 blocks", "NaN", "Infinity",
                "-Infinity", "+32", "-32", "0", "0.0", "-0", "0x1.0p5", "32d", "32f",
                "1e999", "1e-999", "\u0661\u0662", "\uff11\uff12", "\u000132", "32\u0001",
                "\u00a032\u00a0", "1_000", "32,5", ".", "e2", "1e", "1e+", "--32"}) {
            assertEquals(32.0, blocks(value), 0.0,
                    "blocks '" + value + "' must fall back to the 32-block default");
        }
    }

    @Test
    void canonicalSoftCapSpellingsKeepTheirCap() throws Exception {
        assertEquals(256, softCap(null));
        assertEquals(256, softCap("256"));
        assertEquals(128, softCap(" 128 "));
        assertEquals(128, softCap("0128"));
        assertEquals(1, softCap("1"));
        assertEquals(Integer.MAX_VALUE, softCap("2147483647"));
    }

    @Test
    void garbledSoftCapSpellingsFallBackToTheDefaultCap() throws Exception {
        for (String value : new String[]{"", "  ", "abc", "0", "000", "-1", "+128",
                "\u0661\u0662\u0668", "\uff11\uff12\uff18", "\u0001128", "128\u0001",
                "\u00a0128\u00a0", "2147483648", "999999999999999999", "12.0", "1e2"}) {
            assertEquals(256, softCap(value),
                    "softCap '" + value + "' must fall back to the 256 default");
        }
    }
}
