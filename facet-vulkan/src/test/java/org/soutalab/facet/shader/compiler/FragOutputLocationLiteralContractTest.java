package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import org.junit.jupiter.api.Test;

/**
 * Fragment-output location literals in the stage-union remap: a GLSL
 * integer constant may be written hex ({@code 0x1}), octal ({@code 010}
 * is 8) or with the {@code u} suffix, the grammar the layout-qualifier
 * seats already read. The remap pattern captured only decimal digits, so
 * a hex or {@code u}-suffixed location never matched and the write kept
 * its program-local location inside the stage union, landing on a
 * different attachment than the program declared; an octal location
 * matched as its decimal spelling. Invalid octal ({@code 08}) is left
 * for the shader compiler to reject, and an overflowing location fails
 * as past the declared buffers instead of throwing a number-format
 * error out of the remap.
 */
class FragOutputLocationLiteralContractTest {

    private static String remap(String fragment, int[] remap, int unionSize) throws Exception {
        Method method = FacetPackCompiler.class.getDeclaredMethod(
                "remapFragOutputs", String.class, int[].class, int.class, String.class);
        method.setAccessible(true);
        try {
            return (String) method.invoke(null, fragment, remap, unionSize, "gbuffers_terrain");
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception cause) {
                throw cause;
            }
            throw e;
        }
    }

    @Test
    void hexOctalAndUnsignedLocationsRemapLikeDecimal() throws Exception {
        int[] remap = {2, 5};
        assertEquals("layout (location = 5) out vec4 packOutput;\n",
                remap("layout (location = 1) out vec4 packOutput;\n", remap, 6));
        assertEquals("layout (location = 5) out vec4 packOutput;\n",
                remap("layout (location = 0x1) out vec4 packOutput;\n", remap, 6));
        assertEquals("layout (location = 5) out vec4 packOutput;\n",
                remap("layout (location = 01) out vec4 packOutput;\n", remap, 6));
        assertEquals("layout (location = 5) out vec4 packOutput;\n",
                remap("layout (location = 1u) out vec4 packOutput;\n", remap, 6));
        // Octal 010 is seat 8, not decimal 10.
        assertEquals("layout (location = 18) out vec4 packOutput;\n",
                remap("layout (location = 010) out vec4 packOutput;\n",
                        new int[] {10, 11, 12, 13, 14, 15, 16, 17, 18}, 19));
        // The transform's own shape takes the same remap.
        assertEquals("layout (location = 5) out vec4 iris_FragData1;\n",
                remap("layout (location = 0x1) out vec4 iris_FragData1;\n", remap, 6));
    }

    @Test
    void invalidOctalStaysForTheShaderCompiler() throws Exception {
        String fragment = "layout (location = 08) out vec4 packOutput;\n";
        assertEquals(fragment, remap(fragment,
                new int[] {2, 3, 4, 5, 6, 7, 8, 9, 12}, 13));
    }

    @Test
    void overflowingLocationFailsAsPastTheDeclaredBuffers() {
        IllegalStateException named = assertThrows(IllegalStateException.class,
                () -> remap("layout (location = 9999999999) out vec4 packOutput;\n",
                        new int[] {2, 5}, 6));
        assertTrue(named.getMessage().contains("no stage slot exists"));
    }

    @Test
    void overflowingFragDataIndexReadsAsMismatch() throws Exception {
        String fragment = "layout (location = 0) out vec4 iris_FragData9999999999;\n";
        assertEquals(fragment, remap(fragment, new int[] {2, 5}, 6));
    }
}
