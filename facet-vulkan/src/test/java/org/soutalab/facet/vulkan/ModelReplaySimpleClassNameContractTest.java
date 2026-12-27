/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The bounded missing-list caller line in {@code ModelReplay.facet$gameCaller}
 * appends each frame's simple class name from bounds instead of copying it
 * with {@code substring} first. The grammar is unchanged from
 * {@code substring(lastIndexOf('.') + 1)}: everything after the last dot, the
 * whole name when it has none, and nothing after a trailing dot.
 */
class ModelReplaySimpleClassNameContractTest {

    private static String simple(String className) {
        StringBuilder out = new StringBuilder("caller=");
        ModelReplay.appendSimpleClassName(out, className);
        return out.toString();
    }

    @Test
    void packageStripsThroughLastDot() {
        assertEquals("caller=Minecraft", simple("net.minecraft.client.Minecraft"));
        assertEquals("caller=Outer$Inner", simple("a.b.Outer$Inner"));
        assertEquals("caller=NoPackage", simple("NoPackage"));
        assertEquals("caller=", simple(""));
        assertEquals("caller=", simple("a."));
        assertEquals("caller=a", simple(".a"));
        assertEquals("caller=b", simple("a..b"));
        assertEquals("caller=", simple(".."));
    }

    @Test
    void dotsInsideSegmentsAreTheOnlyBoundary() {
        assertEquals("caller=b\nc", simple("a.b\nc"));
        assertEquals("caller=c", simple("a\nb.c"));
        assertEquals("caller=b\rc", simple("a.b\rc"));
    }

    @Test
    void appendsInPlaceAfterExistingText() {
        StringBuilder out = new StringBuilder();
        ModelReplay.appendSimpleClassName(out, "net.minecraft.client.Minecraft");
        out.append(".run <- ");
        ModelReplay.appendSimpleClassName(out, "com.example.Mod");
        out.append(".draw");
        assertEquals("Minecraft.run <- Mod.draw", out.toString());
    }
}
