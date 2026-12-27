/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The armed portal ring's binding ledger strips the caller frame's
 * package by scanning bounds and appending in place instead of
 * compiling a regex and copying the name per binding event. The
 * grammar is unchanged from {@code replaceAll(".*\\.", "")}: within each
 * line-terminator-separated segment everything through the last dot
 * drops, a segment with no dot keeps whole, and terminators stay.
 */
class PortalRingSimpleClassNameContractTest {

    private static String simple(String className) {
        StringBuilder out = new StringBuilder("by=");
        PortalRingTrace.appendSimpleClassName(out, className);
        return out.toString();
    }

    @Test
    void packageStripsThroughLastDot() {
        assertEquals("by=PortalRingTrace",
                simple("org.soutalab.facet.vulkan.PortalRingTrace"));
        assertEquals("by=Outer$Inner", simple("a.b.Outer$Inner"));
        assertEquals("by=NoPackage", simple("NoPackage"));
        assertEquals("by=", simple(""));
        assertEquals("by=", simple("a."));
        assertEquals("by=a", simple(".a"));
        assertEquals("by=b", simple("a..b"));
        assertEquals("by=", simple(".."));
    }

    @Test
    void lineTerminatorsBoundSegmentsAsRegexDotDid() {
        assertEquals("by=b\nc", simple("a.b\nc"));
        assertEquals("by=a\nc", simple("a\nb.c"));
        assertEquals("by=b\r\nc", simple("a.b\r\nc"));
        assertEquals("by=b\r\nd", simple("a.b\r\nc.d"));
        assertEquals("by=b\u0085d", simple("a.b\u0085c.d"));
        assertEquals("by=b\u2028d", simple("a.b\u2028c.d"));
        assertEquals("by=b\u2029d", simple("a.b\u2029c.d"));
        assertEquals("by=\n", simple("a.\n"));
        assertEquals("by=\nb", simple("\na.b"));
    }

    @Test
    void appendsInPlaceAfterExistingText() {
        StringBuilder out = new StringBuilder();
        PortalRingTrace.appendSimpleClassName(out, "net.minecraft.client.Minecraft");
        out.append(".run");
        assertEquals("Minecraft.run", out.toString());
    }
}
