package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Token whitespace is ASCII: a control-padded top-level global stays a
 * plain global like an em-space pad already does, instead of being sunk
 * into a {@code facet_rg_} helper because {@code String.trim} removed
 * the pad.
 */
class FragmentRegisterPressureControlPaddedContractTest {

    private static String glsl(String decl) {
        return "#version 450\nlayout(location = 0) out vec4 fragColor;\n" + decl
                + "\nvoid main() { fragColor = vec4(a); }\n";
    }

    @Test
    void controlPaddedGlobalIsNotSunk() {
        for (String decl : new String[] {
                "\u001cfloat a = 1.0;", "float a = 1.0;\u001d",
                "\u0001float a = 1.0;", "float a = 1.0;\u001f"}) {
            String in = glsl(decl);
            assertEquals(in, FragmentRegisterPressurePass.apply(in, 1), decl);
        }
    }

    @Test
    void emSpacePaddedGlobalIsNotSunk() {
        String in = glsl("\u2003float a = 1.0;");
        assertEquals(in, FragmentRegisterPressurePass.apply(in, 1));
    }

    @Test
    void canonicalAndAsciiPaddedGlobalsStillSink() {
        for (String decl : new String[] {
                "float a = 1.0;", "  float a = 1.0;  ", "\tfloat a = 1.0;\t",
                "\u000bfloat a = 1.0;\u000b",
                "\ffloat a = 1.0;\f"}) {
            String out = FragmentRegisterPressurePass.apply(glsl(decl), 1);
            assertTrue(out.contains("float facet_rg_a() { return 1.0; }"), out);
            assertTrue(out.contains("fragColor = vec4(facet_rg_a());"), out);
        }
        assertEquals("", FragmentRegisterPressurePass.apply("", 1));
        assertEquals(null, FragmentRegisterPressurePass.apply(null, 1));
    }
}
