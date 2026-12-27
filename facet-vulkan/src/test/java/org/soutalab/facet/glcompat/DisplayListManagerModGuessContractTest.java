package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The caller-attribution mod guess keeps its known-package answers and,
 * for an unrecognised class, its first-two-package-segments fallback.
 * The fallback reads bounds instead of splitting the whole name, so the
 * dot-edge shapes pin Java's split semantics: trailing empty segments
 * are dropped, meaning a name whose dots all trail (or lead with
 * nothing after them) has no second segment and returns whole.
 */
class DisplayListManagerModGuessContractTest {

    @Test
    void knownPackagesStillWin() {
        assertEquals("BuildCraft",
                DisplayListManager.guessModFromClassName("buildcraft.core.BCCore"));
        assertEquals("IndustrialCraft2",
                DisplayListManager.guessModFromClassName("ic2.core.IC2"));
        assertEquals("Minecraft",
                DisplayListManager.guessModFromClassName("net.minecraft.client.Minecraft"));
    }

    @Test
    void fallbackKeepsFirstTwoSegments() {
        assertEquals("com.example",
                DisplayListManager.guessModFromClassName("com.example.Foo"));
        assertEquals("com.example",
                DisplayListManager.guessModFromClassName("com.example"));
        assertEquals("com.example",
                DisplayListManager.guessModFromClassName("com.example."));
        assertEquals("a.b",
                DisplayListManager.guessModFromClassName("a.b.c.d"));
        assertEquals(".a",
                DisplayListManager.guessModFromClassName(".a.b"));
        assertEquals("a.",
                DisplayListManager.guessModFromClassName("a..b"));
        assertEquals(".",
                DisplayListManager.guessModFromClassName("..a"));
    }

    @Test
    void noSecondSegmentReturnsWholeName() {
        assertEquals("", DisplayListManager.guessModFromClassName(""));
        assertEquals("Foo", DisplayListManager.guessModFromClassName("Foo"));
        assertEquals(".", DisplayListManager.guessModFromClassName("."));
        assertEquals("..", DisplayListManager.guessModFromClassName(".."));
        assertEquals("a.", DisplayListManager.guessModFromClassName("a."));
        assertEquals("a..", DisplayListManager.guessModFromClassName("a.."));
        assertEquals(".a", DisplayListManager.guessModFromClassName(".a"));
    }
}
