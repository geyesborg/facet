package org.soutalab.facet.glcompat.ffp;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The FFP alpha test's fixed-point rounding policy (issue #1822).
 *
 * <p>GL 2.1 section 4.1.4 converts the alpha-test reference to the same representation as the
 * fragment's alpha; for a fixed-point alpha both sides are rounded to the nearest integer per
 * section 2.14.9. The generator therefore quantises {@code qa = round(color.a * 255)} and
 * {@code qr = round(u_AlphaRef * 255)} and compares those two integers under every comparison
 * function. The pre-fix generator rounded the reference only for EQUAL/NOTEQUAL and compared the
 * inequalities against the unrounded {@code u_AlphaRef * 255.0}, which diverges by one quantum
 * at the boundary: with ref 0.5 (qr = 128), LEQUAL must pass qa = 128 and GREATER must fail it.
 * These tests run the production generator and pin the generated GLSL shape for all six
 * comparison functions: the comparison table is GLSL with no device-free Java seat, so the
 * generated code's shape itself is the contract (per AGENTS.md).
 */
class FfpAlphaTestRoundingContractTest {

    private static final Map<Integer, String> EXPECTED_DISCARD = Map.of(
            GL11.GL_LESS, "if (qa >= qr) discard;",
            GL11.GL_EQUAL, "if (qa != qr) discard;",
            GL11.GL_LEQUAL, "if (qa > qr) discard;",
            GL11.GL_GREATER, "if (qa <= qr) discard;",
            GL11.GL_NOTEQUAL, "if (qa == qr) discard;",
            GL11.GL_GEQUAL, "if (qa < qr) discard;");

    @Test
    void everyComparisonFunctionComparesTheQuantisedReference() {
        for (Map.Entry<Integer, String> entry : EXPECTED_DISCARD.entrySet()) {
            String shader = FragmentShaderGenerator.generate(keyWithAlphaFunc(entry.getKey()));
            assertTrue(shader.contains("float qa = round(color.a * 255.0);"),
                    "fragment alpha is quantised for func 0x" + Integer.toHexString(entry.getKey()));
            assertTrue(shader.contains("float qr = round(u_AlphaRef * 255.0);"),
                    "reference is quantised for func 0x" + Integer.toHexString(entry.getKey()));
            assertTrue(shader.contains(entry.getValue()),
                    "discard compares qa against qr for func 0x" + Integer.toHexString(entry.getKey())
                            + ": " + entry.getValue());
            assertFalse(shader.contains("qa >= u_AlphaRef * 255.0")
                            || shader.contains("qa > u_AlphaRef * 255.0")
                            || shader.contains("qa <= u_AlphaRef * 255.0")
                            || shader.contains("qa < u_AlphaRef * 255.0"),
                    "no inequality compares qa against the unrounded reference for func 0x"
                            + Integer.toHexString(entry.getKey()));
        }
    }

    @Test
    void neverAndAlwaysKeepTheirDegenerateShapes() {
        String never = FragmentShaderGenerator.generate(keyWithAlphaFunc(GL11.GL_NEVER));
        assertTrue(never.contains("discard;"), "NEVER discards unconditionally");
        String always = FragmentShaderGenerator.generate(keyWithAlphaFunc(GL11.GL_ALWAYS));
        assertFalse(always.contains("if (qa"), "ALWAYS emits no comparison");
    }

    /** Builds a key with the alpha test enabled and the given GL function, probing bit positions. */
    private static FragmentKey keyWithAlphaFunc(int glFunc) {
        long bits = 0;
        long enabledBit = -1;
        Map<Integer, Long> funcBitByWeight = new HashMap<>();
        for (int i = 0; i < 64; i++) {
            FragmentKey probe = FragmentKey.fromPacked(new long[]{1L << i}, 1);
            if (probe.alphaTestEnabled()) enabledBit = 1L << i;
            int encoded = probe.alphaTestFunc();
            if (encoded != 0) funcBitByWeight.put(encoded, 1L << i);
        }
        assertNotEquals(-1L, enabledBit, "the alpha-test enable bit is discoverable");
        bits |= enabledBit;
        int encodedWanted = glFunc & 0x7;
        for (Map.Entry<Integer, Long> e : funcBitByWeight.entrySet()) {
            if ((encodedWanted & e.getKey()) != 0) bits |= e.getValue();
        }
        FragmentKey key = FragmentKey.fromPacked(new long[]{bits}, 1);
        assertTrue(key.alphaTestEnabled(), "the composed key enables the alpha test");
        assertEquals(glFunc, FragmentKey.decodeAlphaFunc(key.alphaTestFunc()),
                "the composed key carries the requested alpha function");
        return key;
    }
}
