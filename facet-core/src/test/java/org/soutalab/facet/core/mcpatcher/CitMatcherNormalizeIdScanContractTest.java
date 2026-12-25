package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code CitMatcher.normalizeId} scans the id in place instead of a
 * trim copy, a lower-cased copy, a {@code :props} substring copy and
 * a prefix concatenation per match evaluation. The rulings must stay
 * the old chain's exactly: ASCII raw-space trim, ASCII-only
 * lower-casing (Unicode lookalikes stay differing names), the first
 * {@code :props} stripped only when a colon precedes it and no colon
 * follows it, and the {@code minecraft:} prefix only when the
 * surviving form has no colon. An already-normalized id returns
 * as-is.
 */
class CitMatcherNormalizeIdScanContractTest {

    @Test
    void alreadyNormalizedIdsReturnAsIs() {
        String registry = "minecraft:stone";
        assertSame(registry, CitMatcher.normalizeId(registry));
        String modded = "somemod:deep/item_2";
        assertSame(modded, CitMatcher.normalizeId(modded));
        // A :props with no colon before it is not the file-name suffix
        // form, so it survives untouched.
        String bareProps = "stone:props";
        assertSame(bareProps, CitMatcher.normalizeId(bareProps));
        String leadingProps = ":props";
        assertSame(leadingProps, CitMatcher.normalizeId(leadingProps));
        // A colon after :props also keeps the whole form.
        String propsThenMore = "minecraft:stone:props:extra";
        assertSame(propsThenMore, CitMatcher.normalizeId(propsThenMore));
    }

    @Test
    void bareNamesGainTheMinecraftPrefixOnce() {
        assertEquals("minecraft:stone", CitMatcher.normalizeId("stone"));
        assertEquals("minecraft:stone", CitMatcher.normalizeId("Stone"));
        assertEquals("minecraft:stone", CitMatcher.normalizeId("  STONE\t"));
        assertEquals("minecraft:", CitMatcher.normalizeId(""));
        assertEquals("minecraft:", CitMatcher.normalizeId(" \t\r\n\u000B\f"));
        assertEquals("", CitMatcher.normalizeId(null));
    }

    @Test
    void trimAndCaseFoldAreAsciiOnly() {
        assertEquals("minecraft:stone", CitMatcher.normalizeId("\tMinecraft:Stone\r\n"));
        // Unicode spaces are not raw-space trim, and Unicode case
        // lookalikes are not ASCII letters: both stay in the name.
        assertEquals("\u2003minecraft:stone", CitMatcher.normalizeId("\u2003minecraft:stone"));
        assertEquals("minecraft:boo\u212A", CitMatcher.normalizeId("Minecraft:Boo\u212A"));
        assertEquals("minecraft:\u017Ftone", CitMatcher.normalizeId("\u017Ftone"));
        assertEquals("minecraft:stone\u0131", CitMatcher.normalizeId("STONE\u0131"));
    }

    @Test
    void propsSuffixStripsOnlyInTheFileNameForm() {
        assertEquals("minecraft:stone", CitMatcher.normalizeId("minecraft:stone:props"));
        assertEquals("minecraft:stone", CitMatcher.normalizeId("Minecraft:Stone:PROPS"));
        assertEquals("minecraft:stone", CitMatcher.normalizeId(" minecraft:stone:props "));
        // No colon before :props: not stripped, and the surviving
        // colon means no prefix either.
        assertEquals("stone:props", CitMatcher.normalizeId("Stone:Props"));
        // A colon after :props keeps everything.
        assertEquals("minecraft:stone:props:x",
                CitMatcher.normalizeId("minecraft:stone:props:x"));
        // Only the first :props is considered: a second one after it
        // means a colon follows the first, so nothing strips.
        assertEquals("minecraft:stone:props:props",
                CitMatcher.normalizeId("minecraft:stone:props:props"));
        // :props need not end the id to strip when no colon follows.
        assertEquals("minecraft:stone", CitMatcher.normalizeId("minecraft:stone:props2"));
        // Uppercase inside the stripped suffix does not leak through.
        assertEquals("minecraft:stone", CitMatcher.normalizeId("minecraft:stone:PrOpS"));
        // A near-miss suffix is just part of the name.
        assertEquals("minecraft:stone:prop", CitMatcher.normalizeId("minecraft:stone:prop"));
        assertEquals("minecraft:stone:propsx:y",
                CitMatcher.normalizeId("minecraft:stone:propsx:y"));
    }

    @Test
    void colonFormsKeepTheirShape() {
        assertEquals("a:b:c", CitMatcher.normalizeId("A:B:C"));
        assertEquals(":stone", CitMatcher.normalizeId(":Stone"));
        assertEquals("minecraft::stone", CitMatcher.normalizeId("minecraft::stone"));
        assertEquals(":", CitMatcher.normalizeId(" : "));
    }
}
