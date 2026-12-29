/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The shared simple-class-name scan strips each diagnostic caller
 * frame's package without walking every character of a terminator-free
 * name. The grammar is unchanged from {@code replaceAll(".*\\.", "")}:
 * within each line-terminator-separated segment everything through the
 * last dot drops, a segment with no dot keeps whole, and terminators
 * stay, on the short, normal, and long routes alike.
 */
class SimpleClassNameContractTest {

    private static String simple(String className) {
        StringBuilder out = new StringBuilder("by=");
        SimpleClassName.append(out, className);
        return out.toString();
    }

    @Test
    void shortAndNormalNamesStripThroughLastDot() {
        assertEquals("by=B", simple("a.B"));
        assertEquals("by=", simple(""));
        assertEquals("by=NoPackage", simple("NoPackage"));
        assertEquals("by=CaptureUploadContext",
                simple("org.soutalab.facet.vulkan.CaptureUploadContext"));
        assertEquals("by=Outer$Inner", simple("a.b.Outer$Inner"));
        assertEquals("by=", simple("a."));
        assertEquals("by=b", simple("a..b"));
    }

    @Test
    void longNamesStripThroughLastDot() {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 60; i++) {
            name.append("segment").append(i % 10).append('.');
        }
        assertEquals("by=VulkanGlTexture", simple(name + "VulkanGlTexture"));
        assertEquals("by=" + "x".repeat(120), simple("x".repeat(120)));
    }

    @Test
    void lineTerminatorsBoundSegmentsOnEveryRoute() {
        assertEquals("by=b\nc", simple("a.b\nc"));
        assertEquals("by=a\nc", simple("a\nb.c"));
        assertEquals("by=b\r\nd", simple("a.b\r\nc.d"));
        assertEquals("by=b\u0085d", simple("a.b\u0085c.d"));
        assertEquals("by=b\u2028d", simple("a.b\u2028c.d"));
        assertEquals("by=b\u2029d", simple("a.b\u2029c.d"));
        String longPrefix = "a".repeat(100) + ".b\nc.d";
        assertEquals("by=b\nd", simple(longPrefix));
        assertEquals("by=\n", simple("a.\n"));
        assertEquals("by=\nb", simple("\na.b"));
    }
}
