package org.soutalab.facet.glcompat.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The sampled caller key in {@code PerfSampler} appends the caller's simple
 * class name and {@code #method} from bounds into the key's builder instead
 * of copying the simple name with {@code substring} and concatenating a
 * throwaway caller string first. The grammar is unchanged from
 * {@code substring(lastIndexOf('.') + 1)}: everything after the last dot, the
 * whole name when it has none, and nothing after a trailing dot.
 */
class PerfSamplerCallerNameContractTest {

    private static String caller(String owner, String method) {
        StringBuilder out = new StringBuilder("key/");
        PerfSampler.appendCallerName(out, owner, method);
        return out.toString();
    }

    @Test
    void packageStripsThroughLastDot() {
        assertEquals("key/Tessellator#draw", caller("net.minecraft.client.renderer.Tessellator", "draw"));
        assertEquals("key/Outer$Inner#run", caller("a.b.Outer$Inner", "run"));
        assertEquals("key/NoPackage#run", caller("NoPackage", "run"));
        assertEquals("key/#run", caller("", "run"));
        assertEquals("key/#run", caller("a.", "run"));
        assertEquals("key/a#run", caller(".a", "run"));
        assertEquals("key/b#run", caller("a..b", "run"));
        assertEquals("key/#run", caller("..", "run"));
    }

    @Test
    void dotsAreTheOnlyBoundaryAndMethodIsVerbatim() {
        assertEquals("key/b\nc#handler$x", caller("a.b\nc", "handler$x"));
        assertEquals("key/c#<init>", caller("a\nb.c", "<init>"));
        assertEquals("key/b\rc#lambda$draw$0", caller("a.b\rc", "lambda$draw$0"));
    }

    @Test
    void appendsInPlaceIntoTheSampledKey() {
        StringBuilder out = new StringBuilder("stream/mode=7/");
        PerfSampler.appendCallerName(out, "com.example.Mod", "draw");
        out.append("/vertices~").append(4096);
        assertEquals("stream/mode=7/Mod#draw/vertices~4096", out.toString());

        StringBuilder clientArray = new StringBuilder();
        PerfSampler.appendCallerName(clientArray, "com.example.Mod", "upload");
        clientArray.append("/bytes~").append(8192);
        assertEquals("Mod#upload/bytes~8192", clientArray.toString());
    }
}
